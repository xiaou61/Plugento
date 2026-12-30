// k6 压测脚本（SLO v1，ADR-0078）：覆盖核心链路多场景（chat / sse / confirm / collab / workflow / knowledge）。
//
// 用法（默认 chat 场景与 rc.4 兼容）：
//   k6 run scripts/loadtest/k6-chat-flow.js \
//     -e BASE_URL=http://localhost:8080 \
//     -e LOADTEST_USERNAME='<user>' -e LOADTEST_PASSWORD='<password>' \
//     -e VUS=10 -e DURATION=30s
// 场景选择：-e LOADTEST_FLOW=chat|confirm|collab|workflow|knowledge
//   也可 -e LOADTEST_FLOW=chat -e LOADTEST_WAIT_MODE=sse 验证 Run SSE 流式等待（默认 poll）。
// 通用环境变量（只写占位，真实值由执行环境提供，不得入库）：
//   BASE_URL                         目标地址（默认 http://localhost:8080）
//   LOADTEST_USERS='u1:p1,u2:p2'     多用户池（按 VU 轮询，优先于单账号；collab 至少 2 个用户）
//   LOADTEST_USERNAME / _PASSWORD    单账号（未设置 LOADTEST_USERS 时必填）
//   LOADTEST_ADMIN_USERNAME / _PASSWORD  ADMIN 账号（confirm / workflow / knowledge 场景必填）
//   LOADTEST_AGENT_ID=<id>           建会话绑定的 Agent（缺省不指定，使用默认 Agent）
//   LOADTEST_WAIT_RUN=true|false     只 chat：是否等待 Run 终态（默认 true）
//   LOADTEST_WAIT_MODE=poll|sse      只 chat：等待方式（默认 poll 轮询；sse 直接消费 Run SSE 至 run.finished）
//   LOADTEST_RUN_TIMEOUT_MS=30000    等待终态/审批/确认上限
//   LOADTEST_SLEEP=1                 每轮结束后的思考时间（秒）
// 场景专属变量：
//   confirm   ：LOADTEST_CONFIRM_PROMPT（必填，会触发需确认工具的提示词）、LOADTEST_CONFIRM_APPROVE=true
//              需 features.observability 默认开启且 Trace 可用（通过管理员 Trace 事件读取 confirmation.required 的 stepId）
//   collab    ：LOADTEST_PEER_USER_ID=<id>（可选；不填则用 LOADTEST_USERS 中下一个账号搜索成员目录得到）
//   workflow  ：需 features.workflow 开启（默认关闭）
//   knowledge ：LOADTEST_KB_KEY=<kbKey>（必填）、LOADTEST_KB_QUERY='<query>'、需 features.knowledge 开启
import http from 'k6/http';
import { check, sleep } from 'k6';
import { Rate, Trend } from 'k6/metrics';

const BASE_URL = (__ENV.BASE_URL || 'http://localhost:8080').replace(/\/+$/, '');
const COOKIE_NAME = __ENV.LOADTEST_COOKIE_NAME || 'plugento_session';
const FLOW = (__ENV.LOADTEST_FLOW || 'chat').trim().toLowerCase();
const WAIT_MODE = (__ENV.LOADTEST_WAIT_MODE || (FLOW === 'sse' ? 'sse' : 'poll')).trim().toLowerCase();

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

function parseAdmin() {
  if (!__ENV.LOADTEST_ADMIN_USERNAME || !__ENV.LOADTEST_ADMIN_PASSWORD) {
    return null;
  }
  return { username: __ENV.LOADTEST_ADMIN_USERNAME, password: __ENV.LOADTEST_ADMIN_PASSWORD };
}

const USERS = parseUsers();
const ADMIN = parseAdmin();
const AGENT_ID = __ENV.LOADTEST_AGENT_ID ? Number(__ENV.LOADTEST_AGENT_ID) : null;
const WAIT_RUN = (__ENV.LOADTEST_WAIT_RUN || 'true') !== 'false';
const RUN_TIMEOUT_MS = Number(__ENV.LOADTEST_RUN_TIMEOUT_MS || 30000);
const SLEEP_SECONDS = Number(__ENV.LOADTEST_SLEEP || 1);
const CONFIRM_PROMPT = __ENV.LOADTEST_CONFIRM_PROMPT || '';
const CONFIRM_APPROVE = (__ENV.LOADTEST_CONFIRM_APPROVE || 'true') !== 'false';
const PEER_USER_ID = __ENV.LOADTEST_PEER_USER_ID ? Number(__ENV.LOADTEST_PEER_USER_ID) : null;
const KB_KEY = __ENV.LOADTEST_KB_KEY || '';
const KB_QUERY = __ENV.LOADTEST_KB_QUERY || '制度';
const TERMINAL = ['COMPLETED', 'FAILED', 'CANCELLED'];

