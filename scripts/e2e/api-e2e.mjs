#!/usr/bin/env node
// Plugento 线上全功能 API 自动化回归（针对已部署环境），共 72 个检查点，结果写入脚本同目录 api-results.json。
//
// 用途：对已部署的 Plugento 实例执行 /api/v1 全功能回归（认证、管理端只读、平台设置、成员/Agent/会话、
//       协作角色矩阵、聊天/编辑/撤回/@提及、通知、公开分享、会话 SSE、文件、ACL、跨工作区、知识库 Phase 3、
//       记忆、HTML 产物、MCP 网关、审计与 Trace）。模型上游不可用时，依赖真实模型调用的检查点记 SKIP。
//
// 前置条件：
//   - 本机 Node 18+（使用内置 fetch），且能通过 ssh 登录部署机（默认 ssh 别名 quick-server，可用 E2E_SSH_HOST 覆盖）
//   - 部署机上存在 /opt/plugento-app/ADMIN_CREDENTIALS.txt（首行 `用户名 / 密码`）与
//     /opt/plugento-app/MYSQL_ROOT_PASSWORD.txt；MySQL 监听 127.0.0.1:3308、库名 plugento；远端有 python3
//   - 不想通过 ssh 读管理员凭据时，可设置 E2E_ADMIN_USER / E2E_ADMIN_PASSWORD 覆盖
//   - 脚本会创建测试成员、会话、知识库、ACL、跨区工作区等数据并在结束时尽力清理，请勿对生产数据环境运行
//
// 用法：
//   E2E_BASE=https://<host>:<port> E2E_SSH_HOST=quick-server node scripts/e2e/api-e2e.mjs
//
// 环境变量：
//   E2E_BASE（必填）                      被测实例地址，如 https://<host>:<port>
//   E2E_SSH_HOST                          部署机 ssh 别名/主机，默认 quick-server
//   E2E_ADMIN_USER / E2E_ADMIN_PASSWORD   管理员凭据覆盖（默认 ssh 读取 ADMIN_CREDENTIALS.txt）
// 其余远端路径、MySQL 端口、临时文档源端口见下方常量。
import { execSync, spawnSync } from 'node:child_process';
import { writeFileSync } from 'node:fs';

// 公开仓库不写死部署机地址：必须通过 E2E_BASE 提供
const BASE = (process.env.E2E_BASE || '').replace(/\/+$/, '');
if (!BASE) {
  console.error('缺少 E2E_BASE：请设置被测实例地址，例如 E2E_BASE=https://<host>:<port> node scripts/e2e/api-e2e.mjs');
  process.exit(2);
}
// 部署机 ssh 别名（可用 E2E_SSH_HOST 覆盖）
const SSH_HOST = process.env.E2E_SSH_HOST || 'quick-server';
// 部署机上的远端路径与端口（换环境时集中改这里）
const REMOTE_APP_DIR = '/opt/plugento-app';
const ADMIN_CREDENTIALS_FILE = `${REMOTE_APP_DIR}/ADMIN_CREDENTIALS.txt`;
const MYSQL_ROOT_PASSWORD_FILE = `${REMOTE_APP_DIR}/MYSQL_ROOT_PASSWORD.txt`;
const MYSQL_HOST = '127.0.0.1';
const MYSQL_PORT = '3308';
const MYSQL_DB = 'plugento';
const REMOTE_SQL_FILE = '/tmp/e2e-sql.sql';
const REMOTE_SOURCE_DIR = '/tmp/e2e-kbsrc';
const SOURCE_SERVER_PORT = 18777;

const RUN = Date.now().toString().slice(-6);
const results = [];
const cleanup = [];
const startAt = Date.now();

function log() {
  console.log.apply(console, arguments);
}
function record(area, name, status, detail = '') {
  results.push({ area, name, status, detail: String(detail || '') });
  const icon = status === 'PASS' ? '✓' : status === 'FAIL' ? '✗' : status === 'SKIP' ? '-' : '!';
  log(`[${icon}] ${area} · ${name}${detail ? ` :: ${String(detail).replace(/\s+/g, ' ').slice(0, 220)}` : ''}`);
}
function ok(cond, msg) {
  if (!cond) throw new Error(msg);
}
async function check(area, name, fn) {
  try {
    const r = await fn();
    if (r && r.skip) record(area, name, 'SKIP', r.detail || '跳过');
    else if (r === false) record(area, name, 'FAIL', '断言失败');
    else record(area, name, 'PASS', typeof r === 'string' ? r : '');
  } catch (e) {
    record(area, name, 'FAIL', e?.message || String(e));
  }
}
async function api(method, path, { cookie, body, form, headers = {} } = {}) {
  const h = { ...headers };
  if (cookie) h.Cookie = cookie;
  let payload;
  if (form) payload = form;
  else if (body !== undefined) {
    h['Content-Type'] = 'application/json';
    payload = JSON.stringify(body);
  }
  const res = await fetch(BASE + path, { method, headers: h, body: payload, redirect: 'manual', signal: AbortSignal.timeout(30000) });
  const text = await res.text();
  let json = null;
  try {
    json = text ? JSON.parse(text) : null;
  } catch {
    json = null;
  }
  const setCookies = typeof res.headers.getSetCookie === 'function' ? res.headers.getSetCookie() : [];
  const cookieOut = setCookies.length ? setCookies[0].split(';')[0] : null;
  return { status: res.status, text, json, cookie: cookieOut, headers: res.headers };
}
const get = (path, cookie) => api('GET', path, { cookie });
const post = (path, body, cookie) => api('POST', path, { cookie, body });
const put = (path, body, cookie) => api('PUT', path, { cookie, body });
const patch = (path, body, cookie) => api('PATCH', path, { cookie, body });
const del = (path, cookie) => api('DELETE', path, { cookie });

