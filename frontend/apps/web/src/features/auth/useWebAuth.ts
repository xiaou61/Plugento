import { useCallback, useState } from 'react';
import { apiLogin, apiRequest, type User } from '@plugento/core';
import type { LoginValues } from './types';

/** 工作台认证状态：启动恢复、登录与退出。 */
export function useWebAuth() {
  const [token, setToken] = useState<string | null>(null);
  const [user, setUser] = useState<User | null>(null);
  const [checking, setChecking] = useState(true);
  const [loggingIn, setLoggingIn] = useState(false);
  const [error, setError] = useState('');

  const restore = useCallback(async (afterAuth: () => Promise<void>) => {
    try {
      const me = await apiRequest<User>('/api/v1/auth/me', null);
      setUser(me);
      setToken('session');
      await afterAuth();
    } catch {
      setToken(null);
      setUser(null);
    } finally {
      setChecking(false);
    }
  }, []);

  async function login(values: LoginValues, afterAuth: (token: string) => Promise<void>) {
    setError('');
    setLoggingIn(true);
    try {
      const result = await apiLogin(values.username, values.password);
      setToken('session');
      setUser(result.user);
      await afterAuth('session');
    } catch (e) {
      setError(e instanceof Error ? e.message : '登录失败');
    } finally {
      setLoggingIn(false);
    }
  }

  async function logout(beforeClear: () => void) {
    if (token) {
      await apiRequest<void>('/api/v1/auth/logout', token, { method: 'POST' }).catch(() => undefined);
    }
    setToken(null);
    setUser(null);
    beforeClear();
  }

  return { token, user, checking, loggingIn, error, restore, login, logout, setError };
}