// 场景前置校验：在 k6 init 阶段尽早失败，避免缺参跑出误导性的「全 0」报告。
const SUPPORTED_FLOWS = ['chat', 'sse', 'confirm', 'collab', 'workflow', 'knowledge'];
if (!SUPPORTED_FLOWS.includes(FLOW)) {
  throw new Error(`不支持的 LOADTEST_FLOW=${FLOW}，可选：${SUPPORTED_FLOWS.join('/')}`);
}
if (FLOW === 'chat' || FLOW === 'sse') {
  if (WAIT_MODE !== 'poll' && WAIT_MODE !== 'sse') {
    throw new Error('LOADTEST_WAIT_MODE 只支持 poll 或 sse');
  }
}
if (FLOW === 'confirm' && (!ADMIN || AGENT_ID === null || !CONFIRM_PROMPT)) {
  throw new Error('confirm 场景需要 LOADTEST_ADMIN_USERNAME / LOADTEST_ADMIN_PASSWORD / LOADTEST_AGENT_ID / LOADTEST_CONFIRM_PROMPT');
}
if (FLOW === 'collab' && USERS.length < 2) {
  throw new Error('collab 场景需要 LOADTEST_USERS 至少包含 2 个用户（例如 user1:pass1,user2:pass2）');
}
if (FLOW === 'workflow' && !ADMIN) {
  throw new Error('workflow 场景需要 LOADTEST_ADMIN_USERNAME / LOADTEST_ADMIN_PASSWORD（features.workflow 需开启）');
}
if (FLOW === 'knowledge' && (!ADMIN || !KB_KEY)) {
  throw new Error('knowledge 场景需要 LOADTEST_ADMIN_USERNAME / LOADTEST_ADMIN_PASSWORD / LOADTEST_KB_KEY（features.knowledge 需开启）');
}

const runStart = new Trend('run_start_duration', true);
const runTerminal = new Trend('run_terminal_duration', true);
const sseRun = new Trend('sse_run_duration', true);
const flowFail = new Rate('chat_flow_fail_rate');
const confirmFail = new Rate('confirm_flow_fail_rate');
const confirmWait = new Trend('confirm_wait_duration', true);
const confirmDecision = new Trend('confirm_decision_duration', true);
const collabFail = new Rate('collab_flow_fail_rate');
const branchFork = new Trend('branch_fork_duration', true);
const workflowFail = new Rate('workflow_flow_fail_rate');
const workflowRunDuration = new Trend('workflow_run_duration', true);
const workflowApproveDuration = new Trend('workflow_approve_duration', true);
const knowledgeFail = new Rate('knowledge_flow_fail_rate');
const knowledgeSearchDuration = new Trend('knowledge_search_duration', true);

const thresholds = {
  checks: ['rate>0.99'],
};
if (FLOW === 'chat' || FLOW === 'sse') {
  thresholds.chat_flow_fail_rate = ['rate<0.01'];
  thresholds.run_start_duration = ['p(95)<2000'];
  if (WAIT_RUN) {
    thresholds.run_terminal_duration = ['p(95)<30000'];
    if (WAIT_MODE === 'sse') {
      thresholds.sse_run_duration = ['p(95)<30000'];
    }
  }
} else if (FLOW === 'confirm') {
  thresholds.confirm_flow_fail_rate = ['rate<0.01'];
  thresholds.run_start_duration = ['p(95)<2000'];
  thresholds.run_terminal_duration = ['p(95)<30000'];
  thresholds.confirm_wait_duration = ['p(95)<30000'];
} else if (FLOW === 'collab') {
  thresholds.collab_flow_fail_rate = ['rate<0.01'];
} else if (FLOW === 'workflow') {
  thresholds.workflow_flow_fail_rate = ['rate<0.01'];
} else if (FLOW === 'knowledge') {
  thresholds.knowledge_flow_fail_rate = ['rate<0.01'];
}

export const options = {
  vus: Number(__ENV.VUS || 10),
  duration: __ENV.DURATION || '30s',
  thresholds,
};

