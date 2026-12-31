import { api, type PageResult } from '@plugento/core';
import type {
  AgentAuthPolicyForm,
  AgentAuthPolicyView,
  AgentIdentityForm,
  AgentIdentityView,
  AgentOption,
} from './types';

export const agentIdentityApi = {
  listAgents(): Promise<PageResult<AgentOption>> {
    return api.get<PageResult<AgentOption>>('/api/v1/agent-profiles?page=1&size=100');
  },
  ensure(input: AgentIdentityForm): Promise<AgentIdentityView> {
    return api.post<AgentIdentityView>('/api/v1/admin/agent-identities', input);
  },
  rotate(id: number): Promise<AgentIdentityView> {
    return api.post<AgentIdentityView>(`/api/v1/admin/agent-identities/${id}/rotate`);
  },
  revoke(id: number): Promise<AgentIdentityView> {
    return api.post<AgentIdentityView>(`/api/v1/admin/agent-identities/${id}/revoke`);
  },
  createPolicy(input: AgentAuthPolicyForm): Promise<AgentAuthPolicyView> {
    return api.post<AgentAuthPolicyView>('/api/v1/admin/agent-identities/policies', input);
  },
  updatePolicy(id: number, input: AgentAuthPolicyForm): Promise<AgentAuthPolicyView> {
    return api.put<AgentAuthPolicyView>(`/api/v1/admin/agent-identities/policies/${id}`, input);
  },
  removePolicy(id: number): Promise<void> {
    return api.delete<void>(`/api/v1/admin/agent-identities/policies/${id}`);
  },
};
