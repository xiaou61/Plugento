import { api, type PageResult } from '@plugento/core';
import type { ExposedTargetView, RemoteAgentForm, RemoteAgentView } from './types';

export function buildRemoteAgentPayload(values: RemoteAgentForm) {
  const payload: Record<string, unknown> = {
    agentCardUrl: values.agentCardUrl?.trim(),
    trustLevel: values.trustLevel,
    authType: values.authType,
    enabled: Boolean(values.enabled),
  };
  if (values.name?.trim()) {
    payload.name = values.name.trim();
  }
  if (values.authType === 'HEADER') {
    payload.authHeaderName = values.authHeaderName?.trim();
  }
  if (values.authToken?.trim()) {
    payload.authToken = values.authToken.trim();
  }
  return payload;
}

export const a2aApi = {
  exposedTargets(): Promise<ExposedTargetView[]> {
    return api.get<ExposedTargetView[]>('/api/v1/admin/a2a/agent-cards');
  },
  listRemoteAgents(): Promise<PageResult<RemoteAgentView>> {
    return api.get<PageResult<RemoteAgentView>>('/api/v1/admin/a2a/remote-agents?page=1&size=100');
  },
  createRemoteAgent(values: RemoteAgentForm): Promise<RemoteAgentView> {
    return api.post<RemoteAgentView>('/api/v1/admin/a2a/remote-agents', buildRemoteAgentPayload(values));
  },
  updateRemoteAgent(id: number, values: RemoteAgentForm): Promise<RemoteAgentView> {
    return api.patch<RemoteAgentView>(`/api/v1/admin/a2a/remote-agents/${id}`, buildRemoteAgentPayload(values));
  },
  setRemoteAgentEnabled(id: number, enabled: boolean): Promise<RemoteAgentView> {
    return api.patch<RemoteAgentView>(`/api/v1/admin/a2a/remote-agents/${id}`, { enabled });
  },
  refreshRemoteAgent(id: number): Promise<RemoteAgentView> {
    return api.post<RemoteAgentView>(`/api/v1/admin/a2a/remote-agents/${id}/refresh`);
  },
  removeRemoteAgent(id: number): Promise<void> {
    return api.delete<void>(`/api/v1/admin/a2a/remote-agents/${id}`);
  },
};