const JSON_HEADERS = { 'Content-Type': 'application/json' };

function clearCookies() {
  try {
    http.cookieJar().clearAll();
  } catch (e) {
    // 兼容极旧 k6：无 clearAll 时沿用 VU cookie jar
  }
}

function parseJson(response) {
  try {
    return JSON.parse(response.body);
  } catch (e) {
    return null;
  }
}

function login(user, tag) {
  clearCookies();
  return http.post(`${BASE_URL}/api/v1/auth/login`,
    JSON.stringify({ username: user.username, password: user.password }),
    { headers: JSON_HEADERS, tags: { name: tag || 'login' } });
}

function api(method, path, body, tag) {
  const params = { headers: JSON_HEADERS, tags: { name: tag || `${method.toLowerCase()}_call` } };
  return http.request(method, `${BASE_URL}${path}`, body == null ? null : JSON.stringify(body), params);
}

function sleepSecondsOrZero() {
  if (SLEEP_SECONDS > 0) {
    sleep(SLEEP_SECONDS);
  }
}

function sessionPayload(title) {
  const payload = { title };
  if (AGENT_ID !== null) {
    payload.agentProfileId = AGENT_ID;
  }
  return payload;
}

function pollRunTerminal(runId) {
  const startedAt = Date.now();
  let last = { status: 'TIMEOUT' };
  while (Date.now() - startedAt < RUN_TIMEOUT_MS) {
    const response = http.get(`${BASE_URL}/api/v1/runs/${runId}`, { tags: { name: 'poll_run' } });
    if (response.status === 200) {
      const parsed = parseJson(response);
      if (parsed) {
        last = parsed;
        if (TERMINAL.includes(last.status)) {
          return { run: last, duration: Date.now() - startedAt };
        }
      }
    }
    sleep(0.5);
  }
  return { run: last, duration: Date.now() - startedAt };
}

function waitRunViaSse(runId) {
  const startedAt = Date.now();
  const timeoutSeconds = Math.max(1, Math.ceil((RUN_TIMEOUT_MS + 5000) / 1000));
  const response = http.get(`${BASE_URL}/api/v1/runs/${runId}/events?afterSeq=0`, {
    timeout: `${timeoutSeconds}s`,
    tags: { name: 'run_sse' },
  });
  const duration = Date.now() - startedAt;
  const ok = response.status === 200
    && typeof response.body === 'string'
    && response.body.includes('run.finished')
    && response.body.includes('COMPLETED');
  return { response, duration, ok };
}

export default function main() {
  if (FLOW === 'chat' || FLOW === 'sse') {
    chatFlow(USERS[(__VU - 1) % USERS.length], WAIT_MODE);
  } else if (FLOW === 'confirm') {
    confirmFlow();
  } else if (FLOW === 'collab') {
    const a = USERS[(__VU - 1) % USERS.length];
    const b = USERS[__VU % USERS.length];
    collabFlow(a, b);
  } else if (FLOW === 'workflow') {
    workflowFlow();
  } else if (FLOW === 'knowledge') {
    knowledgeFlow();
  }
}

function chatFlow(user, waitMode) {
  let failed = false;

  const loginRes = login(user, 'login');
  if (!check(loginRes, { 'login 200': (r) => r.status === 200 })) {
    flowFail.add(1);
    sleepSecondsOrZero();
    return;
  }

  const list = api('GET', '/api/v1/sessions?page=1&size=10', null, 'list_sessions');
  if (!check(list, { 'sessions list 200': (r) => r.status === 200 })) {
    failed = true;
  }

  const session = api('POST', '/api/v1/sessions', sessionPayload(`loadtest-${__VU}-${__ITER}-${Date.now()}`),
    'create_session');
  if (!check(session, { 'session 200': (r) => r.status === 200 })) {
    flowFail.add(failed ? 1 : 0);
    sleepSecondsOrZero();
    return;
  }
  const created = parseJson(session);
  const sessionId = created && created.id;
  if (!check(sessionId, { 'session id present': (v) => typeof v === 'number' && v > 0 })) {
    flowFail.add(1);
    sleepSecondsOrZero();
    return;
  }

  const started = api('POST', `/api/v1/sessions/${sessionId}/runs`, { content: '压测消息' }, 'start_run');
  runStart.add(started.timings.duration);
  if (!check(started, { 'run start 200': (r) => r.status === 200 })) {
    failed = true;
  } else if (WAIT_RUN) {
    const startedJson = parseJson(started);
    const runId = startedJson && startedJson.id;
    if (!check(runId, { 'run id present': (v) => typeof v === 'number' && v > 0 })) {
      failed = true;
    } else if (waitMode === 'sse') {
      const sse = waitRunViaSse(runId);
      runTerminal.add(sse.duration);
      sseRun.add(sse.duration);
      if (!check(sse.response, {
        'run sse 200 and finished': (r) => sse.ok && r.status === 200,
      })) {
        failed = true;
      }
    } else {
      const terminal = pollRunTerminal(runId);
      runTerminal.add(terminal.duration);
      if (!check(terminal.run, { 'run terminal COMPLETED': (v) => v.status === 'COMPLETED' })) {
        failed = true;
      }
    }
  }

  const deleted = api('DELETE', `/api/v1/sessions/${sessionId}`, null, 'delete_session');
  if (!check(deleted, { 'session delete 204': (r) => r.status === 204 })) {
    failed = true;
  }

  flowFail.add(failed ? 1 : 0);
  sleepSecondsOrZero();
}

