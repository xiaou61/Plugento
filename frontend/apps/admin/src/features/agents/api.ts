import { api, type AgentTemplate, type AgentUserQuota, type PageResult } from '@plugento/core';
import type { ExtensionView, ExternalAgentView, KnowledgeBaseView, SkillAdminView } from '../../shared/types';
import type { AgentForm, AgentProfileView } from './types';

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
  members(): Promise<Array<{ id: number; username: string; displayName: string }>> {
    return api
      .get<PageResult<{ id: number; username: string; displayName: string }>>('/api/v1/members?page=1&size=100')
      .then((page) => page.items);
  },
};
