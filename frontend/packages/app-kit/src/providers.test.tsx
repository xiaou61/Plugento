import { QueryClient } from '@tanstack/react-query';
import { act, renderHook, waitFor } from '@testing-library/react';
import type { ReactNode } from 'react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { AppProviders, useAuth, useCapabilities } from './index';

function createTestClient() {
  return new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: 0 } },
  });
}

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('@plugento/app-kit providers', () => {
  it('AuthProvider 恢复登录态、登录、加载能力清单并退出', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const path = String(input);
      const method = init?.method ?? 'GET';
      if (path === '/api/v1/auth/me' && method === 'GET') {
        return jsonResponse({ error: '未登录' }, 401);
      }
      if (path === '/api/v1/auth/login' && method === 'POST') {
        return jsonResponse({
          expiresInSeconds: 3600,
          user: { id: 1, username: 'admin', displayName: '管理员', role: 'ADMIN', workspaceId: 1 },
        });
      }
      if (path === '/api/v1/capabilities') {
        return jsonResponse({ capabilities: ['knowledge', 'wecom-channel'], modules: [] });
      }
      if (path === '/api/v1/auth/logout' && method === 'POST') {
        return new Response(null, { status: 204 });
      }
      return jsonResponse({ error: 'not found' }, 404);
    });
    vi.stubGlobal('fetch', fetchMock);

    const client = createTestClient();
    const wrapper = ({ children }: { children: ReactNode }) => <AppProviders client={client}>{children}</AppProviders>;
    const { result } = renderHook(() => ({ auth: useAuth(), caps: useCapabilities() }), { wrapper });

    await waitFor(() => expect(result.current.auth.loading).toBe(false));
    expect(result.current.auth.user).toBeNull();
    expect(result.current.auth.error).toBe('未登录');

    await act(async () => {
      const user = await result.current.auth.login('admin', 'plugento-dev');
      expect(user.role).toBe('ADMIN');
    });
    await waitFor(() => expect(result.current.auth.user?.username).toBe('admin'));
    await waitFor(() => expect(result.current.caps.hasCapability('knowledge')).toBe(true));
    expect(result.current.caps.hasCapability('wecom-channel')).toBe(true);
    expect(result.current.caps.hasCapability('external-agents')).toBe(false);

    await act(async () => {
      await result.current.auth.logout();
    });
    await waitFor(() => expect(result.current.auth.user).toBeNull());
    expect(result.current.auth.loggingIn).toBe(false);
  });
});
