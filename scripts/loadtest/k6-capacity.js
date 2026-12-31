// 容量与拐点压测脚本（ADR-0098）：多用户阶梯 ramp 与 soak，导出 k6 summary 供 analyze-capacity.mjs 生成报告。
//
// 用法：
//   k6 run scripts/loadtest/k6-capacity.js \
//     -e BASE_URL=http://localhost:8080 \
//     -e LOADTEST_USERS='user1:pass1,user2:pass2,...' \
//     -e LOADTEST_PROFILE=ramp \
//     --summary-export reports/ramp.json
//
// 预置档位（LOADTEST_PROFILE）：
//   ramp（默认）：10 VU 30s → 50 VU 1m → 100 VU 2m → 200 VU 2m（每档前 10s 无 sleep 预热点，之后每轮 sleep LOADTEST_SLEEP 秒）
//   soak        ：LOADTEST_SOAK_VUS（默认 50 VU）持续 LOADTEST_SOAK_DURATION（默认 30m）
// 也可用 LOADTEST_STAGES='[{"duration":"30s","target":10},{"duration":"1m","target":50}]' 自定义阶梯。
// 环境变量（只写占位，真实账号由执行环境提供，不入库）：
//   BASE_URL、LOADTEST_USERS / LOADTEST_USERNAME + LOADTEST_PASSWORD、LOADTEST_AGENT_ID、
//   LOADTEST_RUN_TIMEOUT_MS（默认 30000）、LOADTEST_SLEEP（默认 1）、LOADTEST_WAIT_RUN（默认 true）、
//   CAPACITY_STRICT_THRESHOLDS=true 时启用 k6 内置阈值中止（默认不中止，由 analyze-capacity/check-slo 判定）。
import http from 'k6/http';
import { check, sleep } from 'k6';
import { Rate, Trend } from 'k6/metrics';

const BASE_URL = (__ENV.BASE_URL || 'http://localhost:8080').replace(/\/+$/, '');
const COOKIE_NAME = __ENV.LOADTEST_COOKIE_NAME || 'plugento_session';
const AGENT_ID = __ENV.LOADTEST_AGENT_ID ? Number(__ENV.LOADTEST_AGENT_ID) : null;
const RUN_TIMEOUT_MS = Number(__ENV.LOADTEST_RUN_TIMEOUT_MS || 30000);
const SLEEP_SECONDS = Number(__ENV.LOADTEST_SLEEP || 1);
const WAIT_RUN = (__ENV.LOADTEST_WAIT_RUN || 'true') !== 'false';
const STRICT = (__ENV.CAPACITY_STRICT_THRESHOLDS || 'false') === 'true';
const TERMINAL = ['COMPLETED', 'FAILED', 'CANCELLED'];
const JSON_HEADERS = { 'Content-Type': 'application/json' };

function parseUsers() {
  if (__ENV.LOADTEST_USERS) {
    return __ENV.LOADTEST_USERS.split(',')
      .map((item) => item.trim())
      .filter(Boolean)
      .map((pair) => {
        const idx = pair.indexOf(':');
        if (idx <= 0) {
          throw new Error('LOADTEST_USERS 格式应为 user:pass,user2:pass2');
        }
        return { username: pair.slice(0, idx), password: pair.slice(idx + 1) };
      });
  }
  if (!__ENV.LOADTEST_USERNAME || !__ENV.LOADTEST_PASSWORD) {
    throw new Error('LOADTEST_USERNAME/LOADTEST_PASSWORD 或 LOADTEST_USERS 必须由环境提供');
  }
  return [{ username: __ENV.LOADTEST_USERNAME, password: __ENV.LOADTEST_PASSWORD }];
}

function buildStages() {
  if (__ENV.LOADTEST_STAGES) {
    const parsed = JSON.parse(__ENV.LOADTEST_STAGES);
    if (!Array.isArray(parsed) || parsed.length === 0) {
      throw new Error('LOADTEST_STAGES 需为非空数组，例如 [{"duration":"1m","target":50}]');
    }
    return parsed;
  }
  if ((__ENV.LOADTEST_PROFILE || 'ramp').trim().toLowerCase() === 'soak') {
    const vus = Number(__ENV.LOADTEST_SOAK_VUS || 50);
    return [
      { duration: '30s', target: vus },
      { duration: __ENV.LOADTEST_SOAK_DURATION || '30m', target: vus },
      { duration: '20s', target: 0 },
    ];
  }
  return [
    { duration: '30s', target: 10 },
    { duration: '1m', target: 50 },
    { duration: '2m', target: 100 },
    { duration: '2m', target: 200 },
    { duration: '15s', target: 0 },
  ];
}