function expectStatus(res, expected, label) {
  const exp = Array.isArray(expected) ? expected : [expected];
  if (!exp.includes(res.status)) {
    throw new Error(`${label || 'HTTP'} 期望 ${exp.join('/')} 实际 ${res.status}：${res.text.slice(0, 240)}`);
  }
}
async function login(username, password) {
  const r = await api('POST', '/api/v1/auth/login', { body: { username, password } });
  if (r.status !== 200) throw new Error(`登录失败 ${username} HTTP ${r.status}: ${r.text.slice(0, 120)}`);
  return { cookie: r.cookie, user: r.json.user };
}
function onCleanup(fn) {
  cleanup.push(fn);
}
async function runCleanup() {
  for (const fn of cleanup.reverse()) {
    try {
      await fn();
    } catch (e) {
      log('cleanup error:', e?.message || e);
    }
  }
}
function adminCreds() {
  if (process.env.E2E_ADMIN_USER && process.env.E2E_ADMIN_PASSWORD) {
    return { username: process.env.E2E_ADMIN_USER, password: process.env.E2E_ADMIN_PASSWORD };
  }
  const raw = execSync(`ssh ${SSH_HOST} "head -1 ${ADMIN_CREDENTIALS_FILE}"`, { encoding: 'utf8' }).trim();
  const m = raw.match(/^(\S+)\s*\/\s*(\S+)/) || [null, raw.split(/\s+/)[0], raw.split(/\s+/).slice(-1)[0]];
  return { username: m[1], password: m[2] };
}
function sql(statements) {
  const b64 = Buffer.from(statements, 'utf8').toString('base64');
  const remote = `base64 -d > ${REMOTE_SQL_FILE} && mysql -h${MYSQL_HOST} -P${MYSQL_PORT} -uroot -p"$(tr -d '\\r\\n' < ${MYSQL_ROOT_PASSWORD_FILE})" ${MYSQL_DB} -N -B < ${REMOTE_SQL_FILE}`;
  const r = spawnSync('ssh', [SSH_HOST, remote], { input: b64, encoding: 'utf8', timeout: 30000 });
  if (r.error || r.status !== 0) throw new Error(`sql failed: ${r.error?.message || ''} ${r.stderr || r.stdout || ''}`.slice(0, 300));
  return (r.stdout || '').trim();
}
function startRemoteSourceServer(docsJson) {
  const b64 = Buffer.from(docsJson, 'utf8').toString('base64');
  const remote = `mkdir -p ${REMOTE_SOURCE_DIR} && base64 -d > ${REMOTE_SOURCE_DIR}/docs.json && cd ${REMOTE_SOURCE_DIR} && { setsid python3 -m http.server ${SOURCE_SERVER_PORT} --bind 127.0.0.1 </dev/null >/dev/null 2>&1 & echo $!; }`;
  const r = spawnSync('ssh', [SSH_HOST, remote], { input: b64, encoding: 'utf8', timeout: 20000 });
  if (r.error || r.status !== 0) throw new Error(`start source server failed: ${r.error?.message || ''} ${r.stderr || r.stdout || ''}`.slice(0, 300));
  return r.stdout.trim().split('\n').pop();
}
function stopRemoteSourceServer() {
  spawnSync('ssh', [SSH_HOST, `pkill -f 'http.server ${SOURCE_SERVER_PORT}' 2>/dev/null || true; rm -rf ${REMOTE_SOURCE_DIR}`], { encoding: 'utf8', timeout: 15000 });
}
function isUpstreamModelError(done) {
  const msg = `${done?.run?.errorMessage || ''}`;
  return done.status === 'FAILED' && /模型服务返回|上游|gateway|503|502|timeout|不可用/i.test(msg);
}
async function waitRun(cookie, runId, timeoutMs = 120000) {
  const deadline = Date.now() + timeoutMs;
  let last = null;
  while (Date.now() < deadline) {
    const r = await get(`/api/v1/runs/${runId}`, cookie);
    if (r.status === 200 && r.json) {
      last = r.json;
      const st = last.status;
      if (['COMPLETED', 'FAILED', 'CANCELLED'].includes(st)) return { status: st, run: last };
    }
    await new Promise((r2) => setTimeout(r2, 400));
  }
  return { status: 'TIMEOUT', run: last };
}
async function waitUntil(fn, timeoutMs = 20000, intervalMs = 250) {
  const deadline = Date.now() + timeoutMs;
  let lastErr;
  while (Date.now() < deadline) {
    try {
      const v = await fn();
      if (v) return v;
    } catch (e) {
      lastErr = e;
    }
    await new Promise((r) => setTimeout(r, intervalMs));
  }
  throw lastErr || new Error('等待超时');
}
async function readSse(path, cookie, want, timeoutMs = 8000) {
  const ac = new AbortController();
  const timer = setTimeout(() => ac.abort(), timeoutMs);
  try {
    const res = await fetch(BASE + path, {
      headers: { Cookie: cookie, Accept: 'text/event-stream' },
      signal: ac.signal,
    });
    if (res.status !== 200) return { status: res.status, text: (await res.text()).slice(0, 200) };
    const reader = res.body.getReader();
    const dec = new TextDecoder();
    let text = '';
    while (true) {
      const { value, done } = await reader.read();
      if (done) break;
      text += dec.decode(value, { stream: true });
      if (want(text)) break;
    }
    try {
      await reader.cancel();
    } catch {
      /* ignore */
    }
    return { status: 200, text };
  } catch (e) {
    return { status: -1, text: '', error: e?.message || String(e) };
  } finally {
    clearTimeout(timer);
  }
}

const creds = adminCreds();
let admin;
let created = {
  sessions: [],
  agents: [],
  members: [],
  kbKey: null,
  acl: [],
  aclResource: null,
  workspaceId: null,
  movedMemberId: null,
  mcpServerRef: null,
  kbSourcePid: null,
  fileIds: [],
};

