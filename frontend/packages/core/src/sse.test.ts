import { afterEach, describe, expect, it, vi } from 'vitest';
import { streamSse } from './sse';

function streamResponse(chunks: string[]) {
  const encoder = new TextEncoder();
  const body = new ReadableStream<Uint8Array>({
    start(controller) {
      for (const chunk of chunks) controller.enqueue(encoder.encode(chunk));
      controller.close();
    },
  });
  return new Response(body, { status: 200 });
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('@plugento/core streamSse', () => {
  it('按 SSE 规范拼接多行 data 并冲刷流末尾无空行的事件', async () => {
    vi.stubGlobal(
      'fetch',
      vi
        .fn()
        .mockResolvedValue(
          streamResponse(['event: message\ndata: {"a":\ndata: 1}\n\n', 'event: done\ndata: {"ok":true}']),
        ),
    );
    const events: Array<[string, Record<string, unknown>]> = [];
    await streamSse('/api/v1/runs/1/events', '', (event, data) => events.push([event, data]));
    expect(events).toEqual([
      ['message', { a: 1 }],
      ['done', { ok: true }],
    ]);
  });

  it('只有 JSON 解析失败被忽略，onEvent 抛出的异常向上传播', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(streamResponse(['data: not-json\n\n', 'event: ok\ndata: {"v":1}\n\n'])),
    );
    await expect(
      streamSse('/api/v1/runs/1/events', '', () => {
        throw new Error('callback boom');
      }),
    ).rejects.toThrow('callback boom');
  });
});
