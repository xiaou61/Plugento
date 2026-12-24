import { apiRequest, type ChatMention, type SessionEvent } from '@plugento/core';
import type { Citation, SessionSummaryView } from '../../shared/types';

export const chatApi = {
  createRun(
    token: string,
    sessionId: number,
    input: { content: string; attachmentIds: number[]; skillKey: string | null; mentions?: ChatMention[] },
  ): Promise<{ id: number; status?: string }> {
    return apiRequest<{ id: number; status?: string }>(`/api/v1/sessions/${sessionId}/runs`, token, {
      method: 'POST',
      body: JSON.stringify(input),
    });
  },
  /** Chat mode：发给成员的人类聊天消息（不建 Run、不写 messages） */
  sendChatMessage(
    token: string,
    sessionId: number,
    input: { content: string; mentions?: ChatMention[] },
  ): Promise<SessionEvent> {
    return apiRequest<SessionEvent>(`/api/v1/sessions/${sessionId}/chat-messages`, token, {
      method: 'POST',
      body: JSON.stringify(input),
    });
  },
  cancelRun(token: string, runId: number): Promise<void> {
    return apiRequest<void>(`/api/v1/runs/${runId}/cancel`, token, {
      method: 'POST',
    });
  },
  regenerate(token: string, sessionId: number): Promise<{ id: number; status?: string }> {
    return apiRequest<{ id: number; status?: string }>(`/api/v1/sessions/${sessionId}/regenerate`, token, {
      method: 'POST',
    });
  },
  setFeedback(token: string, runId: number, rating: 'UP' | 'DOWN'): Promise<void> {
    return apiRequest<void>(`/api/v1/runs/${runId}/feedback`, token, {
      method: 'PUT',
      body: JSON.stringify({ rating }),
    });
  },
  clearFeedback(token: string, runId: number): Promise<void> {
    return apiRequest<void>(`/api/v1/runs/${runId}/feedback`, token, {
      method: 'DELETE',
    });
  },
  citations(token: string, runId: number): Promise<Citation[]> {
    return apiRequest<Citation[]>(`/api/v1/runs/${runId}/citations`, token);
  },
  summary(token: string, sessionId: number): Promise<SessionSummaryView> {
    return apiRequest<SessionSummaryView>(`/api/v1/sessions/${sessionId}/summary`, token);
  },
  refreshSummary(token: string, sessionId: number): Promise<SessionSummaryView> {
    return apiRequest<SessionSummaryView>(`/api/v1/sessions/${sessionId}/summary/refresh`, token, {
      method: 'POST',
    });
  },
  confirm(token: string, runId: number, stepId: number, approve: boolean): Promise<void> {
    return apiRequest<void>(`/api/v1/runs/${runId}/confirm`, token, {
      method: 'POST',
      body: JSON.stringify({ stepId, approve }),
    });
  },
};
