// 自检：node --test docker/agent-runtime/plugento-acp-ws-bridge.test.mjs
import test from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));

test('ACP WebSocket 桥：转发 stdout/stderr，并将文本帧写入子进程 stdin', async () => {
  const port = 20000 + Math.floor(Math.random() * 20000);
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'plugento-bridge-'));
  const config = path.join(tmp, 'config.json');
  fs.writeFileSync(
    config,
    JSON.stringify({
      cwd: tmp,
      command: [
        process.execPath,
        '-e',
        `console.log('hello ' + (process.env.TEST_FLAG || ''));
         console.error('err-line');
         process.stdin.setEncoding('utf8');
         process.stdin.on('data', (chunk) => {
           for (const line of chunk.split('\\n')) {
             if (line.trim()) console.log('echo:' + line.trim());
           }
         });`,
      ],
      env: { TEST_FLAG: 'world' },
    }),
  );
  const proc = spawn(
    process.execPath,
    [path.join(here, 'plugento-acp-ws-bridge.mjs'), '--port', String(port), '--config', config],
    { stdio: ['ignore', 'pipe', 'pipe'] },
  );
  let ws = null;
  try {
    await new Promise((resolve, reject) => {
      const timer = setTimeout(() => reject(new Error('bridge start timeout')), 5000);
      proc.stdout.on('data', (data) => {
        if (String(data).includes('listening')) {
          clearTimeout(timer);
          resolve();
        }
      });
      proc.on('error', reject);
    });
    const messages = [];
    ws = new WebSocket(`ws://127.0.0.1:${port}`);
    ws.addEventListener('message', (event) => messages.push(String(event.data)));
    await new Promise((resolve, reject) => {
      ws.addEventListener('open', resolve);
      ws.addEventListener('error', reject);
    });
    ws.send(JSON.stringify({ jsonrpc: '2.0', id: 1, method: 'ping' }));
    const deadline = Date.now() + 5000;
    while (
      Date.now() < deadline &&
      !(
        messages.includes('hello world') &&
        messages.includes('\u0001err-line') &&
        messages.some((msg) => msg.startsWith('echo:'))
      )
    ) {
      await new Promise((resolve) => setTimeout(resolve, 50));
    }
    assert.ok(messages.includes('hello world'), JSON.stringify(messages));
    assert.ok(messages.includes('\u0001err-line'), JSON.stringify(messages));
    assert.ok(
      messages.some((msg) => msg.startsWith('echo:') && msg.includes('"method":"ping"')),
      JSON.stringify(messages),
    );
  } finally {
    if (ws) ws.close();
    await new Promise((resolve) => setTimeout(resolve, 300));
    proc.kill();
    await new Promise((resolve) => {
      const timer = setTimeout(resolve, 2000);
      proc.on('exit', () => {
        clearTimeout(timer);
        resolve();
      });
    });
    fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 5, retryDelay: 100 });
  }
});
