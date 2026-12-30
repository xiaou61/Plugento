#!/usr/bin/env node
// Plugento 开放平台 CLI（零依赖，Node 18+；ADR-0067/0068）：以 PAT Bearer 调用 /api/v1。
// 环境变量：PLUGENTO_URL（默认 http://localhost:8080）、PLUGENTO_TOKEN（pat_... 个人访问令牌）。
import process from 'node:process';

const baseUrl = (process.env.PLUGENTO_URL || 'http://localhost:8080').replace(/\/+$/, '');
const token = process.env.PLUGENTO_TOKEN || '';

const USAGE = `用法：PLUGENTO_URL=<url> PLUGENTO_TOKEN=<pat_...> node scripts/cli/plugento-cli.mjs <命令>

命令：
  agents                                列出可用 Agent
  chat <agentId> <message...>           新建会话并发起 Run，消费 SSE 直到结束（--json 输出事件 JSON）
  run-status <runId>                    查询 Run 状态（--json 输出原始 JSON）
  cancel <runId>                        取消运行中的 Run
  pats list                             列出我的个人访问令牌（需浏览器会话 Cookie，PAT 不行）
  pats create <name> [--scopes read,write] [--days 90]
                                        创建个人访问令牌（明文仅显示一次；需浏览器会话 Cookie）
  pats revoke <id>                      吊销个人访问令牌（需浏览器会话 Cookie）
  --help                                显示本帮助

环境变量：
  PLUGENTO_URL    实例地址（不含 /api/v1 后缀）
  PLUGENTO_TOKEN  个人访问令牌（Authorization: Bearer <?>；pats 管理命令需改用 PLUGENTO_COOKIE）
  PLUGENTO_COOKIE 浏览器会话 Cookie（仅 pats 管理命令可选）`;

class CliExit extends Error {
  constructor(message, code) {
    super(message);
    this.code = code;
  }
}

function fail(message, code = 1) {
  throw new CliExit(message, code);
}

function headers(accept = 'application/json') {
  const out = { Accept: accept };
  if (token) {
    out.Authorization = `Bearer ${token}`;
  }
  if (process.env.PLUGENTO_COOKIE) {
    out.Cookie = process.env.PLUGENTO_COOKIE;
  }
  return out;
}

async function request(path, { method = 'GET', body, accept = 'application/json' } = {}) {
  const init = { method, headers: headers(accept) };
  if (body !== undefined) {
    init.headers['Content-Type'] = 'application/json';
    init.body = JSON.stringify(body);
  }
  let response;
  try {
    response = await fetch(baseUrl + path, init);
  } catch (error) {
    fail(`无法连接 ${baseUrl}：${error.message}`);
  }
  if (!response.ok) {
    let detail = '';
    try {
      detail = await response.text();
    } catch {
      detail = '';
    }
    fail(`HTTP ${response.status} ${detail}`);
  }
  return response;
}

async function json(path, options) {
  const response = await request(path, options);
  if (response.status === 204) {
    return null;
  }
  const text = await response.text();
  return text ? JSON.parse(text) : null;
}

/** 解析 SSE 流：按空行分帧，返回 {event, data} 异步迭代器。 */
async function* readSse(response) {
  const reader = response.body.getReader();
  const decoder = new TextDecoder();
  let buffer = '';
  while (true) {
    const { value, done } = await reader.read();
    if (done) {
      break;
    }
    buffer = (buffer + decoder.decode(value, { stream: true })).replace(/\r/g, '');
    let index;
    while ((index = buffer.indexOf('\n\n')) >= 0) {
      const raw = buffer.slice(0, index);
      buffer = buffer.slice(index + 2);
      if (!raw.trim()) {
        continue;
      }
      let event = 'message';
      const data = [];
      for (const line of raw.split('\n')) {
        if (line.startsWith('event:')) {
          event = line.slice(6).trim();
        } else if (line.startsWith('data:')) {
          data.push(line.slice(5).trim());
        }
      }
      yield { event, data: data.join('\n') };
    }
  }
}

function parseJsonOrNull(text) {
  try {
    return text ? JSON.parse(text) : null;
  } catch {
    return null;
  }
}

async function cmdAgents(args) {
  const agents = await json('/api/v1/agents');
  if (args.includes('--json')) {
    process.stdout.write(`${JSON.stringify(agents, null, 2)}\n`);
    return 0;
  }
  if (!Array.isArray(agents) || agents.length === 0) {
    process.stdout.write('（没有可用的 Agent）\n');
    return 0;
  }
  for (const agent of agents) {
    process.stdout.write(`${agent.id}\t${agent.kind || 'NATIVE'}\t${agent.name}\n`);
  }
  return 0;
}

