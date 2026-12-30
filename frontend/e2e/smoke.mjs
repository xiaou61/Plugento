#!/usr/bin/env node
// 零依赖 HTTP E2E smoke（ADR-0078，Node 18+）：登录 → 会话列表 → 创建会话 →（可选）发起 Run 并等待终态 → 删除会话。
// 用法: E2E_BASE_URL=http://localhost:8080 E2E_USERNAME=<username> E2E_PASSWORD=<password> node smoke.mjs
// 可选: E2E_RUN_FLOW=1（需要目标环境有可用默认模型/Agent，会真实发起一次 Run 并轮询终态）
//       E2E_AGENT_ID=<id>、E2E_RUN_TIMEOUT_MS=60000
import assert from 'node:assert/strict';

const BASE = (process.env.E2E_BASE_URL || 'http://localhost:8080').replace(/\/+$/, '');
const USERNAME = process.env.E2E_USERNAME;
const PASSWORD = process.env.E2E_PASSWORD;
if (!USERNAME || !PASSWORD) {
  console.error('E2E_USERNAME and E2E_PASSWORD environment variables are required');
  process.exit(2);
}
const RUN_FLOW = process.env.E2E_RUN_FLOW === '1';
const AGENT_ID = process.env.E2E_AGENT_ID ? Number(process.env.E2E_AGENT_ID) : null;
const RUN_TIMEOUT_MS = Number(process.env.E2E_RUN_TIMEOUT_MS || 60000);

async function json(response) {
  const text = await response.text();
  try { return JSON.parse(text); } catch { return text; }
}

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function main() {
  const login = await fetch(`${BASE}/api/v1/auth/login`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ username: USERNAME, password: PASSWORD }),
  });
  assert.equal(login.status, 200, `login status ${login.status}: ${await login.text()}`);
  const setCookie = login.headers.getSetCookie ? login.headers.getSetCookie() : [login.headers.get('set-cookie')];
  const cookie = setCookie.filter(Boolean)[0].split(';', 1)[0];

  const sessionPayload = { title: 'e2e smoke' };
  if (AGENT_ID !== null) {
    sessionPayload.agentProfileId = AGENT_ID;
  }
  const session = await fetch(`${BASE}/api/v1/sessions`, {
    method: 'POST', headers: { 'Content-Type': 'application/json', Cookie: cookie },
    body: JSON.stringify(sessionPayload),
  });
  assert.equal(session.status, 200, `create session status ${session.status}`);
  const sessionId = (await json(session)).id;
  assert.ok(sessionId > 0, 'session id missing');

  const list = await fetch(`${BASE}/api/v1/sessions?page=1&size=20`, { headers: { Cookie: cookie } });
  assert.equal(list.status, 200, `list sessions status ${list.status}`);
  const listed = await json(list);
  assert.ok(Array.isArray(listed.items) && listed.items.some((item) => item.id === sessionId),
    'created session should appear in session list');

  if (RUN_FLOW) {
    const started = await fetch(`${BASE}/api/v1/sessions/${sessionId}/runs`, {
      method: 'POST', headers: { 'Content-Type': 'application/json', Cookie: cookie },
      body: JSON.stringify({ content: 'E2E smoke：请回复 1' }),
    });
    assert.equal(started.status, 200, `start run status ${started.status}: ${await started.clone().text()}`);
    const runId = (await json(started)).id;
    assert.ok(runId > 0, 'run id missing');
    const deadline = Date.now() + RUN_TIMEOUT_MS;
    let run = null;
    while (Date.now() < deadline) {
      const response = await fetch(`${BASE}/api/v1/runs/${runId}`, { headers: { Cookie: cookie } });
      assert.equal(response.status, 200, `get run status ${response.status}`);
      run = await json(response);
      if (['COMPLETED', 'FAILED', 'CANCELLED'].includes(run.status)) {
        break;
      }
      await sleep(500);
    }
    assert.ok(run && ['COMPLETED', 'FAILED', 'CANCELLED'].includes(run.status),
      `run ${runId} did not reach terminal state within ${RUN_TIMEOUT_MS}ms`);
    assert.equal(run.status, 'COMPLETED',
      `run ${runId} ended with ${run.status}${run.errorMessage ? `: ${run.errorMessage}` : ''}`);
    console.log(`E2E run flow OK (run ${runId}, status ${run.status})`);
  }

  const deleted = await fetch(`${BASE}/api/v1/sessions/${sessionId}`, { method: 'DELETE', headers: { Cookie: cookie } });
  assert.equal(deleted.status, 204, `delete session status ${deleted.status}`);
  console.log(`E2E smoke OK (session ${sessionId})`);
}

main().catch((error) => { console.error(error); process.exit(1); });
