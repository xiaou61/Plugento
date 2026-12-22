import { api } from '../http';
import type { LoginResult, User } from '../types';

/** 本地账号会话 API：登录/当前用户/退出（HttpOnly Cookie 会话）。 */
export const authApi = {
  login(username: string, password: string): Promise<LoginResult> {
    return api.post<LoginResult>('/api/v1/auth/login', { username, password });
  },
  me(): Promise<User> {
    return api.get<User>('/api/v1/auth/me');
  },
  logout(): Promise<void> {
    return api.post<void>('/api/v1/auth/logout');
  },
};