function confirmFlow() {
  let failed = false;
  const loginRes = login(ADMIN, 'login_admin');
  if (!check(loginRes, { 'admin login 200': (r) => r.status === 200 })) {
    confirmFail.add(1);
    sleepSecondsOrZero();
    return;
  }

  const session = api('POST', '/api/v1/sessions', sessionPayload(`loadtest-confirm-${__VU}-${__ITER}-${Date.now()}`),
    'create_session');
  if (!check(session, { 'session 200': (r) => r.status === 200 })) {
    confirmFail.add(failed ? 1 : 0);
    sleepSecondsOrZero();
    return;
  }
  const sessionId = parseJson(session).id;

  const started = api('POST', `/api/v1/sessions/${sessionId}/runs`, { content: CONFIRM_PROMPT }, 'start_run');
  runStart.add(started.timings.duration);
  if (!check(started, { 'run start 200': (r) => r.status === 200 })) {
    confirmFail.add(1);
    api('DELETE', `/api/v1/sessions/${sessionId}`, null, 'delete_session');
    sleepSecondsOrZero();
    return;
  }
  const runId = parseJson(started).id;
  const waitStartedAt = Date.now();

  let stepId = null;
  let runTerminalSeen = null;
  let decisionDuration = 0;

  while (Date.now() - waitStartedAt < RUN_TIMEOUT_MS) {
    const runRes = api('GET', `/api/v1/runs/${runId}`, null, 'poll_run');
    if (runRes.status === 200) {
      const run = parseJson(runRes);
      if (run && TERMINAL.includes(run.status)) {
        runTerminalSeen = run;
        break;
      }
      if (run && run.status === 'WAITING_CONFIRMATION' && stepId === null) {
        // 确认 gate 的 stepId 只在 SSE confirmation.required / Trace 事件中可靠获得；admin 场景从 Trace 轮询读取（异步写入，需重试）。
        const traceRes = api('GET', `/api/v1/admin/runs/${runId}/trace`, null, 'admin_trace');
        if (traceRes.status === 200) {
          const trace = parseJson(traceRes);
          const events = trace && Array.isArray(trace.events) ? trace.events : [];
          const confirmation = events.find((event) => event && event.type === 'confirmation.required');
          if (confirmation && confirmation.payloadJson) {
            const payload = parseJson({ body: confirmation.payloadJson });
            if (payload && typeof payload.stepId === 'number') {
              stepId = payload.stepId;
            }
          }
        }
        if (stepId !== null) {
          confirmWait.add(Date.now() - waitStartedAt);
          const decisionStarted = Date.now();
          const decision = api('POST', `/api/v1/runs/${runId}/confirm`,
            { stepId, approve: CONFIRM_APPROVE }, 'confirm_run');
          decisionDuration = Date.now() - decisionStarted;
          confirmDecision.add(decisionDuration);
          if (!check(decision, { 'confirm 204': (r) => r.status === 204 })) {
            failed = true;
          }
        }
      }
    }
    sleep(0.5);
  }

  if (stepId === null) {
    failed = true;
    confirmWait.add(Date.now() - waitStartedAt);
  }

  if (runTerminalSeen === null) {
    const terminal = pollRunTerminal(runId);
    runTerminal.add(terminal.duration);
    runTerminalSeen = terminal.run;
  } else {
    runTerminal.add(Date.now() - waitStartedAt);
  }
  if (!check(runTerminalSeen, { 'run terminal COMPLETED': (v) => v && v.status === 'COMPLETED' })) {
    failed = true;
  }

  api('DELETE', `/api/v1/sessions/${sessionId}`, null, 'delete_session');
  confirmFail.add(failed ? 1 : 0);
  sleepSecondsOrZero();
}

