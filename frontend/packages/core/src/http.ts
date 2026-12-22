import type { LoginResult } from './types';

/** 统一 API 错误：保留 HTTP 状态码与解析后的错误体，便于调用方/Query 层区分 401/403/404。 */
export class ApiError extends Error {
  readonly status: number;
  readonly body: unknown;

  constructor(message: string, status: number, body: unknown) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.body = body;
  }
}

async function parseError(response: Response): Promise<{ message: string; body: unknown }> {
  const fallback = `请求失败（HTTP ${response.status}）`;
  try {
    const body: unknown = await response.json();
    if (body && typeof body === 'object' && 'error' in body) {
      const error = (body as { error?: unknown }).error;
      if (typeof error === 'string' && error.trim()) {
        return { message: error, body };
      }
    }
    return { message: fallback, body };
  } catch {
    return { message: fallback, body: null };
  }
}

async function request<T>(path: string, init: RequestInit = {}): Promise<T> {
  const headers = new Headers(init.headers);
  if (
    init.body !== undefined &&
    init.body !== null &&
    !(init.body instanceof FormData) &&
    !headers.has('Content-Type')
  ) {
    headers.set('Content-Type', 'application/json');
  }
  const response = await fetch(path, {
    ...init,
    credentials: 'same-origin',
    headers,
  });
  if (!response.ok) {
    const { message, body } = await parseError(response);
    throw new ApiError(message, response.status, body);
  }
  if (response.status === 204) {
    return undefined as T;
  }
  const text = await response.text();
  if (!text) {
    return undefined as T;
  }
  return JSON.parse(text) as T;
}

function jsonBody(body: unknown): BodyInit | undefined {
  return body === undefined ? undefined : JSON.stringify(body);
}

export type ApiRequestInit = Omit<RequestInit, 'method' | 'body'>;

/**
 * 领域 API 客户端：同源 HttpOnly Cookie 会话，自动序列化 JSON、解析错误体并抛出 ApiError。
 * apiRequest/_token 为迁移期兼容层，后续 feature 统一使用 api.*。
 */
export const api = {
  request,
  get<T>(path: string, init?: ApiRequestInit): Promise<T> {
    return request<T>(path, { ...init, method: 'GET' });
  },
  post<T>(path: string, body?: unknown, init?: ApiRequestInit): Promise<T> {
    return request<T>(path, { ...init, method: 'POST', body: jsonBody(body) });
  },
  put<T>(path: string, body?: unknown, init?: ApiRequestInit): Promise<T> {
    return request<T>(path, { ...init, method: 'PUT', body: jsonBody(body) });
  },
  patch<T>(path: string, body?: unknown, init?: ApiRequestInit): Promise<T> {
    return request<T>(path, { ...init, method: 'PATCH', body: jsonBody(body) });
  },
  delete<T>(path: string, init?: ApiRequestInit): Promise<T> {
    return request<T>(path, { ...init, method: 'DELETE' });
  },
  upload<T>(path: string, form: FormData, init?: ApiRequestInit): Promise<T> {
    return request<T>(path, { ...init, method: 'POST', body: form });
  },
};

/**
 * 旧版统一 API 请求（迁移期保留）：`_token` 参数已不使用，仅保持调用签名兼容。
 * 认证走同源 HttpOnly Cookie 会话，前端不保存/不传递任何 Token。
 */
export async function apiRequest<T>(path: string, _token: string | null, init?: RequestInit): Promise<T> {
  return request<T>(path, init);
}

export async function apiLogin(username: string, password: string): Promise<LoginResult> {
  return api.post<LoginResult>('/api/v1/auth/login', { username, password });
}

/** 以 multipart/form-data 上传（Cookie 会话同源自动携带，不手动设置 Content-Type）。 */
export async function uploadForm<T>(path: string, _token: string, form: FormData): Promise<T> {
  return api.upload<T>(path, form);
}