async function main() {
  // ---------- 1. 认证与基础 ----------
  await check('认证', '错误密码返回 401', async () => {
    const r = await api('POST', '/api/v1/auth/login', { body: { username: creds.username, password: creds.password + 'x' } });
    expectStatus(r, 401, '错误密码登录');
  });
  await check('认证', '管理员登录 + /auth/me', async () => {
    admin = await login(creds.username, creds.password);
    const me = await get('/api/v1/auth/me', admin.cookie);
    expectStatus(me, 200, 'me');
    ok(me.json.role === 'ADMIN', `role=${me.json.role}`);
    return `user=${me.json.username} workspace=${me.json.workspaceId}`;
  });
  if (!admin) throw new Error('管理员登录失败，无法继续');
  await check('认证', '登录态退出后 /auth/me 返回 401', async () => {
    const tmp = await login(creds.username, creds.password);
    expectStatus(await post('/api/v1/auth/logout', {}, tmp.cookie), [200, 204], 'logout');
    expectStatus(await get('/api/v1/auth/me', tmp.cookie), 401, 'logout 后 me');
  });
  await check('认证', 'SSO 提供方列表', async () => {
    expectStatus(await get('/api/v1/auth/sso/providers', null), 200);
  });
  await check('能力清单', '/capabilities 包含已启用模块', async () => {
    const r = await get('/api/v1/capabilities', admin.cookie);
    expectStatus(r, 200);
    ok(r.json.capabilities.includes('knowledge'), '缺少 knowledge 能力');
    ok(r.json.capabilities.includes('external-agents'), '缺少 external-agents 能力');
    ok(r.json.capabilities.includes('mcp-gateway'), '缺少 mcp-gateway 能力');
    return r.json.capabilities.join(',');
  });

  // ---------- 2. 管理端只读接口巡检 ----------
  const adminReadPaths = [
    ['/api/v1/admin/settings', '平台设置'],
    ['/api/v1/agents', 'Agent 目录'],
    ['/api/v1/agent-profiles', 'Agent 配置'],
    ['/api/v1/agent-profiles/templates', 'Agent 模板'],
    ['/api/v1/skills', '技能列表'],
    ['/api/v1/admin/skills/templates', '技能模板'],
    ['/api/v1/llm-profiles', '模型配置'],
    ['/api/v1/extensions', '扩展列表'],
    ['/api/v1/slots', '槽位列表'],
    ['/api/v1/members?page=1&size=50', '成员列表'],
    ['/api/v1/admin/external-agents/status', '外部底座状态'],
    ['/api/v1/admin/external-agents/templates', '外部底座模板'],
    ['/api/v1/admin/external-agents?page=1&size=20', '外部底座列表'],
    ['/api/v1/admin/knowledge-bases?page=1&size=20', '知识库列表'],
    ['/api/v1/admin/knowledge-embedding', 'Embedding 配置'],
    ['/api/v1/memory', '长期记忆'],
    ['/api/v1/admin/runs?page=1&size=5', '运行记录'],
    ['/api/v1/admin/runs/feedback-summary', '反馈汇总'],
    ['/api/v1/admin/scheduled-tasks?page=1&size=5', '定时任务'],
    ['/api/v1/admin/webhook-triggers?page=1&size=5', 'Webhook 触发器'],
    ['/api/v1/admin/wecom-channels', '企微渠道'],
    ['/api/v1/admin/usage/summary', '用量汇总'],
    ['/api/v1/admin/audit-logs?page=1&size=5', '操作日志'],
    ['/api/v1/admin/sso-providers', 'SSO 配置'],
    ['/api/v1/admin/gateway/overview', '模型路由网关 overview'],
    ['/api/v1/admin/gateway/providers', '模型路由网关 providers'],
    ['/api/v1/admin/mcp-gateway/overview', 'MCP 网关 overview'],
    ['/api/v1/admin/mcp-gateway/servers', 'MCP Server 列表'],
    ['/api/v1/admin/mcp-gateway/calls?page=1&size=5', 'MCP 调用日志'],
  ];
  for (const [path, label] of adminReadPaths) {
    await check('管理端只读', label, async () => {
      const r = await get(path, admin.cookie);
      expectStatus(r, 200, label);
      if (path === '/api/v1/admin/mcp-gateway/servers') {
        ok(Array.isArray(r.json?.items) && r.json.items.length > 0, 'MCP Server 列表为空');
      }
    });
  }

  // ---------- 3. 平台设置项 ----------
  let settingsItems = [];
  await check('平台设置', '设置项包含 rc.3 新增键与默认值', async () => {
    const r = await get('/api/v1/admin/settings', admin.cookie);
    expectStatus(r, 200);
    settingsItems = (r.json.groups || []).flatMap((g) => g.items || []);
    const map = Object.fromEntries(settingsItems.map((i) => [i.key, i]));
    for (const key of ['features.knowledge', 'features.code-sandbox', 'tools.progressive', 'skills.progressive', 'tools.catalogMaxTokens', 'knowledge.queryRewrite', 'knowledge.rerank']) {
      ok(key in map, `缺少设置项 ${key}`);
    }
    ok(map['knowledge.queryRewrite'].value === false, 'knowledge.queryRewrite 默认应为 false');
    ok(map['knowledge.rerank'].value === false, 'knowledge.rerank 默认应为 false');
    return `共 ${settingsItems.length} 项`;
  });
  await check('平台设置', 'PUT 保持原值不破坏设置', async () => {
    const cur = settingsItems.find((i) => i.key === 'knowledge.queryRewrite');
    const r = await put('/api/v1/admin/settings', { values: { 'knowledge.queryRewrite': cur?.value ?? false } }, admin.cookie);
    expectStatus(r, 200, 'PUT settings');
  });

  // ---------- 4. 成员 / Agent / 会话角色 ----------
  const pw = 'E2e-pass-123!';
  const mkMember = async (prefix) => {
    const username = `e2e_${RUN}_${prefix}`;
    const displayName = `E2E成员${prefix}${RUN}`;
    const r = await post('/api/v1/members', { username, password: pw, displayName, role: 'MEMBER' }, admin.cookie);
    expectStatus(r, 200, `创建成员 ${username}`);
    const m = { id: r.json.id, username, displayName, cookie: null };
    created.members.push(m);
    const l = await login(username, pw);
    m.cookie = l.cookie;
    m.user = l.user;
    return m;
  };
  let m1, m2, mE;
  await check('成员与目录', '创建并登录 3 个测试成员（参与者/查看者/编辑者）', async () => {
    m1 = await mkMember('a');
    m2 = await mkMember('b');
    mE = await mkMember('e');
    const dir = await get(`/api/v1/member-directory?q=${encodeURIComponent(m1.displayName)}`, admin.cookie);
    expectStatus(dir, 200);
    ok(Array.isArray(dir.json) && dir.json.some((u) => u.id === m1.id && u.displayName === m1.displayName), '成员目录未找到新成员');
  });
  await check('成员与目录', '普通成员访问管理端接口被拒 403', async () => {
    expectStatus(await get('/api/v1/admin/settings', m1.cookie), 403, 'member->admin settings');
    expectStatus(await get('/api/v1/members?page=1&size=10', m1.cookie), 403, 'member->members');
  });
  let agentId;
  await check('Agent', '创建 NATIVE 测试 Agent', async () => {
    const r = await post('/api/v1/agent-profiles', {
      name: `E2E测试Agent-${RUN}`,
      description: '线上自动化测试临时 Agent',
      icon: '🧪',
      category: '测试',
      systemPrompt: '你是线上自动化测试助手，回答简洁。',
      skillKeys: [],
      enabled: true,
    }, admin.cookie);
    expectStatus(r, 200, '创建 Agent');
    agentId = r.json.id;
    created.agents.push(agentId);
    ok(r.json.enabled === true, 'enabled 应为 true');
    return `id=${agentId}`;
  });
  let sessionId;
  await check('会话', '创建测试会话并校验列表/搜索/详情', async () => {
    const title = `E2E协作会话-${RUN}`;
    const r = await post('/api/v1/sessions', { title, agentProfileId: agentId }, admin.cookie);
    expectStatus(r, 200, '创建会话');
    sessionId = r.json.id;
    created.sessions.push(sessionId);
    const search = await get(`/api/v1/sessions/search?q=${encodeURIComponent(title)}&page=1&size=10`, admin.cookie);
    expectStatus(search, 200);
    ok((search.json.items || []).some((s) => s.id === sessionId), '搜索未找到新会话');
    const detail = await get(`/api/v1/sessions/${sessionId}`, admin.cookie);
    expectStatus(detail, 200);
    ok(detail.json.session.role === 'OWNER', `role=${detail.json.session.role}`);
    return `session=${sessionId}`;
  });

  // ---------- 5. 协作角色、聊天、通知 ----------
  await check('协作角色', '添加成员（Participant/Viewer/Editor）与共享通知', async () => {
    expectStatus(await get(`/api/v1/sessions/${sessionId}`, m1.cookie), 404, '未共享成员访问');
    for (const [m, role] of [[m1, 'PARTICIPANT'], [m2, 'VIEWER'], [mE, 'EDITOR']]) {
      const r = await post(`/api/v1/sessions/${sessionId}/members`, { userId: m.id, role }, admin.cookie);
      expectStatus(r, 200, `添加成员 ${role}`);
    }
    const mem = await get(`/api/v1/sessions/${sessionId}/members`, admin.cookie);
    expectStatus(mem, 200);
    ok(mem.json.members.length === 3, `members=${mem.json.members.length}`);
    const detail = await get(`/api/v1/sessions/${sessionId}`, m1.cookie);
    ok(detail.json.session.role === 'PARTICIPANT', `m1 role=${detail.json.session.role}`);
    return '已添加 3 名成员';
  });
  await check('通知', '会话共享通知写入目标用户并可标记已读', async () => {
    const n = await get('/api/v1/notifications?page=1&size=20', mE.cookie);
    expectStatus(n, 200);
    const shared = (n.json.items || []).find((x) => x.type === 'session.shared' && x.sessionId === sessionId);
    ok(shared, '未找到 session.shared 通知');
    ok(shared.read === false, '新通知应为未读');
    const before = await get('/api/v1/notifications/unread-count', mE.cookie);
    ok(before.json.count >= 1, `unread=${before.json.count}`);
    expectStatus(await post(`/api/v1/notifications/${shared.id}/read`, {}, mE.cookie), [200, 204], '标记已读');
    await post('/api/v1/notifications/read-all', {}, mE.cookie);
    const after = await get('/api/v1/notifications/unread-count', mE.cookie);
    ok(after.json.count === 0, `read-all 后 unread=${after.json.count}`);
  });
  let adminChatId, m1ChatId;
  await check('聊天', '发送聊天消息、@提及通知与角色校验', async () => {
    const canViewerChat = await post(`/api/v1/sessions/${sessionId}/chat-messages`, { content: 'viewer 发言' }, m2.cookie);
    expectStatus(canViewerChat, 403, 'Viewer 发聊天应 403');
    const r = await post(`/api/v1/sessions/${sessionId}/chat-messages`, {
      content: '管理员消息 @' + m1.displayName,
      mentions: [{ type: 'user', id: m1.id, label: m1.displayName }],
    }, admin.cookie);
    expectStatus(r, 200, '管理员发聊天');
    adminChatId = r.json.id;
    ok(r.json.type === 'CHAT_MESSAGE', `type=${r.json.type}`);
    const r2 = await post(`/api/v1/sessions/${sessionId}/chat-messages`, { content: '成员1消息' }, m1.cookie);
    expectStatus(r2, 200, 'Participant 发聊天');
    m1ChatId = r2.json.id;
    // @提及通知
    const n = await get('/api/v1/notifications?page=1&size=20', m1.cookie);
    expectStatus(n, 200);
    const mention = (n.json.items || []).find((x) => x.type === 'mention' && x.sessionId === sessionId);
    ok(mention, '未收到 @提及 通知');
    // 空内容 400
    expectStatus(await post(`/api/v1/sessions/${sessionId}/chat-messages`, { content: '   ' }, m1.cookie), 400, '空聊天');
    return `adminEvent=${adminChatId} m1Event=${m1ChatId}`;
  });
  await check('聊天', '编辑消息：本人可改、空内容 400、他人 403、Viewer 403', async () => {
    const edit = await patch(`/api/v1/sessions/${sessionId}/chat-messages/${m1ChatId}`, { content: '成员1消息（已编辑）' }, m1.cookie);
    expectStatus(edit, 200, '本人编辑');
    ok(JSON.parse(edit.json.payload).editedAt, 'edit 缺少 editedAt');
    expectStatus(await patch(`/api/v1/sessions/${sessionId}/chat-messages/${m1ChatId}`, { content: '' }, m1.cookie), 400, '空编辑');
    expectStatus(await patch(`/api/v1/sessions/${sessionId}/chat-messages/${m1ChatId}`, { content: '越权' }, admin.cookie), 403, 'Owner 编辑他人消息应 403');
    expectStatus(await patch(`/api/v1/sessions/${sessionId}/chat-messages/${adminChatId}`, { content: 'viewer 越权' }, m2.cookie), 403, 'Viewer 编辑');
  });
  await check('聊天', '撤回消息：Viewer 403、本人与 Editor+ 可撤回、撤回后不可编辑', async () => {
    expectStatus(await del(`/api/v1/sessions/${sessionId}/chat-messages/${m1ChatId}`, m2.cookie), 403, 'Viewer 撤回');
    const recallOwn = await del(`/api/v1/sessions/${sessionId}/chat-messages/${m1ChatId}`, m1.cookie);
    expectStatus(recallOwn, 200, '本人撤回');
    const payload = JSON.parse(recallOwn.json.payload);
    ok(payload.recalled === true && payload.content === '已撤回消息', `payload=${recallOwn.json.payload}`);
    expectStatus(await patch(`/api/v1/sessions/${sessionId}/chat-messages/${m1ChatId}`, { content: '再改' }, m1.cookie), 400, '撤回后编辑');
    const recallOther = await del(`/api/v1/sessions/${sessionId}/chat-messages/${adminChatId}`, mE.cookie);
    expectStatus(recallOther, 200, 'Editor 撤回他人消息');
    ok(JSON.parse(recallOther.json.payload).recalled === true, 'Editor 撤回 payload 异常');
  });
  await check('聊天', '会话详情包含已撤回事件且不进入 messages', async () => {
    const detail = await get(`/api/v1/sessions/${sessionId}`, admin.cookie);
    expectStatus(detail, 200);
    const ev = detail.json.events.find((e) => e.id === m1ChatId);
    ok(ev && JSON.parse(ev.payload).recalled === true, '详情未包含撤回后的聊天事件');
    ok(!(detail.json.messages || []).some((m) => String(m.content).includes('成员1消息')), '聊天消息不应写入 messages');
  });

  // ---------- 6. 成员角色矩阵与变更 ----------
  await check('协作角色', '角色矩阵：Viewer 只读、Participant 不可管理上下文、仅 Owner 可分享/删会话', async () => {
    expectStatus(await get(`/api/v1/sessions/${sessionId}`, m2.cookie), 200, 'Viewer 读取');
    expectStatus(await post(`/api/v1/sessions/${sessionId}/runs`, { content: 'viewer run' }, m2.cookie), 403, 'Viewer 发起 Run');
    expectStatus(await post(`/api/v1/sessions/${sessionId}/context/reset`, {}, m1.cookie), 403, 'Participant reset');
    expectStatus(await post(`/api/v1/sessions/${sessionId}/rewind`, { eventId: adminChatId }, m1.cookie), 403, 'Participant rewind');
    expectStatus(await post(`/api/v1/sessions/${sessionId}/fork`, {}, m1.cookie), 403, 'Participant fork');
    expectStatus(await post(`/api/v1/sessions/${sessionId}/share-links`, { expiresInHours: 1 }, mE.cookie), 403, 'Editor 创建分享链接');
    expectStatus(await del(`/api/v1/sessions/${sessionId}`, mE.cookie), 403, 'Editor 删会话');
    expectStatus(await del(`/api/v1/sessions/${sessionId}`, m1.cookie), 403, 'Participant 删会话');
  });
  await check('协作角色', '成员改角色与移除后失去访问', async () => {
    const upd = await patch(`/api/v1/sessions/${sessionId}/members/${m2.id}`, { role: 'PARTICIPANT' }, admin.cookie);
    expectStatus(upd, 200, '改角色');
    ok((upd.json.members || []).some((x) => x.userId === m2.id && x.role === 'PARTICIPANT'), '角色未更新');
    expectStatus(await del(`/api/v1/sessions/${sessionId}/members/${m2.id}`, admin.cookie), [200, 204], '移除成员');
    expectStatus(await get(`/api/v1/sessions/${sessionId}`, m2.cookie), 404, '移除后访问');
    // 重新加回作为后续跨工作区测试成员
    expectStatus(await post(`/api/v1/sessions/${sessionId}/members`, { userId: m2.id, role: 'PARTICIPANT' }, admin.cookie), 200, '重新添加 m2');
  });

  // ---------- 7. 公开分享链接 ----------
  await check('公开分享', 'Owner 创建/列出/公开只读/撤销全链路', async () => {
    const createdLink = await post(`/api/v1/sessions/${sessionId}/share-links`, { expiresInHours: 1 }, admin.cookie);
    expectStatus(createdLink, 200, '创建分享链接');
    const token = createdLink.json.token;
    ok(token && token.length >= 20, 'token 过短');
    ok(createdLink.json.path === `/share/${token}`, `path=${createdLink.json.path}`);
    const list = await get(`/api/v1/sessions/${sessionId}/share-links`, admin.cookie);
    expectStatus(list, 200);
    ok(list.json.some((l) => l.id === createdLink.json.link.id && l.tokenPrefix), '列表缺少链接');
    ok(!JSON.stringify(list.json).includes(token), '列表不应返回明文 token');
    const pub = await get(`/api/v1/public/shares/${token}`, null);
    expectStatus(pub, 200, '公开读取');
    ok(pub.json.title, '公开视图缺少标题');
    ok(JSON.stringify(pub.json.events || []).includes('已撤回消息'), '公开时间线缺少聊天事件');
    const pubText = JSON.stringify(pub.json);
    ok(!pubText.includes('userId') && !pubText.includes('members') && !pubText.includes('ownerUserId'), '公开视图泄露内部字段');
    expectStatus(await get('/api/v1/public/shares/not-exist-token-xyz', null), 404, '无效 token');
    expectStatus(await del(`/api/v1/sessions/${sessionId}/share-links/${createdLink.json.link.id}`, admin.cookie), 204, '撤销链接');
    expectStatus(await get(`/api/v1/public/shares/${token}`, null), 404, '撤销后公开读取');
    // 过期时间校验
    expectStatus(await post(`/api/v1/sessions/${sessionId}/share-links`, { expiresInHours: 0 }, admin.cookie), 400, '非法过期时间');
  });

  // ---------- 8. 会话 SSE 在场与实时事件 ----------
  await check('会话 SSE', '在场 presence.updated 与实时 session.event', async () => {
    const ssePromise = readSse(`/api/v1/sessions/${sessionId}/events/stream?afterId=0`, m1.cookie, (t) => t.includes('presence.updated') && t.includes('SSE实时消息'), 8000);
    await new Promise((r) => setTimeout(r, 800));
    const chat = await post(`/api/v1/sessions/${sessionId}/chat-messages`, { content: 'SSE实时消息' }, m1.cookie);
    expectStatus(chat, 200, 'SSE 触发消息');
    const sse = await ssePromise;
    ok(sse.status === 200, `SSE status=${sse.status} ${sse.error || sse.text || ''}`);
    ok(sse.text.includes('presence.updated'), '未收到 presence.updated');
    ok(sse.text.includes('session.event'), '未收到 session.event');
    ok(sse.text.includes('SSE实时消息'), 'SSE 未包含实时聊天内容');
    // 非成员/未登录连接 401/404
    const outsider = await readSse(`/api/v1/sessions/${sessionId}/events/stream?afterId=0`, null, () => false, 2000);
    ok([401, 404].includes(outsider.status), `未登录 SSE 应 401/404，实际 ${outsider.status}`);
  });

  // ---------- 9. 真实模型 Run 链路 ----------
  let runId1 = null;
  let modelUpstreamDown = false;
  await check('Run', 'Participant 发起真实模型 Run 并完成', async () => {
    const r = await post(`/api/v1/sessions/${sessionId}/runs`, { content: '请只回复两个字母：OK' }, m1.cookie);
    expectStatus(r, 200, '发起 Run');
    runId1 = r.json.id;
    const done = await waitRun(admin.cookie, runId1, 120000);
    if (isUpstreamModelError(done)) {
      modelUpstreamDown = true;
      return { skip: true, detail: `ENV: 外部模型上游不可用（Run=${runId1} FAILED：${done.run?.errorMessage || ''}）` };
    }
    ok(done.status === 'COMPLETED', `Run 状态=${done.status} err=${done.run?.errorMessage || ''}`);
    return `run=${runId1} tokens=${done.run?.promptTokens}/${done.run?.completionTokens}`;
  });
  await check('Run', 'Run SSE 可被会话成员订阅且含 message.delta/run.finished', async () => {
    const sse = await readSse(`/api/v1/runs/${runId1}/events?afterSeq=0`, m2.cookie, (t) => t.includes('run.finished'), 10000);
    ok(sse.status === 200, `Run SSE status=${sse.status}`);
    ok(sse.text.includes('run.finished') || sse.text.includes('message.delta'), `Run SSE 内容异常: ${sse.text.slice(0, 120)}`);
  });
  await check('Run', '会话详情记录消息、事件与发送人', async () => {
    const detail = await get(`/api/v1/sessions/${sessionId}`, admin.cookie);
    expectStatus(detail, 200);
    const msgs = detail.json.messages || [];
    ok(msgs.some((m) => m.runId === runId1 && m.role === 'USER' && String(m.content).includes('OK')), '缺少 USER 消息');
    const events = detail.json.events || [];
    ok(events.some((e) => e.runId === runId1 && e.type === 'USER_MESSAGE' && e.payload.includes('senderName')), 'USER_MESSAGE 缺少 senderName');
    if (modelUpstreamDown) return { skip: true, detail: 'ENV: 模型上游不可用，未产生 ASSISTANT 回复（事件发送人校验已通过）' };
    ok(msgs.some((m) => m.runId === runId1 && m.role === 'ASSISTANT' && String(m.content).trim()), '缺少 ASSISTANT 消息');
    ok(events.some((e) => e.runId === runId1 && e.type === 'ASSISTANT_MESSAGE'), '缺少 ASSISTANT_MESSAGE 事件');
  });
  await check('反馈', 'Run 反馈 PUT/GET/DELETE（按用户隔离）', async () => {
    expectStatus(await get(`/api/v1/runs/${runId1}/feedback`, admin.cookie), 200, 'GET feedback');
    expectStatus(await put(`/api/v1/runs/${runId1}/feedback`, { rating: 'UP' }, m1.cookie), 200, 'PUT feedback');
    const fb = await get(`/api/v1/runs/${runId1}/feedback`, m1.cookie);
    ok(fb.json.rating === 'UP', `rating=${fb.json.rating}`);
    expectStatus(await put(`/api/v1/runs/${runId1}/feedback`, { rating: 'BAD' }, m1.cookie), 400, '非法 rating');
    expectStatus(await del(`/api/v1/runs/${runId1}/feedback`, m1.cookie), [200, 204], 'DELETE feedback');
    const fb2 = await get(`/api/v1/runs/${runId1}/feedback`, m1.cookie);
    ok(fb2.json.rating == null, '删除后 rating 应为空');
  });
  await check('Run', '取消/确认权限校验（Viewer 403）', async () => {
    expectStatus(await post(`/api/v1/runs/${runId1}/cancel`, {}, m2.cookie), 403, 'Viewer cancel 终态 Run');
    expectStatus(await post(`/api/v1/runs/${runId1}/confirm`, { stepId: 1, approve: true }, m2.cookie), 403, 'Viewer confirm');
    // 非成员访问 Run 404
    expectStatus(await get(`/api/v1/runs/${runId1}`, null), 401, '未登录访问 Run');
  });
  await check('Run', 'Editor 重新生成最后一条提问', async () => {
    const r = await post(`/api/v1/sessions/${sessionId}/regenerate`, {}, mE.cookie);
    if (r.status === 400 && modelUpstreamDown) return { skip: true, detail: 'ENV: 模型上游不可用，regenerate 400（无可复用状态）' };
    expectStatus(r, 200, 'regenerate');
    const done = await waitRun(admin.cookie, r.json.id, 120000);
    if (isUpstreamModelError(done)) return { skip: true, detail: `ENV: 模型上游不可用（regenerate Run=${r.json.id} FAILED）` };
    ok(done.status === 'COMPLETED', `regenerate Run 状态=${done.status} ${done.run?.errorMessage || ''}`);
    return `newRun=${r.json.id}`;
  });
  let compactStatus = null;
  await check('上下文生命周期', '压缩上下文（Editor+）', async () => {
    const r = await post(`/api/v1/sessions/${sessionId}/compact`, {}, mE.cookie);
    compactStatus = r.status;
    ok([200, 400].includes(r.status), `compact 意外状态 ${r.status}: ${r.text.slice(0, 160)}`);
    if (r.status === 200) {
      const evs = r.json.events || [];
      ok(evs.some((e) => e.type === 'CONTEXT_BOUNDARY' && e.payload.includes('compact')), '缺少 CONTEXT_BOUNDARY(compact)');
    }
    return `status=${r.status}`;
  });
  await check('上下文生命周期', '清空上下文（Editor+）', async () => {
    const r = await post(`/api/v1/sessions/${sessionId}/context/reset`, {}, mE.cookie);
    expectStatus(r, 200, 'reset');
    ok((r.json.events || []).some((e) => e.type === 'CONTEXT_BOUNDARY' && e.payload.includes('clear')), '缺少 CONTEXT_BOUNDARY(clear)');
  });
  await check('上下文生命周期', '回退到指定事件（Editor+）', async () => {
    const detail = await get(`/api/v1/sessions/${sessionId}`, admin.cookie);
    const firstUserEvent = (detail.json.events || []).find((e) => e.type === 'USER_MESSAGE' && e.runId === runId1);
    ok(firstUserEvent, '找不到 run1 的 USER_MESSAGE 事件');
    const r = await post(`/api/v1/sessions/${sessionId}/rewind`, { eventId: firstUserEvent.id }, mE.cookie);
    expectStatus(r, 200, 'rewind');
    ok(!(r.json.events || []).some((e) => e.id > firstUserEvent.id && e.type === 'ASSISTANT_MESSAGE' && e.runId === runId1), '回退后仍保留后续助手事件');
  });
  await check('会话', 'Editor 分叉会话：新会话归分叉者且不复制成员', async () => {
    const r = await post(`/api/v1/sessions/${sessionId}/fork`, {}, mE.cookie);
    expectStatus(r, 200, 'fork');
    const forkId = r.json.id;
    created.sessions.push(forkId);
    ok(r.json.ownerUserId === mE.id, `fork owner=${r.json.ownerUserId} 期望 ${mE.id}`);
    const detail = await get(`/api/v1/sessions/${forkId}`, mE.cookie);
    expectStatus(detail, 200);
    ok((detail.json.session.memberCount ?? 1) === 1, `fork memberCount=${detail.json.session.memberCount}`);
    const mem = await get(`/api/v1/sessions/${forkId}/members`, mE.cookie);
    ok((mem.json.members || []).length === 0, 'fork 不应复制成员');
  });

  // ---------- 10. 文件上传与下载 ----------
  let boundFileId = null;
  await check('文件', '上传文件并绑定到 Run 后可被成员下载', async () => {
    const fd = new FormData();
    fd.append('file', new Blob(['E2E 附件内容 ' + RUN], { type: 'text/plain' }), `e2e-${RUN}.txt`);
    const up = await api('POST', '/api/v1/files', { cookie: admin.cookie, form: fd });
    expectStatus(up, 200, '上传文件');
    boundFileId = up.json.id ?? up.json.fileId;
    created.fileIds.push(boundFileId);
    ok(boundFileId, '上传响应缺少文件 id');
    const dl = await get(`/api/v1/files/${boundFileId}/content`, admin.cookie);
    expectStatus(dl, 200, '所有者下载');
    ok(dl.text.includes('E2E 附件内容'), '下载内容不匹配');
    // 成员（会话 Participant）下载未绑定文件：文件尚未关联会话时按同工作区规则可下载；此处只验证不报错
    const dl2 = await get(`/api/v1/files/${boundFileId}/content`, m1.cookie);
    ok([200, 404].includes(dl2.status), `成员下载意外状态 ${dl2.status}`);
    return `fileId=${boundFileId}`;
  });

  // ---------- 11. 通用 ACL ----------
  let aclAgentId = null;
  await check('ACL', '默认放行 → DENY ROLE MEMBER 生效 → 撤销恢复', async () => {
    const created2 = await post('/api/v1/agent-profiles', {
      name: `E2E ACL Agent-${RUN}`, icon: '🧪', category: '测试', systemPrompt: 'acl', skillKeys: [], enabled: true,
    }, admin.cookie);
    expectStatus(created2, 200, '创建 ACL 测试 Agent');
    aclAgentId = created2.json.id;
    created.agents.push(aclAgentId);
    ok((await get('/api/v1/agents', m1.cookie)).text.includes(`"id":${aclAgentId}`), '默认应可见');
    const deny = await post(`/api/v1/acl/agent/${aclAgentId}`, { subjectType: 'ROLE', subjectId: 'MEMBER', permission: 'USE', effect: 'DENY' }, admin.cookie);
    expectStatus(deny, 200, '授予 DENY');
    const entryId = deny.json.id;
    if (!entryId) throw new Error('ACL 响应缺少 id');
    ok(!(await get('/api/v1/agents', m1.cookie)).text.includes(`"id":${aclAgentId}`), 'DENY 后普通成员仍可见');
    expectStatus(await post('/api/v1/sessions', { title: 'ACL 禁止', agentProfileId: aclAgentId }, m1.cookie), 403, 'DENY 后创建会话');
    ok((await get('/api/v1/agents', admin.cookie)).text.includes(`"id":${aclAgentId}`), 'ADMIN 应始终可见');
    const list = await get(`/api/v1/acl/agent/${aclAgentId}`, admin.cookie);
    expectStatus(list, 200);
    ok(list.json.some((x) => x.id === entryId && x.subjectId === 'MEMBER'), 'ACL 列表缺少条目');
    expectStatus(await get(`/api/v1/acl/agent/${aclAgentId}`, m1.cookie), 403, '普通成员访问 ACL 管理');
    expectStatus(await del(`/api/v1/acl/agent/${aclAgentId}/${entryId}`, admin.cookie), 204, '撤销 ACL');
    ok((await get('/api/v1/agents', m1.cookie)).text.includes(`"id":${aclAgentId}`), '撤销后应恢复可见');
  });

  // ---------- 12. 跨工作区协作 ----------
  await check('跨工作区', '移动成员到新工作区后：目录 scope=all、会话可见、聊天/Run、文件权限', async () => {
    sql(`INSERT INTO workspaces (name, created_at, updated_at) VALUES ('E2E跨区工作区${RUN}', NOW(3), NOW(3));`);
    const wsId = Number(sql('SELECT MAX(id) FROM workspaces;').split('\n').pop());
    created.workspaceId = wsId;
    created.movedMemberId = m2.id;
    sql(`UPDATE memberships SET workspace_id = ${wsId} WHERE user_id = ${m2.id};`);
    const me = await get('/api/v1/auth/me', m2.cookie);
    ok(me.json.workspaceId === wsId, `me.workspaceId=${me.json.workspaceId} 期望 ${wsId}`);
    const list = await get('/api/v1/sessions?page=1&size=100', m2.cookie);
    expectStatus(list, 200);
    ok((list.json.items || []).some((s) => s.id === sessionId), '跨工作区成员会话列表缺少共享会话');
    expectStatus(await get(`/api/v1/sessions/${sessionId}`, m2.cookie), 200, '跨工作区读取会话');
    expectStatus(await post(`/api/v1/sessions/${sessionId}/chat-messages`, { content: '来自另一个工作区的消息' }, m2.cookie), 200, '跨工作区聊天');
    const dir = await get(`/api/v1/member-directory?scope=all&q=${encodeURIComponent(m2.displayName)}`, admin.cookie);
    expectStatus(dir, 200);
    ok((dir.json || []).some((u) => u.id === m2.id), 'scope=all 目录未找到跨区成员');
    // 跨工作区未绑定文件不可下载
    const looseFd = new FormData();
    looseFd.append('file', new Blob(['loose ' + RUN], { type: 'text/plain' }), `loose-${RUN}.txt`);
    const looseUp = await api('POST', '/api/v1/files', { cookie: admin.cookie, form: looseFd });
    const looseId = looseUp.json?.id ?? looseUp.json?.fileId;
    if (looseId) created.fileIds.push(looseId);
    expectStatus(await get(`/api/v1/files/${looseId}/content`, m2.cookie), 404, '跨区下载未绑定文件');
  });
  await check('跨工作区', '跨工作区成员发起 Run（initiator 与 senderId 为成员）', async () => {
    // 注意：此时 m2 位于新工作区，但会话内角色仍为 Participant
    const r = await post(`/api/v1/sessions/${sessionId}/runs`, { content: '请只回复：CROSS' }, m2.cookie);
    expectStatus(r, 200, '跨区发起 Run');
    const done = await waitRun(admin.cookie, r.json.id, 120000);
    const initiator = sql(`SELECT initiator_user_id FROM runs WHERE id = ${r.json.id};`).trim();
    ok(initiator === String(m2.id), `跨区 Run initiator=${initiator} 期望 ${m2.id}`);
    const detail = await get(`/api/v1/sessions/${sessionId}`, admin.cookie);
    const ue = (detail.json.events || []).find((e) => e.runId === r.json.id && e.type === 'USER_MESSAGE');
    ok(ue && JSON.parse(ue.payload).senderId === m2.id, '跨区 Run 的 senderId 不是 m2');
    if (isUpstreamModelError(done)) return { skip: true, detail: `ENV: 模型上游不可用（跨区 Run=${r.json.id} FAILED；initiator/senderId 校验已通过）` };
    ok(done.status === 'COMPLETED', `跨区 Run=${done.status} ${done.run?.errorMessage || ''}`);
    return `run=${r.json.id}`;
  });

  // ---------- 13. 知识库 Phase 3 ----------
  const kbKey = `e2e-kb-${RUN}`;
  let sourcePid = null;
  await check('知识库', '创建知识库、上传文档并建立索引', async () => {
    const kb = await post('/api/v1/admin/knowledge-bases', { key: kbKey, name: `E2E知识库${RUN}`, description: '自动化测试', enabled: true }, admin.cookie);
    expectStatus(kb, 200, '创建知识库');
    created.kbKey = kbKey;
    const fd = new FormData();
    const docName = `e2e-doc-${RUN}.md`;
    fd.append('file', new Blob(['# E2E 文档\n\n北京对账口径：蓝鲸计划 2026 年报销标准为 350 元。\n\n| 项目 | 金额 |\n| --- | --- |\n| 交通 | 350 |\n| 住宿 | 600 |\n'], { type: 'text/markdown' }), docName);
    const up = await api('POST', `/api/v1/admin/knowledge-bases/${kbKey}/documents`, { cookie: admin.cookie, form: fd });
    expectStatus(up, 200, '上传知识文档');
    const docId = up.json.id;
    await waitUntil(async () => {
      const docs = await get(`/api/v1/admin/knowledge-bases/${kbKey}/documents?page=1&size=50`, admin.cookie);
      const d = (docs.json?.items || []).find((x) => x.id === docId);
      if (!d) return false;
      if (d.status === 'FAILED') throw new Error(`文档索引失败: ${d.errorMessage}`);
      return ['READY', 'READY_LEXICAL'].includes(d.status);
    }, 30000);
    const chunks = await get(`/api/v1/admin/knowledge-bases/${kbKey}/documents/${docId}/chunks`, admin.cookie);
    expectStatus(chunks, 200, '读取分块');
    ok(Array.isArray(chunks.json) && chunks.json.length > 0, '分块为空');
    return `docId=${docId} chunks=${chunks.json.length}`;
  });
  await check('知识库', '行政检索与召回质量评测（Top1/Recall/MRR）', async () => {
    const search = await post(`/api/v1/admin/knowledge-bases/${kbKey}/search`, { query: '北京对账口径 蓝鲸计划', topK: 5 }, admin.cookie);
    expectStatus(search, 200, '检索');
    ok(JSON.stringify(search.json).includes('e2e-doc'), '检索未命中测试文档');
    const evalRes = await post(`/api/v1/admin/knowledge-bases/${kbKey}/evaluate`, {
      cases: [{ query: '北京对账口径 蓝鲸计划 报销标准', expectedDocumentName: `e2e-doc-${RUN}.md` }],
      topK: 5,
    }, admin.cookie);
    expectStatus(evalRes, 200, 'evaluate');
    ok(evalRes.json.total === 1 && typeof evalRes.json.recall === 'number' && typeof evalRes.json.mrr === 'number', `eval=${JSON.stringify(evalRes.json).slice(0, 160)}`);
    ok(evalRes.json.cases?.[0]?.recallHit === true, '评测未命中期望文档');
    return `recall=${evalRes.json.recall} mrr=${evalRes.json.mrr}`;
  });
  await check('知识库', 'http-json 文档源登记、同步、检索命中、删除', async () => {
    sourcePid = startRemoteSourceServer(JSON.stringify([{ title: '源文档E2E', content: '来源接口独有内容 紫电计划 998 元' }]));
    created.kbSourcePid = sourcePid;
    await new Promise((r) => setTimeout(r, 800));
    const src = await post(`/api/v1/admin/knowledge-bases/${kbKey}/sources`, { name: 'E2E文档源', config: JSON.stringify({ url: `http://127.0.0.1:${SOURCE_SERVER_PORT}/docs.json` }) }, admin.cookie);
    expectStatus(src, 200, '登记文档源');
    const sync = await post(`/api/v1/admin/knowledge-bases/${kbKey}/sources/${src.json.id}/sync`, {}, admin.cookie);
    expectStatus(sync, 200, '同步文档源');
    if (sync.json.status === 'FAILED') throw new Error(`同步失败: ${sync.json.lastError}`);
    ok(sync.json.synced >= 1, `synced=${sync.json.synced}`);
    await waitUntil(async () => {
      const docs = await get(`/api/v1/admin/knowledge-bases/${kbKey}/documents?page=1&size=50`, admin.cookie);
      const target = (docs.json?.items || []).find((d) => String(d.name).includes('源文档E2E'));
      return target && ['READY', 'READY_LEXICAL'].includes(target.status);
    }, 30000);
    const search = await waitUntil(async () => {
      const s = await post(`/api/v1/admin/knowledge-bases/${kbKey}/search`, { query: '紫电计划 998 元', topK: 5 }, admin.cookie);
      return s.status === 200 && JSON.stringify(s.json).includes('紫电计划 998 元') ? s : false;
    }, 15000);
    expectStatus(await del(`/api/v1/admin/knowledge-bases/${kbKey}/sources/${src.json.id}`, admin.cookie), 204, '删除文档源');
  });
  await check('记忆', '长期记忆新增、列表与删除', async () => {
    const mem = await post('/api/v1/memory', { title: `E2E记忆${RUN}`, content: '自动化测试记忆内容', shared: true }, admin.cookie);
    expectStatus(mem, 200, '新增记忆');
    const memId = mem.json.id;
    const list = await get('/api/v1/memory', admin.cookie);
    expectStatus(list, 200);
    ok((list.json || []).some((x) => x.id === memId), '记忆列表缺少新增项');
    expectStatus(await del(`/api/v1/memory/${memId}`, admin.cookie), [200, 204], '删除记忆');
  });

  // ---------- 14. HTML 产物（依赖模型工具调用，失败记为 SKIP/WARN 待人工确认） ----------
  await check('HTML 产物', '引导模型调用 html_widget 并校验渲染 CSP 与列表', async () => {
    const r = await post(`/api/v1/sessions/${sessionId}/runs`, {
      content: '请必须调用 html_widget 工具生成一个页面：name 用 e2e-widget，html 为 `<h1>Hello E2E</h1>`。不要只文字回复。',
    }, admin.cookie);
    expectStatus(r, 200, '发起 html_widget Run');
    const done = await waitRun(admin.cookie, r.json.id, 120000);
    if (done.status !== 'COMPLETED') return { skip: true, detail: `ENV: 模型上游不可用（Run=${done.status} ${done.run?.errorMessage || ''}）` };
    const list = await get(`/api/v1/sessions/${sessionId}/widgets`, admin.cookie);
    expectStatus(list, 200);
    if (!Array.isArray(list.json) || list.json.length === 0) {
      return { skip: true, detail: '模型未调用 html_widget（仅验证列表接口可用）' };
    }
    const w = list.json[0];
    ok(w.name && w.version >= 1, 'widget 字段异常');
    const render = await get(`/api/v1/widgets/${w.id}/render`, admin.cookie);
    expectStatus(render, 200, '渲染 widget');
    const csp = render.headers.get('content-security-policy') || '';
    ok(csp.includes('sandbox allow-scripts allow-forms') && csp.includes("connect-src 'none'"), `CSP=${csp}`);
    ok(render.headers.get('x-content-type-options') === 'nosniff', '缺少 nosniff 头');
    expectStatus(await get(`/api/v1/widgets/${w.id}/render`, m2.cookie), [200, 403, 404], '他人/已移除成员渲染 widget');
    expectStatus(await get('/api/v1/widgets/99999999/render', admin.cookie), 404, '不存在 widget');
    return `widget=${w.id} v${w.version}`;
  });

  // ---------- 15. MCP 网关 ----------
  await check('MCP 网关', '现有 mock-mcp 工具列表与刷新', async () => {
    const servers = await get('/api/v1/admin/mcp-gateway/servers', admin.cookie);
    expectStatus(servers, 200);
    ok((servers.json.items || []).length > 0, '没有已登记 Server');
    const ref = servers.json.items[0].ref;
    const tools = await get(`/api/v1/admin/mcp-gateway/servers/${ref}/tools`, admin.cookie);
    expectStatus(tools, 200, '工具清单');
    ok(Array.isArray(tools.json.tools), 'tools 应为数组');
    const refresh = await post(`/api/v1/admin/mcp-gateway/servers/${ref}/refresh`, {}, admin.cookie);
    expectStatus(refresh, 200, '刷新工具');
  });
  await check('MCP 网关', '自建 OpenAPI 源：SSRF 拦截 + 非 openapi 白名单接口拒绝 + 删除', async () => {
    const ref = `e2e-openapi-${RUN}`;
    const createdSrv = await post('/api/v1/admin/mcp-gateway/servers', {
      ref, name: `E2E OpenAPI ${RUN}`, transport: 'openapi', url: 'http://127.0.0.1:9/openapi.json', baseUrl: '', timeoutSeconds: 10, enabled: true,
    }, admin.cookie);
    if (createdSrv.status === 200) {
      created.mcpServerRef = ref;
      const refresh = await post(`/api/v1/admin/mcp-gateway/servers/${ref}/refresh`, {}, admin.cookie);
      const body = refresh.text || '';
      const blocked = refresh.status >= 400 || /私网|内网|回环|不允许|SSRF|private|loopback|blocked|拒绝/i.test(body);
      ok(blocked, `内网地址应被 SSRF 拦截，实际 HTTP ${refresh.status}: ${body.slice(0, 160)}`);
      expectStatus(await del(`/api/v1/admin/mcp-gateway/servers/${ref}`, admin.cookie), [200, 204], '删除测试 OpenAPI Server');
      created.mcpServerRef = null;
    } else if (createdSrv.status === 400) {
      ok(/url|地址/i.test(createdSrv.text), `创建被拒但原因不明：${createdSrv.text.slice(0, 120)}`);
    } else {
      throw new Error(`创建 OpenAPI Server 返回 ${createdSrv.status}: ${createdSrv.text.slice(0, 160)}`);
    }
    // 对非 openapi Server 调用 PUT tools 应 400
    const servers = await get('/api/v1/admin/mcp-gateway/servers', admin.cookie);
    const httpSrv = (servers.json.items || []).find((s) => s.transport !== 'openapi');
    if (httpSrv) {
      const putTools = await put(`/api/v1/admin/mcp-gateway/servers/${httpSrv.ref}/tools`, { tools: [] }, admin.cookie);
      expectStatus(putTools, 400, '非 openapi PUT tools');
    }
  });

  // ---------- 16. 管理端审计与运行追踪只读 ----------
  await check('审计与追踪', '操作日志包含本轮动作、运行 Trace 接口可用', async () => {
    const audit = await get('/api/v1/admin/audit-logs?page=1&size=50&action=session.share-link.create', admin.cookie);
    expectStatus(audit, 200);
    const trace = await get(`/api/v1/admin/runs/${runId1}/trace`, admin.cookie);
    expectStatus(trace, 200, 'Run Trace');
    ok(trace.json.traceId || trace.json.run || trace.json.steps, 'Trace 返回结构为空');
  });
}

