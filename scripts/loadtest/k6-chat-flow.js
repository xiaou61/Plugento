// k6 压测脚本（SLO v1，ADR-0078）：登录 → 会话列表 → 新建会话 → 发起 Run →（默认）轮询终态 → 删除会话。
//
// 用法：
//   k6 run scripts/loadtest/k6-chat-flow.js \
//     -e BASE_URL=http://localhost:8080 \
//     -e LOADTEST_USERNAME='<user>' -e LOADTEST_PASSWORD='<password>' \
//     -e VUS=10 -e DURATION=30s
// 可选：
//   LOADTEST_USERS='user1:pass1,user2:pass2'  多用户池（按 VU 轮询选择，优先于单账号）
//   LOADTEST_AGENT_ID=<id>                    建会话时绑定的 Agent（缺省不指定，使用默认 Agent）
//   LOADTEST_WAIT_RUN=false                   只压发起、不等待 Run 终态
//   LOADTEST_RUN_TIMEOUT_MS=30000             Run 终态轮询上限
//   LOADTEST_SLEEP=1                          每轮结束后的思考时间（秒）
import http from 'k6/http';
import { check, sleep } from 'k6';
import { Rate, Trend } from 'k6/metrics';

const BASE_URL = (__ENV.BASE_URL || 'http://localhost:8080').replace(/\/+$/, '');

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
    throw new Error('LOADTEST_USERNAME and LOADTEST_PASSWORD (or LOADTEST_USERS) environment variables are required');
  }
  return [{ username: __ENV.LOADTEST_USERNAME, password: __ENV.LOADTEST_PASSWORD }];
}

const USERS = parseUsers();
const AGENT_ID = __ENV.LOADTEST_AGENT_ID ? Number(__ENV.LOADTEST_AGENT_ID) : null;
const WAIT_RUN = (__ENV.LOADTEST_WAIT_RUN || 'true') !== 'false';
const RUN_TIMEOUT_MS = Number(__ENV.LOADTEST_RUN_TIMEOUT_MS || 30000);
const SLEEP_SECONDS = Number(__ENV.LOADTEST_SLEEP || 1);

const runStart = new Trend('run_start_duration', true);
const runTerminal = new Trend('run_terminal_duration', true);
const flowFail = new Rate('chat_flow_fail_rate');

const thresholds = {
  checks: ['rate>0.99'],
  chat_flow_fail_rate: ['rate<0.01'],
  run_start_duration: ['p(95)<2000'],
};
if (WAIT_RUN) {
  thresholds.run_terminal_duration = ['p(95)<30000'];
}

export const options = {
  vus: Number(__ENV.VUS || 10),
  duration: __ENV.DURATION || '30s',
  thresholds,
};

const JSON_HEADERS = { 'Content-Type': 'application/json' };

export default function chatFlow() {
  const user = USERS[(__VU - 1) % USERS.length];
  let failed = false;

  const login = http.post(`${BASE_URL}/api/v1/auth/login`,
    JSON.stringify({ username: user.username, password: user.password }),
    { headers: JSON_HEADERS, tags: { name: 'login' } });
  if (!check(login, { 'login 200': (r) => r.status === 200 })) {
    flowFail.add(1);
    sleep(SLEEP_SECONDS);
    return;
  }

  const list = http.get(`${BASE_URL}/api/v1/sessions?page=1&size=10`, { tags: { name: 'list_sessions' } });
  if (!check(list, { 'sessions list 200': (r) => r.status === 200 })) {
    failed = true;
  }

  const sessionPayload = { title: `loadtest-${__VU}-${Date.now()}` };
  if (AGENT_ID !== null) {
    sessionPayload.agentProfileId = AGENT_ID;
  }
  const session = http.post(`${BASE_URL}/api/v1/sessions`, JSON.stringify(sessionPayload),
    { headers: JSON_HEADERS, tags: { name: 'create_session' } });
  if (!check(session, { 'session 200': (r) => r.status === 200 })) {
    flowFail.add(failed ? 1 : 0);
    sleep(SLEEP_SECONDS);
    return;
  }
  const sessionId = JSON.parse(session.body).id;

  const started = http.post(`${BASE_URL}/api/v1/sessions/${sessionId}/runs`,
    JSON.stringify({ content: '压测消息' }),
    { headers: JSON_HEADERS, tags: { name: 'start_run' } });
  runStart.add(started.timings.duration);
  if (!check(started, { 'run start 200': (r) => r.status === 200 })) {
    failed = true;
  } else if (WAIT_RUN) {
    const runId = JSON.parse(started.body).id;
    const terminal = waitRunTerminal(runId);
    if (!check(terminal, { 'run terminal COMPLETED': (r) => r.status === 'COMPLETED' })) {
      failed = true;
    }
  }

  const deleted = http.del(`${BASE_URL}/api/v1/sessions/${sessionId}`, null, { tags: { name: 'delete_session' } });
  if (!check(deleted, { 'session delete 204': (r) => r.status === 204 })) {
    failed = true;
  }

  flowFail.add(failed ? 1 : 0);
  sleep(SLEEP_SECONDS);
}

function waitRunTerminal(runId) {
  const startedAt = Date.now();
  let last = { status: 'TIMEOUT' };
  while (Date.now() - startedAt < RUN_TIMEOUT_MS) {
    const response = http.get(`${BASE_URL}/api/v1/runs/${runId}`, { tags: { name: 'poll_run' } });
    if (response.status === 200) {
      last = JSON.parse(response.body);
      if (last.status === 'COMPLETED' || last.status === 'FAILED' || last.status === 'CANCELLED') {
        runTerminal.add(Date.now() - startedAt);
        return last;
      }
    }
    sleep(0.5);
  }
  runTerminal.add(Date.now() - startedAt);
  return last;
}
