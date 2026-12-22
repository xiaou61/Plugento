import { createContext, useCallback, useContext, useMemo, useState } from 'react';
import type { ReactNode } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { authApi, type User } from '@plugento/core';

export const AUTH_ME_QUERY_KEY = ['auth', 'me'] as const;

export type AuthContextValue = {
  user: User | null;
  loading: boolean;
  loggingIn: boolean;
  error: string;
  login: (username: string, password: string) => Promise<User>;
  logout: () => Promise<void>;
  refresh: () => Promise<User | null>;
};

const AuthContext = createContext<AuthContextValue | null>(null);

/** 应用统一认证上下文：启动恢复 /auth/me、登录、退出与错误状态。 */
export function AuthProvider({ children }: { children: ReactNode }) {
  const queryClient = useQueryClient();
  const [signedOut, setSignedOut] = useState(false);
  const [loginError, setLoginError] = useState('');

  const meQuery = useQuery({
    queryKey: AUTH_ME_QUERY_KEY,
    queryFn: authApi.me,
    enabled: !signedOut,
    retry: false,
    staleTime: 30_000,
  });

  const loginMutation = useMutation({
    mutationFn: ({ username, password }: { username: string; password: string }) => authApi.login(username, password),
    onSuccess: (result) => {
      setLoginError('');
      setSignedOut(false);
      queryClient.setQueryData(AUTH_ME_QUERY_KEY, result.user);
    },
    onError: (error) => {
      setLoginError(error instanceof Error ? error.message : '登录失败');
    },
  });

  const user = signedOut ? null : (meQuery.data ?? null);
  const loading = !signedOut && meQuery.isLoading;
  const meError =
    !signedOut && meQuery.error ? (meQuery.error instanceof Error ? meQuery.error.message : '登录失效') : '';
  const error = loginError || meError;

  const login = useCallback(
    async (username: string, password: string) => {
      setLoginError('');
      const result = await loginMutation.mutateAsync({ username, password });
      return result.user;
    },
    [loginMutation],
  );

  const logout = useCallback(async () => {
    try {
      await authApi.logout();
    } catch {
      // 退出是尽力而为，本地状态必须清空
    }
    setLoginError('');
    setSignedOut(true);
    queryClient.clear();
  }, [queryClient]);

  const refresh = useCallback(async () => {
    setSignedOut(false);
    const result = await meQuery.refetch();
    return result.data ?? null;
  }, [meQuery]);

  const value = useMemo<AuthContextValue>(
    () => ({
      user,
      loading,
      loggingIn: loginMutation.isPending,
      error,
      login,
      logout,
      refresh,
    }),
    [user, loading, loginMutation.isPending, error, login, logout, refresh],
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthContextValue {
  const context = useContext(AuthContext);
  if (!context) {
    throw new Error('useAuth 必须在 AuthProvider 内使用');
  }
  return context;
}