function collabFlow(userA, userB) {
  let failed = false;
  if (userA.username === userB.username) {
    throw new Error('collab 场景需要至少 2 个不同用户组成 LOADTEST_USERS');
  }

  const loginA = login(userA, 'login_a');
  if (!check(loginA, { 'user A login 200': (r) => r.status === 200 })) {
    collabFail.add(1);
    sleepSecondsOrZero();
    return;
  }
  const me = api('GET', '/api/v1/auth/me', null, 'auth_me');
  const meId = me.status === 200 && parseJson(me) ? parseJson(me).id : null;
  const session = api('POST', '/api/v1/sessions', sessionPayload(`loadtest-collab-${__VU}-${__ITER}-${Date.now()}`),
    'create_session');
  if (!check(session, { 'session 200': (r) => r.status === 200 })) {
    collabFail.add(1);
    sleepSecondsOrZero();
    return;
  }
  const sessionId = parseJson(session).id;

  // 解析成员 B 的用户 ID：优先 LOADTEST_PEER_USER_ID，否则用成员目录按用户名搜索（排除当前用户自身）。
  let peerId = PEER_USER_ID;
  if (peerId === null) {
    const directory = api('GET', `/api/v1/member-directory?q=${encodeURIComponent(userB.username)}`, null, 'member_directory');
    const items = parseJson(directory);
    const candidate = Array.isArray(items) ? items.find((item) => item && item.id !== meId) : null;
    if (check(directory, { 'member directory 200': (r) => r.status === 200 })
      && check(candidate, { 'member directory has peer': (item) => item != null })) {
      peerId = candidate.id;
    }
  }
  if (peerId === null) {
    failed = true;
  }

  if (peerId !== null) {
    const shared = api('POST', `/api/v1/sessions/${sessionId}/members`,
      { userId: peerId, role: 'PARTICIPANT' }, 'share_session');
    if (!check(shared, { 'share session 200': (r) => r.status === 200 })) {
      failed = true;
    }

    const loginB = login(userB, 'login_b');
    if (!check(loginB, { 'user B login 200': (r) => r.status === 200 })) {
      failed = true;
    } else {
      const chat = api('POST', `/api/v1/sessions/${sessionId}/chat-messages`,
        { content: `loadtest 协作消息 ${__VU}-${__ITER}` }, 'chat_message');
      if (!check(chat, { 'peer chat message 200': (r) => r.status === 200 })) {
        failed = true;
      }
      const detail = api('GET', `/api/v1/sessions/${sessionId}`, null, 'session_detail_as_peer');
      if (!check(detail, { 'peer can read shared session': (r) => r.status === 200 })) {
        failed = true;
      }
    }

    // 重新以 Owner 身份操作分支（fork → merge），覆盖会话协作与分支链路。
    const reloginA = login(userA, 'login_a_again');
    if (!check(reloginA, { 'user A relogin 200': (r) => r.status === 200 })) {
      failed = true;
    } else {
      const forkStarted = Date.now();
      const fork = api('POST', `/api/v1/sessions/${sessionId}/fork`, {}, 'fork_session');
      if (!check(fork, { 'fork 200': (r) => r.status === 200 })) {
        failed = true;
      } else {
        const branch = parseJson(fork);
        const branchId = branch && branch.id;
        if (branchId && branchId > 0) {
          const merge = api('POST', `/api/v1/sessions/${branchId}/merge`,
            { artifactConflictPolicy: 'RENAME' }, 'merge_branch');
          if (!check(merge, { 'merge branch 200': (r) => r.status === 200 })) {
            failed = true;
          }
          branchFork.add(Date.now() - forkStarted);
          api('DELETE', `/api/v1/sessions/${branchId}`, null, 'delete_branch');
        } else {
          failed = true;
        }
      }
    }
  }

  api('DELETE', `/api/v1/sessions/${sessionId}`, null, 'delete_session');
  collabFail.add(failed ? 1 : 0);
  sleepSecondsOrZero();
}

