import {
  apiRequest,
  type MemberDirectoryItem,
  type PageResult,
  type Session,
  type SessionDetail,
  type SessionMembersView,
} from '@plugento/core';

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
  directory(token: string, query: string): Promise<MemberDirectoryItem[]> {
    return apiRequest<MemberDirectoryItem[]>(`/api/v1/member-directory?q=${encodeURIComponent(query)}`, token);
  },
  members(token: string, sessionId: number): Promise<SessionMembersView> {
    return apiRequest<SessionMembersView>(`/api/v1/sessions/${sessionId}/members`, token);
  },
  addMember(token: string, sessionId: number, userId: number, role: string): Promise<SessionMembersView> {
    return apiRequest<SessionMembersView>(`/api/v1/sessions/${sessionId}/members`, token, {
      method: 'POST',
      body: JSON.stringify({ userId, role }),
    });
  },
  updateMember(token: string, sessionId: number, userId: number, role: string): Promise<SessionMembersView> {
    return apiRequest<SessionMembersView>(`/api/v1/sessions/${sessionId}/members/${userId}`, token, {
      method: 'PATCH',
      body: JSON.stringify({ role }),
    });
  },
  removeMember(token: string, sessionId: number, userId: number): Promise<void> {
    return apiRequest<void>(`/api/v1/sessions/${sessionId}/members/${userId}`, token, { method: 'DELETE' });
  },
};
