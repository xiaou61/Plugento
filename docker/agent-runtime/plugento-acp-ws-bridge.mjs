#!/usr/bin/env node
// Plugento OpenSandbox ACP WebSocket 桥（仅依赖 Node 内置模块）：
// 每条 WS 连接读取 --config（默认 /workspace/.plugento-acp.json，由应用经 execd 文件 API 写入），
// 以其中的 command/env/cwd 启动一个 ACP 底座进程；
// 上行文本帧 = 一行 ACP JSON-RPC（写入底座 stdin）；下行普通文本帧 = 底座 stdout 行，
// \u0001 前缀文本帧 = 底座 stderr 行。连接关闭或底座退出时回收进程。
import http from 'node:http';
import crypto from 'node:crypto';
import fs from 'node:fs';
import { spawn } from 'node:child_process';
import readline from 'node:readline';

const args = process.argv.slice(2);
function option(name, fallback) {
  const index = args.indexOf(name);
  return index >= 0 && args[index + 1] ? args[index + 1] : fallback;
}
const port = Number(option('--port', '18765'));
const host = option('--host', '127.0.0.1');
const configPath = option('--config', '/workspace/.plugento-acp.json');
const WS_GUID = '258EAFA5-E914-47DA-95CA-C5AB0DC85B11';
const STDERR_PREFIX = '\u0001';

function encodeTextFrame(text) {
  const payload = Buffer.from(text, 'utf8');
  let header;
  if (payload.length < 126) {
    header = Buffer.from([0x81, payload.length]);
  } else if (payload.length < 65536) {
    header = Buffer.alloc(4);
    header[0] = 0x81;
    header[1] = 126;
    header.writeUInt16BE(payload.length, 2);
  } else {
    header = Buffer.alloc(10);
    header[0] = 0x81;
    header[1] = 127;
    header.writeBigUInt64BE(BigInt(payload.length), 2);
  }
  return Buffer.concat([header, payload]);
}

function encodePong(payload) {
  let header;
  if (payload.length < 126) {
    header = Buffer.from([0x8a, payload.length]);
  } else if (payload.length < 65536) {
    header = Buffer.alloc(4);
    header[0] = 0x8a;
    header[1] = 126;
    header.writeUInt16BE(payload.length, 2);
  } else {
    header = Buffer.alloc(10);
    header[0] = 0x8a;
    header[1] = 127;
    header.writeBigUInt64BE(BigInt(payload.length), 2);
  }
  return Buffer.concat([header, payload]);
}

function encodeClose(code) {
  const body = Buffer.alloc(4);
  body[0] = 0x88;
  body[1] = 0x02;
  body.writeUInt16BE(code, 2);
  return body;
}

const server = http.createServer((req, res) => {
  if (req.url === '/health' || req.url === '/') {
    res.writeHead(200, { 'Content-Type': 'text/plain' });
    res.end('ok');
    return;
  }
  res.writeHead(404);
  res.end();
});

