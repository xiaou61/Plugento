import {
  apiRequest,
  type BranchArtifactConflictPolicy,
  type BranchMergeResult,
  type CreateShareLinkResult,
  type MemberDirectoryItem,
  type PageResult,
  type Session,
  type SessionDetail,
  type SessionMembersView,
  type SessionShareLink,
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
  fork(
    token: string,
    sessionId: number,
    throughEventId?: number,
    options?: { title?: string; tokenLimitM?: number | null },
  ): Promise<Session> {
    return apiRequest<Session>(`/api/v1/sessions/${sessionId}/fork`, token, {
      method: 'POST',
      body: JSON.stringify({
        throughEventId: throughEventId ?? null,
        title: options?.title ?? null,
        tokenLimitM: options?.tokenLimitM ?? null,
      }),
    });
  },
  mergeBranch(
    token: string,
    sessionId: number,
    options?: { cherryPickEventIds?: number[]; artifactConflictPolicy?: BranchArtifactConflictPolicy },
  ): Promise<BranchMergeResult> {
    return apiRequest<BranchMergeResult>(`/api/v1/sessions/${sessionId}/merge`, token, {
      method: 'POST',
      body: JSON.stringify({
        cherryPickEventIds: options?.cherryPickEventIds ?? null,
        artifactConflictPolicy: options?.artifactConflictPolicy ?? 'RENAME',
      }),
    });
  },
  updateBranchQuota(token: string, sessionId: number, tokenLimitM: number | null): Promise<Session> {
    return apiRequest<Session>(`/api/v1/sessions/${sessionId}/branch`, token, {
      method: 'PATCH',
      body: JSON.stringify({ tokenLimitM }),
    });
  },
  directory(token: string, query: string, scope: 'workspace' | 'all' = 'workspace'): Promise<MemberDirectoryItem[]> {
    const scopeParam = scope === 'all' ? '&scope=all' : '';
    return apiRequest<MemberDirectoryItem[]>(
      `/api/v1/member-directory?q=${encodeURIComponent(query)}${scopeParam}`,
      token,
    );
  },
  shareLinks(token: string, sessionId: number): Promise<SessionShareLink[]> {
    return apiRequest<SessionShareLink[]>(`/api/v1/sessions/${sessionId}/share-links`, token);
  },
  createShareLink(token: string, sessionId: number, expiresInHours: number): Promise<CreateShareLinkResult> {
    return apiRequest<CreateShareLinkResult>(`/api/v1/sessions/${sessionId}/share-links`, token, {
      method: 'POST',
      body: JSON.stringify({ expiresInHours }),
    });
  },
  revokeShareLink(token: string, sessionId: number, linkId: number): Promise<void> {
    return apiRequest<void>(`/api/v1/sessions/${sessionId}/share-links/${linkId}`, token, { method: 'DELETE' });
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
  transferOwner(token: string, sessionId: number, userId: number): Promise<SessionMembersView> {
    return apiRequest<SessionMembersView>(`/api/v1/sessions/${sessionId}/owner`, token, {
      method: 'POST',
      body: JSON.stringify({ userId }),
    });
  },
  leaveSession(token: string, sessionId: number): Promise<void> {
    return apiRequest<void>(`/api/v1/sessions/${sessionId}/members/me`, token, { method: 'DELETE' });
  },
};
