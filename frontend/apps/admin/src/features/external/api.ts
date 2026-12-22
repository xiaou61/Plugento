import { api } from '@plugento/core';
import { parseEnvLines } from './constants';
import type { ExternalAgentForm, ExternalAgentStatus } from './types';

function payload(values: ExternalAgentForm) {
  return {
    runtimeKey: values.runtimeKey?.trim(),
    name: values.name?.trim(),
    icon: values.icon?.trim() || '🤖',
    category: values.category?.trim() || '编程',
    description: values.description?.trim() || '',
    protocol: 'ACP',
    command: (values.command ?? '').trim().split(/\s+/).filter(Boolean),
    sandboxMode: values.sandboxMode,
    sandboxImage: values.sandboxImage?.trim() || null,
    permissionMode: values.permissionMode,
    env: parseEnvLines(values.env),
    secretEnv: parseEnvLines(values.secretEnv),
    enabled: Boolean(values.enabled),
  };
}

export const externalApi = {
  status(): Promise<ExternalAgentStatus> {
    return api.get<ExternalAgentStatus>('/api/v1/admin/external-agents/status');
  },
  create(values: ExternalAgentForm): Promise<unknown> {
    return api.post('/api/v1/admin/external-agents', payload(values));
  },
  update(id: number, values: ExternalAgentForm): Promise<unknown> {
    return api.patch(`/api/v1/admin/external-agents/${id}`, payload(values));
  },
  remove(id: number): Promise<void> {
    return api.delete<void>(`/api/v1/admin/external-agents/${id}`);
  },
};
