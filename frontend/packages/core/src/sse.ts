export type SseHandler = (event: string, data: Record<string, unknown>) => void;

/**
 * 订阅 Plugento 的 SSE 事件流（fetch 流，同源自动携带 HttpOnly Cookie 会话）。
 * 每个事件的 data 是 JSON 对象；解析失败的片段会忽略。多行 data 按 SSE 规范用换行拼接，
 * 流结束时冲刷解码器与残留缓冲区（无结尾空行的事件也会派发）。
 */
export async function streamSse(
  path: string,
  _token: string,
  onEvent: SseHandler,
  signal?: AbortSignal,
): Promise<void> {
  const response = await fetch(path, {
    credentials: 'same-origin',
    signal,
  });
  if (!response.ok || !response.body) {
    throw new Error(`无法连接事件流（HTTP ${response.status}）`);
  }
  await consumeSse(response, onEvent);
}

/** 以 POST JSON 请求体订阅 SSE（如「问知识库」流式问答），其余语义与 streamSse 相同。 */
export async function streamSsePost(
  path: string,
  _token: string,
  body: unknown,
  onEvent: SseHandler,
  signal?: AbortSignal,
): Promise<void> {
  const response = await fetch(path, {
    method: 'POST',
    credentials: 'same-origin',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body ?? {}),
    signal,
  });
  if (!response.ok || !response.body) {
    let message = `无法连接事件流（HTTP ${response.status}）`;
    try {
      const parsed = (await response.json()) as { error?: string };
      if (parsed && typeof parsed.error === 'string' && parsed.error) message = parsed.error;
    } catch {
      // 非 JSON 错误体时使用默认提示
    }
    throw new Error(message);
  }
  await consumeSse(response, onEvent);
}

async function consumeSse(response: Response, onEvent: SseHandler): Promise<void> {
  const reader = response.body!.getReader();
  const decoder = new TextDecoder();
  let buffer = '';

  function emitBlock(raw: string) {
    let event = 'message';
    const dataLines: string[] = [];
    for (const line of raw.split('\n')) {
      if (line.startsWith('event:')) event = line.slice(6).trim();
      else if (line.startsWith('data:')) dataLines.push(line.slice(5).replace(/^ /, ''));
    }
    if (dataLines.length === 0) return;
    let parsed: Record<string, unknown>;
    try {
      parsed = JSON.parse(dataLines.join('\n')) as Record<string, unknown>;
    } catch {
      return; // 忽略无法解析的片段
    }
    onEvent(event, parsed);
  }

  try {
    for (;;) {
      const { done, value } = await reader.read();
      if (done) {
        buffer = (buffer + decoder.decode()).replace(/\r\n/g, '\n');
        break;
      }
      buffer = (buffer + decoder.decode(value, { stream: true })).replace(/\r\n/g, '\n');
      let boundary = buffer.indexOf('\n\n');
      while (boundary >= 0) {
        emitBlock(buffer.slice(0, boundary));
        buffer = buffer.slice(boundary + 2);
        boundary = buffer.indexOf('\n\n');
      }
    }
    if (buffer.trim()) emitBlock(buffer);
  } finally {
    try {
      await reader.cancel();
    } catch {
      // 流已关闭或取消失败可忽略
    }
    reader.releaseLock();
  }
}
