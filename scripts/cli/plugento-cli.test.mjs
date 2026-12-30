// CLI 自测：node --test scripts/cli/plugento-cli.test.mjs（零依赖，本地 http mock，不写任何真实地址/凭据）
import { test } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import { spawn } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import path from 'node:path';

const cliPath = path.join(path.dirname(fileURLToPath(import.meta.url)), 'plugento-cli.mjs');

function startMock(handler) {
  return new Promise((resolve) => {
    const server = http.createServer(handler);
    server.listen(0, '127.0.0.1', () => resolve({ server, port: server.address().port }));
  });
}

function runCli(args, env) {
  return new Promise((resolve) => {
    const child = spawn(process.execPath, [cliPath, ...args], {
      env: { ...process.env, ...env },
      stdio: ['ignore', 'pipe', 'pipe'],
    });
    let stdout = '';
    let stderr = '';
    child.stdout.on('data', (chunk) => { stdout += chunk; });
    child.stderr.on('data', (chunk) => { stderr += chunk; });
    child.on('close', (code) => resolve({ code, stdout, stderr }));
  });
}

test('chat：PAT 鉴权 → 建会话 → 发起 Run → 消费 SSE 输出并正常退出', async () => {
  const calls = [];
  const { server, port } = await startMock((req, res) => {
    calls.push({ method: req.method, url: req.url, auth: req.headers.authorization });
    if (req.method === 'POST' && req.url === '/api/v1/sessions') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ id: 7 }));
      return;
    }
    if (req.method === 'POST' && req.url === '/api/v1/sessions/7/runs') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ id: 9, sessionId: 7, status: 'PENDING' }));
      return;
    }
    if (req.method === 'GET' && req.url === '/api/v1/runs/9/events') {
      res.writeHead(200, { 'Content-Type': 'text/event-stream' });
      res.write('event: run.started\ndata: {"runId":9}\n\n');
      res.write('event: message.delta\ndata: {"text":"你好"}\n\n');
      res.write('event: message.delta\ndata: {"text":"，世界"}\n\n');
      res.write('event: run.finished\ndata: {"runId":9,"status":"COMPLETED"}\n\n');
      res.end();
      return;
    }
    res.writeHead(404);
    res.end('{"error":"not found"}');
  });
  try {
    const result = await runCli(['chat', '3', '打个招呼'], {
      PLUGENTO_URL: `http://127.0.0.1:${port}`,
      PLUGENTO_TOKEN: 'pat_test_token',
      PLUGENTO_COOKIE: '',
    });
    assert.equal(result.code, 0, result.stderr);
    assert.equal(result.stdout, '你好，世界\n');
    assert.ok(calls.every((call) => call.auth === 'Bearer pat_test_token'));
    assert.deepEqual(calls.map((call) => `${call.method} ${call.url}`), [
      'POST /api/v1/sessions',
      'POST /api/v1/sessions/7/runs',
      'GET /api/v1/runs/9/events',
    ]);
  } finally {
    server.close();
  }
});

test('chat：Run 失败时退出码非 0；HTTP 错误打印错误信息', async () => {
  const { server, port } = await startMock((req, res) => {
    if (req.url === '/api/v1/sessions') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ id: 1 }));
      return;
    }
    if (req.url === '/api/v1/sessions/1/runs') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ id: 2, sessionId: 1, status: 'RUNNING' }));
      return;
    }
    if (req.url === '/api/v1/runs/2/events') {
      res.writeHead(200, { 'Content-Type': 'text/event-stream' });
      res.write('event: error\ndata: {"message":"模型调用失败"}\n\n');
      res.write('event: run.finished\ndata: {"runId":2,"status":"FAILED"}\n\n');
      res.end();
      return;
    }
    res.writeHead(401, { 'Content-Type': 'application/json' });
    res.end('{"error":"未登录"}');
  });
  try {
    const failed = await runCli(['chat', '3', '失败场景'], {
      PLUGENTO_URL: `http://127.0.0.1:${port}`,
      PLUGENTO_TOKEN: 'pat_x',
      PLUGENTO_COOKIE: '',
    });
    assert.equal(failed.code, 1);
    assert.match(failed.stderr, /模型调用失败/);

    const unauthorized = await runCli(['agents'], {
      PLUGENTO_URL: `http://127.0.0.1:${port}`,
      PLUGENTO_TOKEN: '',
      PLUGENTO_COOKIE: '',
    });
    assert.equal(unauthorized.code, 1);
    assert.match(unauthorized.stderr, /HTTP 401/);
  } finally {
    server.close();
  }
});

test('--help 输出用法，未知命令返回 2', async () => {
  const help = await runCli(['--help'], {});
  assert.equal(help.code, 0);
  assert.match(help.stdout, /chat <agentId> <message\.\.\.>/);
  const unknown = await runCli(['no-such-command'], {});
  assert.equal(unknown.code, 2);
});
