import { afterEach, describe, expect, it, vi } from 'vitest';
import { ApiError, api, apiRequest, uploadForm } from './http';

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('@plugento/core http', () => {
  it('api.get 解析 JSON 并使用同源 Cookie', async () => {
    const fetchMock = vi.fn().mockResolvedValue(jsonResponse({ ok: true }));
    vi.stubGlobal('fetch', fetchMock);
    await expect(api.get<{ ok: boolean }>('/api/v1/test')).resolves.toEqual({ ok: true });
    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/test',
      expect.objectContaining({ method: 'GET', credentials: 'same-origin' }),
    );
  });

  it('api.post 序列化 JSON 与解析后端错误为 ApiError', async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(jsonResponse({ error: '参数非法' }, 400))
      .mockResolvedValueOnce(new Response(null, { status: 204 }));
    vi.stubGlobal('fetch', fetchMock);

    await expect(api.post('/api/v1/test', { a: 1 })).rejects.toMatchObject({
      name: 'ApiError',
      message: '参数非法',
      status: 400,
    });
    await expect(api.post('/api/v1/delete', { a: 1 })).resolves.toBeUndefined();
    const init = fetchMock.mock.calls[0]?.[1] as RequestInit;
    expect(init.body).toBe('{"a":1}');
    expect((init.headers as Headers).get('Content-Type')).toBe('application/json');
  });

  it('ApiError 保留状态码与非 JSON 错误回退文案', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('oops', { status: 502 })));
    const error = await api.get('/api/v1/fail').catch((e: unknown) => e);
    expect(error).toBeInstanceOf(ApiError);
    expect((error as ApiError).status).toBe(502);
    expect((error as ApiError).message).toContain('HTTP 502');
  });

  it('legacy apiRequest 与 uploadForm 保持兼容', async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(jsonResponse({ ok: 1 }))
      .mockResolvedValueOnce(jsonResponse({ id: 7 }));
    vi.stubGlobal('fetch', fetchMock);
    await expect(apiRequest<{ ok: number }>('/api/v1/legacy', 'session')).resolves.toEqual({ ok: 1 });
    const form = new FormData();
    form.append('file', new Blob(['x']), 'a.txt');
    await expect(uploadForm<{ id: number }>('/api/v1/upload', 'session', form)).resolves.toEqual({ id: 7 });
    const uploadInit = fetchMock.mock.calls[1]?.[1] as RequestInit;
    expect(uploadInit.body).toBeInstanceOf(FormData);
    expect((uploadInit.headers as Headers).has('Content-Type')).toBe(false);
  });
});