function workflowFlow() {
  let failed = false;
  const loginRes = login(ADMIN, 'login_admin');
  if (!check(loginRes, { 'admin login 200': (r) => r.status === 200 })) {
    workflowFail.add(1);
    sleepSecondsOrZero();
    return;
  }

  const workflowName = `loadtest-wf-${__VU}-${__ITER}-${Date.now()}`;
  const create = api('POST', '/api/v1/admin/workflows', {
    name: workflowName,
    description: 'k6 workflow approval smoke',
    enabled: true,
    steps: [{ name: '人工审批', type: 'approval' }],
  }, 'create_workflow');
  if (!check(create, { 'workflow create 200': (r) => r.status === 200 })) {
    workflowFail.add(1);
    sleepSecondsOrZero();
    return;
  }
  const workflowId = parseJson(create).id;
  const runStartedAt = Date.now();
  let runId = null;

  const start = api('POST', `/api/v1/admin/workflows/${workflowId}/run`,
    { input: `loadtest approval ${__VU}-${__ITER}` }, 'start_workflow_run');
  if (!check(start, { 'workflow run 200': (r) => r.status === 200 })) {
    failed = true;
  } else {
    const startedRun = parseJson(start);
    runId = startedRun && startedRun.id;
    let waiting = false;
    while (Date.now() - runStartedAt < RUN_TIMEOUT_MS) {
      const detail = api('GET', `/api/v1/admin/workflow-runs/${runId}`, null, 'poll_workflow_run');
      if (detail.status === 200) {
        const view = parseJson(detail);
        if (view && view.status === 'WAITING_APPROVAL') {
          waiting = true;
          break;
        }
        if (view && TERMINAL.includes(view.status)) {
          break;
        }
      }
      sleep(0.5);
    }
    if (!check(waiting, { 'workflow waiting approval': (v) => v === true })) {
      failed = true;
    } else {
      const approveStarted = Date.now();
      const decision = api('POST', `/api/v1/admin/workflow-runs/${runId}/steps/0/decision`,
        { approve: true, comment: 'k6 approve' }, 'approve_workflow');
      workflowApproveDuration.add(Date.now() - approveStarted);
      if (!check(decision, { 'workflow decision 200': (r) => r.status === 200 })) {
        failed = true;
      } else {
        let completed = false;
        while (Date.now() - approveStarted < RUN_TIMEOUT_MS) {
          const detail = api('GET', `/api/v1/admin/workflow-runs/${runId}`, null, 'poll_workflow_run');
          if (detail.status === 200) {
            const view = parseJson(detail);
            if (view && view.status === 'COMPLETED') {
              completed = true;
              break;
            }
            if (view && (view.status === 'FAILED' || view.status === 'CANCELLED')) {
              break;
            }
          }
          sleep(0.5);
        }
        workflowRunDuration.add(Date.now() - runStartedAt);
        if (!check(completed, { 'workflow completed': (v) => v === true })) {
          failed = true;
        }
      }
    }
  }

  const deleted = api('DELETE', `/api/v1/admin/workflows/${workflowId}`, null, 'delete_workflow');
  if (!check(deleted, { 'workflow delete 204': (r) => r.status === 204 })) {
    failed = true;
  }
  workflowFail.add(failed ? 1 : 0);
  sleepSecondsOrZero();
}

function knowledgeFlow() {
  let failed = false;
  const loginRes = login(ADMIN, 'login_admin');
  if (!check(loginRes, { 'admin login 200': (r) => r.status === 200 })) {
    knowledgeFail.add(1);
    sleepSecondsOrZero();
    return;
  }

  const bases = api('GET', '/api/v1/knowledge/bases', null, 'list_knowledge_bases');
  if (!check(bases, { 'knowledge bases 200': (r) => r.status === 200 })) {
    failed = true;
  }

  const search = api('POST', `/api/v1/admin/knowledge-bases/${encodeURIComponent(KB_KEY)}/search`,
    { query: KB_QUERY, topK: 5 }, 'knowledge_search');
  knowledgeSearchDuration.add(search.timings.duration);
  if (!check(search, {
    'knowledge search 200': (r) => r.status === 200,
    'knowledge search returns array': (r) => Array.isArray(parseJson(r)),
  })) {
    failed = true;
  }

  knowledgeFail.add(failed ? 1 : 0);
  sleepSecondsOrZero();
}