server.on('upgrade', (req, socket) => {
  const key = req.headers['sec-websocket-key'];
  if (!key) {
    socket.destroy();
    return;
  }
  const accept = crypto.createHash('sha1').update(key + WS_GUID).digest('base64');
  socket.write(
    'HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: ' +
      accept +
      '\r\n\r\n',
  );

  let closed = false;
  let child = null;
  let outLines = null;
  let errLines = null;

  function send(text) {
    if (!closed && !socket.destroyed) {
      socket.write(encodeTextFrame(text));
    }
  }
  function shutdownChild() {
    if (child && child.exitCode === null) {
      try {
        child.kill('SIGTERM');
      } catch {
        // 已退出
      }
      setTimeout(() => {
        try {
          child.kill('SIGKILL');
        } catch {
          // 已退出
        }
      }, 2000).unref();
    }
  }
  function finish(code) {
    if (closed) return;
    closed = true;
    if (outLines) outLines.close();
    if (errLines) errLines.close();
    try {
      socket.write(encodeClose(code));
    } catch {
      // 忽略
    }
    socket.end();
    shutdownChild();
  }

  let config = null;
  try {
    config = JSON.parse(fs.readFileSync(configPath, 'utf8'));
  } catch {
    config = null;
  }
  const command = config && Array.isArray(config.command)
    ? config.command.filter((part) => typeof part === 'string' && part.length > 0)
    : [];
  if (command.length === 0) {
    send(`${STDERR_PREFIX}bridge: 无法读取 ${configPath} 或 command 为空`);
    finish(1011);
    return;
  }
  const env = { ...process.env, ...(config.env && typeof config.env === 'object' ? config.env : {}) };
  try {
    child = spawn(command[0], command.slice(1), {
      cwd: config.cwd || '/workspace',
      env,
      stdio: ['pipe', 'pipe', 'pipe'],
    });
  } catch (error) {
    send(`${STDERR_PREFIX}bridge: 启动进程失败：${error.message}`);
    finish(1011);
    return;
  }
  child.on('error', (error) => {
    send(`${STDERR_PREFIX}bridge: 子进程错误：${error.message}`);
    finish(1011);
  });
  // 用 close 而不是 exit：close 在 stdio 流排空后触发，避免丢掉底座最后几行输出。
  child.on('close', () => finish(1000));
  child.stdin.on('error', () => {});
  outLines = readline.createInterface({ input: child.stdout, crlfDelay: Infinity });
  outLines.on('line', (line) => send(line));
  errLines = readline.createInterface({ input: child.stderr, crlfDelay: Infinity });
  errLines.on('line', (line) => send(`${STDERR_PREFIX}${line}`));

  let buffer = Buffer.alloc(0);
  let fragments = [];
  socket.on('data', (chunk) => {
    buffer = Buffer.concat([buffer, chunk]);
    for (;;) {
      if (buffer.length < 2) return;
      const b0 = buffer[0];
      const b1 = buffer[1];
      const fin = (b0 & 0x80) !== 0;
      const opcode = b0 & 0x0f;
      const masked = (b1 & 0x80) !== 0;
      let length = b1 & 0x7f;
      let offset = 2;
      if (length === 126) {
        if (buffer.length < offset + 2) return;
        length = buffer.readUInt16BE(offset);
        offset += 2;
      } else if (length === 127) {
        if (buffer.length < offset + 8) return;
        length = Number(buffer.readBigUInt64BE(offset));
        offset += 8;
      }
      const maskLength = masked ? 4 : 0;
      if (buffer.length < offset + maskLength + length) return;
      let payload = buffer.subarray(offset + maskLength, offset + maskLength + length);
      if (masked) {
        const mask = buffer.subarray(offset, offset + 4);
        const unmasked = Buffer.allocUnsafe(length);
        for (let i = 0; i < length; i += 1) {
          unmasked[i] = payload[i] ^ mask[i % 4];
        }
        payload = unmasked;
      }
      buffer = buffer.subarray(offset + maskLength + length);
      if (opcode === 0x8) {
        finish(1000);
        return;
      }
      if (opcode === 0x9) {
        if (!closed && !socket.destroyed) socket.write(encodePong(payload));
        continue;
      }
      if (opcode === 0x1 || opcode === 0x0) {
        if (opcode === 0x1) fragments = [];
        fragments.push(payload);
        if (fin) {
          const message = Buffer.concat(fragments).toString('utf8');
          fragments = [];
          if (child && child.stdin.writable) {
            child.stdin.write(message.endsWith('\n') ? message : `${message}\n`);
          }
        }
      }
    }
  });
  socket.on('close', () => finish(1000));
  socket.on('error', () => finish(1000));
});

server.listen(port, host, () => {
  console.log(`[plugento-acp-ws-bridge] listening on ${host}:${port} (config=${configPath})`);
});