async function cmdChat(args) {
  const jsonEvents = args.includes('--json');
  const positional = args.filter((arg) => arg !== '--json');
  if (positional.length < 2) {
    fail('用法：chat <agentId> <message...>', 2);
  }
  const agentId = Number(positional[0]);
  if (!Number.isInteger(agentId) || agentId <= 0) {
    fail(`agentId 不合法：${positional[0]}`, 2);
  }
  const message = positional.slice(1).join(' ');
  const title = `CLI · ${message.slice(0, 30)}`;
  const session = await json('/api/v1/sessions', {
    method: 'POST',
    body: { title, agentProfileId: agentId },
  });
  const run = await json(`/api/v1/sessions/${session.id}/runs`, {
    method: 'POST',
    body: { content: message },
  });
  if (jsonEvents) {
    process.stdout.write(`${JSON.stringify({ sessionId: session.id, runId: run.id, status: run.status })}\n`);
  } else {
    process.stderr.write(`会话 ${session.id}，Run ${run.id}（${run.status}）\n`);
  }
  const stream = await request(`/api/v1/runs/${run.id}/events`, { accept: 'text/event-stream' });
  let finalStatus = run.status;
  let printedAny = false;
  for await (const frame of readSse(stream)) {
    const payload = parseJsonOrNull(frame.data) || {};
    if (jsonEvents) {
      process.stdout.write(`${JSON.stringify({ event: frame.event, data: payload })}\n`);
    } else if (frame.event === 'message.delta' && payload.text) {
      process.stdout.write(payload.text);
      printedAny = true;
    } else if (frame.event === 'tool.started' && payload.name) {
      process.stderr.write(`\n[工具调用] ${payload.name}\n`);
    } else if (frame.event === 'notice' && payload.message) {
      process.stderr.write(`\n[提示] ${payload.message}\n`);
    } else if (frame.event === 'error' && payload.message) {
      process.stderr.write(`\n[错误] ${payload.message}\n`);
    } else if (frame.event === 'run.finished') {
      finalStatus = payload.status || finalStatus;
    }
  }
  if (!jsonEvents && printedAny) {
    process.stdout.write('\n');
  }
  return finalStatus === 'COMPLETED' ? 0 : 1;
}

async function cmdRunStatus(args) {
  const runId = Number(args.find((arg) => arg !== '--json'));
  if (!Number.isInteger(runId) || runId <= 0) {
    fail('用法：run-status <runId>', 2);
  }
  const run = await json(`/api/v1/runs/${runId}`);
  if (args.includes('--json')) {
    process.stdout.write(`${JSON.stringify(run, null, 2)}\n`);
  } else {
    process.stdout.write(`${run.status}\n`);
  }
  return 0;
}

async function cmdCancel(args) {
  const runId = Number(args[0]);
  if (!Number.isInteger(runId) || runId <= 0) {
    fail('用法：cancel <runId>', 2);
  }
  const run = await json(`/api/v1/runs/${runId}/cancel`, { method: 'POST', body: {} });
  process.stdout.write(`${run.status}\n`);
  return 0;
}

async function cmdPats(args) {
  const sub = args[0];
  if (sub === 'list') {
    const pats = await json('/api/v1/pats');
    for (const pat of pats) {
      process.stdout.write(`${pat.id}\t${pat.name}\t${pat.tokenPrefix}\t${pat.enabled ? 'enabled' : 'disabled'}\t`
        + `${(pat.scopes || []).join(',')}\t${pat.expiresAt || '-'}\n`);
    }
    return 0;
  }
  if (sub === 'create') {
    const name = args[1];
    if (!name) {
      fail('用法：pats create <name> [--scopes read,write] [--days 90]', 2);
    }
    const scopesArg = valueOf(args, '--scopes');
    const daysArg = valueOf(args, '--days');
    const body = { name };
    if (scopesArg) {
      body.scopes = scopesArg.split(',').map((item) => item.trim()).filter(Boolean);
    }
    if (daysArg) {
      body.expiresInDays = Number(daysArg);
    }
    const created = await json('/api/v1/pats', { method: 'POST', body });
    process.stdout.write(`id=${created.id} prefix=${created.tokenPrefix} scopes=${(created.scopes || []).join(',')}\n`);
    process.stdout.write(`token=${created.token}\n`);
    return 0;
  }
  if (sub === 'revoke') {
    const id = Number(args[1]);
    if (!Number.isInteger(id) || id <= 0) {
      fail('用法：pats revoke <id>', 2);
    }
    await request(`/api/v1/pats/${id}`, { method: 'DELETE' });
    process.stdout.write('已吊销\n');
    return 0;
  }
  fail('用法：pats list | pats create <name> [--scopes read,write] [--days 90] | pats revoke <id>', 2);
}

function valueOf(args, flag) {
  const index = args.indexOf(flag);
  return index >= 0 && index + 1 < args.length ? args[index + 1] : null;
}

async function main(argv) {
  const [command, ...rest] = argv;
  if (!command || command === '--help' || command === '-h' || command === 'help') {
    process.stdout.write(`${USAGE}\n`);
    return command ? 0 : 2;
  }
  switch (command) {
    case 'agents':
      return cmdAgents(rest);
    case 'chat':
      return cmdChat(rest);
    case 'run-status':
      return cmdRunStatus(rest);
    case 'cancel':
      return cmdCancel(rest);
    case 'pats':
      return cmdPats(rest);
    default:
      process.stderr.write(`未知命令：${command}\n\n${USAGE}\n`);
      return 2;
  }
}

main(process.argv.slice(2))
  .then((code) => {
    process.exitCode = code;
  })
  .catch((error) => {
    if (error instanceof CliExit) {
      if (error.message) {
        process.stderr.write(`错误：${error.message}\n`);
      }
      process.exitCode = error.code;
    } else {
      process.stderr.write(`错误：${error && error.message ? error.message : String(error)}\n`);
      process.exitCode = 1;
    }
  });