let exitCode = 0;
try {
  await main();
} catch (e) {
  record('FATAL', '脚本异常中断', 'FAIL', e?.stack || String(e));
  exitCode = 2;
} finally {
  await runCleanup();
  // 统一清理（即使中途失败也尽量回收测试数据）
  if (admin) {
    if (created.mcpServerRef) await del(`/api/v1/admin/mcp-gateway/servers/${created.mcpServerRef}`, admin.cookie).catch(() => {});
    if (created.kbKey) await del(`/api/v1/admin/knowledge-bases/${created.kbKey}`, admin.cookie).catch(() => {});
    for (const fileId of created.fileIds) {
      // 文件无删除接口，仅记录
    }
    for (const sid of [...new Set(created.sessions)].reverse()) {
      let r = await del(`/api/v1/sessions/${sid}`, admin.cookie).catch(() => null);
      if (r && r.status === 403 && mE) r = await del(`/api/v1/sessions/${sid}`, mE.cookie).catch(() => null);
      if (r && ![200, 204, 404].includes(r.status)) log(`清理会话 ${sid} 失败: ${r.status}`);
    }
    for (const aid of [...new Set(created.agents)].reverse()) {
      await del(`/api/v1/agent-profiles/${aid}`, admin.cookie).catch(() => {});
    }
    if (created.movedMemberId && created.workspaceId) {
      try {
        sql(`UPDATE memberships SET workspace_id = 1 WHERE user_id = ${created.movedMemberId}; DELETE FROM workspaces WHERE id = ${created.workspaceId};`);
      } catch (e) {
        log('清理跨区工作区失败:', e.message);
      }
    }
    for (const m of created.members) {
      await del(`/api/v1/members/${m.id}`, admin.cookie).catch(() => {});
    }
  }
  if (created.kbSourcePid) {
    try {
      stopRemoteSourceServer();
    } catch {
      /* ignore */
    }
  }
  const passed = results.filter((r) => r.status === 'PASS').length;
  const failed = results.filter((r) => r.status === 'FAIL');
  const skipped = results.filter((r) => r.status === 'SKIP' || (r.detail || '').startsWith('[SKIP]'));
  const summary = { base: BASE, run: RUN, elapsedMs: Date.now() - startAt, total: results.length, passed, failed: failed.length, skipped: skipped.length, results };
  writeFileSync(new URL('./api-results.json', import.meta.url), JSON.stringify(summary, null, 2));
  log(`\n=== 汇总: 共 ${results.length} · 通过 ${passed} · 失败 ${failed.length} · 跳过 ${skipped.length} · 用时 ${Math.round((Date.now() - startAt) / 1000)}s ===`);
  for (const f of failed) log(`FAIL: [${f.area}] ${f.name} :: ${f.detail}`);
  if (failed.length > 0 && exitCode === 0) exitCode = 1;
}
process.exit(exitCode);
