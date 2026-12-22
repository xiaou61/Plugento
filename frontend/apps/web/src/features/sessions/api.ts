import { apiRequest, type PageResult, type Session, type SessionDetail } from '@plugento/core';

export const sessionsApi = {
  list(token: string): Promise<PageResult<Session>> {
    return apiRequest<PageResult<Session>>('/api/v1/sessions?page=1&size=100', token);
  },
  search(token: string, query: string): Promise<PageResult<Session>> {
    return apiRequest<PageResult<Session>>(
      `/api/v1/sessions/search?q=${encodeURIComponent(query)}&page=1&size=50`,
      token,
    );
  },
  create(token: string, agentId: number | null): Promise<Session> {
    return apiRequest<Session>('/api/v1/sessions', token, {
      method: 'POST',
      body: JSON.stringify({ title: '新会话', agentProfileId: agentId }),
    });
  },
  detail(token: string, sessionId: number): Promise<SessionDetail> {
    return apiRequest<SessionDetail>(`/api/v1/sessions/${sessionId}`, token);
  },
  resetContext(token: string, sessionId: number): Promise<SessionDetail> {
    return apiRequest<SessionDetail>(`/api/v1/sessions/${sessionId}/context/reset`, token, {
      method: 'POST',
    });
  },
  compact(token: string, sessionId: number): Promise<SessionDetail> {
    return apiRequest<SessionDetail>(`/api/v1/sessions/${sessionId}/compact`, token, {
      method: 'POST',
    });
  },
  rewind(token: string, sessionId: number, eventId: number): Promise<SessionDetail> {
    return apiRequest<SessionDetail>(`/api/v1/sessions/${sessionId}/rewind`, token, {
      method: 'POST',
      body: JSON.stringify({ eventId }),
    });
  },
  fork(token: string, sessionId: number, throughEventId?: number): Promise<Session> {
    return apiRequest<Session>(`/api/v1/sessions/${sessionId}/fork`, token, {
      method: 'POST',
      body: JSON.stringify({ throughEventId: throughEventId ?? null }),
    });
  },
};