const USERS = parseUsers();
const runStart = new Trend('run_start_duration', true);
const runTerminal = new Trend('run_terminal_duration', true);
const flowFail = new Rate('chat_flow_fail_rate');

const thresholds = STRICT
  ? {
      checks: ['rate>0.99'],
      chat_flow_fail_rate: ['rate<0.01'],
      run_start_duration: ['p(95)<2000'],
      ...(WAIT_RUN ? { run_terminal_duration: ['p(95)<30000'] } : {}),
    }
  : {};

export const options = {
  scenarios: {
    capacity: {
      executor: 'ramping-vus',
      startVUs: 0,
      stages: buildStages(),
      gracefulRampDown: '15s',
    },
  },
  thresholds,
};

function parseJson(response) {
  try {
    return JSON.parse(response.body);
  } catch (e) {
    return null;
  }
}

function api(method, path, body, cookie, tag) {
  const headers = { ...JSON_HEADERS };
  if (cookie) headers.Cookie = cookie;
  return http.request(method, `${BASE_URL}${path}`, body == null ? null : JSON.stringify(body), {
    headers,
    tags: { name: tag || `${method.toLowerCase()}_call` },
  });
}

function login(user) {
  http.cookieJar().clearAll?.();
  const response = http.post(`${BASE_URL}/api/v1/auth/login`, JSON.stringify(user), {
    headers: JSON_HEADERS,
    tags: { name: 'login' },
  });
  const cookie = response.cookies?.[COOKIE_NAME]?.[0]?.value;
  return cookie ? `${COOKIE_NAME}=${cookie}` : null;
}

function pollRun(runId, cookie) {
  const deadline = Date.now() + RUN_TIMEOUT_MS;
  while (Date.now() < deadline) {
    const response = api('GET', `/api/v1/runs/${runId}`, null, cookie, 'poll_run');
    const body = parseJson(response);
    const status = body?.status;
    if (TERMINAL.includes(status)) {
      return status;
    }
    sleep(0.2);
  }
  return 'TIMEOUT';
}

export default function () {
  const user = USERS[(__VU - 1) % USERS.length];
  let ok = false;
  const cookie = login(user);
  if (!cookie) {
    flowFail.add(true);
    check(null, { 'login ok': () => false });
    sleep(1);
    return;
  }
  const created = api(
    'POST',
    '/api/v1/sessions',
    { title: `capacity-${__VU}-${Date.now()}`, ...(AGENT_ID != null ? { agentProfileId: AGENT_ID } : {}) },
    cookie,
    'create_session',
  );
  const sessionId = parseJson(created)?.id;
  if (created.status !== 200 || !sessionId) {
    flowFail.add(true);
    check(created, { 'session created': () => false });
    sleep(1);
    return;
  }
  try {
    const start = api('POST', `/api/v1/sessions/${sessionId}/runs`, { content: 'capacity probe' }, cookie, 'start_run');
    runStart.add(start.timings.duration);
    const started = parseJson(start);
    const runId = started?.id;
    if (start.status !== 200 || !runId) {
      flowFail.add(true);
      check(start, { 'run started': () => false });
      return;
    }
    if (WAIT_RUN) {
      const terminal = pollRun(runId, cookie);
      if (terminal === 'TIMEOUT') {
        flowFail.add(true);
        check(null, { 'run terminal': () => false });
        return;
      }
      ok = terminal === 'COMPLETED';
    } else {
      ok = true;
    }
    flowFail.add(!ok);
  } finally {
    api('DELETE', `/api/v1/sessions/${sessionId}`, null, cookie, 'delete_session');
    if (SLEEP_SECONDS > 0) sleep(SLEEP_SECONDS);
  }
  check(null, { 'chat flow ok': () => ok });
}
