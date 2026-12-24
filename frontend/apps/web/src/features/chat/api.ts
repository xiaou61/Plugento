import { apiRequest, type ChatMention, type HtmlWidget, type SessionEvent } from '@plugento/core';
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
  /** 编辑自己的聊天消息（仅改会话事件载荷，不进模型上下文） */
  editChatMessage(token: string, sessionId: number, eventId: number, content: string): Promise<SessionEvent> {
    return apiRequest<SessionEvent>(`/api/v1/sessions/${sessionId}/chat-messages/${eventId}`, token, {
      method: 'PATCH',
      body: JSON.stringify({ content }),
    });
  },
  /** 撤回聊天消息（发送人本人或 Editor+） */
  recallChatMessage(token: string, sessionId: number, eventId: number): Promise<SessionEvent> {
    return apiRequest<SessionEvent>(`/api/v1/sessions/${sessionId}/chat-messages/${eventId}`, token, {
      method: 'DELETE',
    });
  },
  widgets(token: string, sessionId: number): Promise<HtmlWidget[]> {
    return apiRequest<HtmlWidget[]>(`/api/v1/sessions/${sessionId}/widgets`, token);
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
