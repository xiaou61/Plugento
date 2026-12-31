import { api, type AgentTemplate, type AgentUserQuota, type PageResult } from '@plugento/core';
import type { ExtensionView, ExternalAgentView, KnowledgeBaseView, SkillAdminView } from '../../shared/types';
import type {
  AgentForm,
  AgentProfileView,
  AgentReleaseView,
  AgentVersionDetail,
  AgentVersionDiff,
  AgentVersionView,
  EvalDatasetOption,
} from './types';

export const agentsApi = {
  list(): Promise<AgentProfileView[]> {
    return api.get<PageResult<AgentProfileView>>('/api/v1/agent-profiles?page=1&size=100').then((p) => p.items);
  },
  templates(): Promise<AgentTemplate[]> {
    return api.get<AgentTemplate[]>('/api/v1/agent-profiles/templates');
  },
  skills(): Promise<SkillAdminView[]> {
    return api.get<PageResult<SkillAdminView>>('/api/v1/admin/skills?page=1&size=100').then((p) => p.items);
  },
  async toolPlugins(): Promise<ExtensionView[]> {
    const page = await api.get<PageResult<ExtensionView>>('/api/v1/extensions?page=1&size=100');
    return page.items.filter((ext) => !ext.builtin && ext.kind === 'TOOL_PLUGIN');
  },
  knowledgeBases(): Promise<KnowledgeBaseView[]> {
    return api.get<PageResult<KnowledgeBaseView>>('/api/v1/admin/knowledge-bases?page=1&size=100').then((p) => p.items);
  },
  async externalRuntimes(): Promise<ExternalAgentView[]> {
    return api.get<PageResult<ExternalAgentView>>('/api/v1/admin/external-agents?page=1&size=100').then((p) => p.items);
  },
  create(input: AgentForm): Promise<unknown> {
    return api.post('/api/v1/agent-profiles', input);
  },
  update(id: number, input: AgentForm): Promise<unknown> {
    return api.patch(`/api/v1/agent-profiles/${id}`, input);
  },
  remove(id: number): Promise<void> {
    return api.delete<void>(`/api/v1/agent-profiles/${id}`);
  },
  setDefault(id: number): Promise<unknown> {
    return api.patch(`/api/v1/agent-profiles/${id}`, { isDefault: true });
  },
  installTemplate(key: string): Promise<unknown> {
    return api.post(`/api/v1/agent-profiles/templates/${key}/install`);
  },
  listUserQuotas(agentId: number): Promise<AgentUserQuota[]> {
    return api.get<AgentUserQuota[]>(`/api/v1/agent-profiles/${agentId}/user-quotas`);
  },
  saveUserQuota(agentId: number, userId: number, input: Omit<AgentUserQuota, 'userId'>): Promise<AgentUserQuota> {
    return api.put<AgentUserQuota>(`/api/v1/agent-profiles/${agentId}/user-quotas/${userId}`, input);
  },
  deleteUserQuota(agentId: number, userId: number): Promise<void> {
    return api.delete<void>(`/api/v1/agent-profiles/${agentId}/user-quotas/${userId}`);
  },
  listVersions(agentId: number, page = 1, size = 20) {
    return api.get<PageResult<AgentVersionView>>(
      `/api/v1/agent-profiles/${agentId}/versions?page=${page}&size=${size}`,
    );
  },
  getVersion(agentId: number, versionNo: number): Promise<AgentVersionDetail> {
    return api.get<AgentVersionDetail>(`/api/v1/agent-profiles/${agentId}/versions/${versionNo}`);
  },
  diffVersions(agentId: number, from: number, to: number): Promise<AgentVersionDiff> {
    return api.get<AgentVersionDiff>(`/api/v1/agent-profiles/${agentId}/versions/diff?from=${from}&to=${to}`);
  },
  release(agentId: number): Promise<AgentReleaseView> {
    return api.get<AgentReleaseView>(`/api/v1/agent-profiles/${agentId}/release`);
  },
  publish(
    agentId: number,
    input: {
      versionNo?: number;
      gateDatasetId?: number;
      minToolAccuracy?: number;
      maxInvalidToolRate?: number;
      maxAvgSteps?: number;
    },
  ): Promise<AgentReleaseView> {
    return api.post<AgentReleaseView>(`/api/v1/agent-profiles/${agentId}/publish`, input);
  },
  setCanary(agentId: number, input: { versionNo?: number; percent: number }): Promise<AgentReleaseView> {
    return api.post<AgentReleaseView>(`/api/v1/agent-profiles/${agentId}/canary`, input);
  },
  rollback(agentId: number, versionNo: number): Promise<AgentProfileView> {
    return api.post<AgentProfileView>(`/api/v1/agent-profiles/${agentId}/versions/${versionNo}/rollback`, {});
  },
  async evalDatasets(): Promise<EvalDatasetOption[]> {
    try {
      const page = await api.get<PageResult<EvalDatasetOption>>('/api/v1/admin/eval/datasets?page=1&size=100');
      return page.items;
    } catch {
      return [];
    }
  },
  members(): Promise<Array<{ id: number; username: string; displayName: string }>> {
    return api
      .get<PageResult<{ id: number; username: string; displayName: string }>>('/api/v1/members?page=1&size=100')
      .then((page) => page.items);
  },
};
