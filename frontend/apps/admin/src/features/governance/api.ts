import { api, type PageResult } from '@plugento/core';
import type {
  GovernanceAgentView,
  GovernanceChangeInput,
  GovernanceChangeRequestView,
  GovernanceProfileInput,
  GovernanceReviewInput,
  GovernanceSummaryView,
} from './types';

export type GovernanceAgentQuery = {
  page?: number;
  size?: number;
  keyword?: string;
  riskLevel?: string;
  autonomyLevel?: string;
  check?: string;
};

export function buildGovernanceAgentQuery(params: GovernanceAgentQuery): string {
  const query = new URLSearchParams({ page: String(params.page ?? 1), size: String(params.size ?? 10) });
  for (const key of ['keyword', 'riskLevel', 'autonomyLevel', 'check'] as const) {
    const value = params[key]?.trim();
    if (value) query.set(key, value);
  }
  return query.toString();
}

export const governanceApi = {
  summary(): Promise<GovernanceSummaryView> {
    return api.get<GovernanceSummaryView>('/api/v1/admin/governance/summary');
  },
  listAgents(params: GovernanceAgentQuery): Promise<PageResult<GovernanceAgentView>> {
    return api.get<PageResult<GovernanceAgentView>>(
      `/api/v1/admin/governance/agents?${buildGovernanceAgentQuery(params)}`,
    );
  },
  getAgent(agentId: number): Promise<GovernanceAgentView> {
    return api.get<GovernanceAgentView>(`/api/v1/admin/governance/agents/${agentId}`);
  },
  updateProfile(agentId: number, input: GovernanceProfileInput): Promise<GovernanceAgentView> {
    return api.put<GovernanceAgentView>(`/api/v1/admin/governance/agents/${agentId}`, input);
  },
  recordReview(agentId: number, input: GovernanceReviewInput): Promise<GovernanceAgentView> {
    return api.post<GovernanceAgentView>(`/api/v1/admin/governance/agents/${agentId}/review`, input);
  },
  createChangeRequest(agentId: number, input: GovernanceChangeInput): Promise<GovernanceChangeRequestView> {
    return api.post<GovernanceChangeRequestView>(`/api/v1/admin/governance/agents/${agentId}/change-requests`, input);
  },
  listChangeRequests(
    agentId?: number,
    status?: string,
    page = 1,
    size = 10,
  ): Promise<PageResult<GovernanceChangeRequestView>> {
    const query = new URLSearchParams({ page: String(page), size: String(size) });
    if (agentId) query.set('agentId', String(agentId));
    if (status) query.set('status', status);
    return api.get<PageResult<GovernanceChangeRequestView>>(`/api/v1/admin/governance/change-requests?${query}`);
  },
  applyChangeRequest(id: number): Promise<GovernanceChangeRequestView> {
    return api.post<GovernanceChangeRequestView>(`/api/v1/admin/governance/change-requests/${id}/apply`);
  },
  rejectChangeRequest(id: number): Promise<GovernanceChangeRequestView> {
    return api.post<GovernanceChangeRequestView>(`/api/v1/admin/governance/change-requests/${id}/reject`);
  },
};
