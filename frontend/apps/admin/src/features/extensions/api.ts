import { api, type PageResult } from '@plugento/core';
import type { ExtensionView } from '../../shared/types';
import type {
  ExtensionConfigView,
  ExtensionLogView,
  ExtensionVersionView,
  GatewayPluginForm,
  GatewayServerOption,
  PluginDraftInput,
  PluginDraftPreview,
} from './types';

export const extensionsApi = {
  async list(): Promise<ExtensionView[]> {
    const page = await api.get<PageResult<ExtensionView>>('/api/v1/extensions?page=1&size=100');
    return page.items.filter((ext) => !ext.builtin && ext.kind === 'TOOL_PLUGIN');
  },
  setEnabled(id: string, enabled: boolean): Promise<unknown> {
    return api.patch(`/api/v1/extensions/${id}`, { enabled });
  },
  setRuntimeIsolation(id: string, runtimeIsolation: string): Promise<ExtensionView> {
    return api.put<ExtensionView>(`/api/v1/extensions/${id}/runtime-isolation`, { runtimeIsolation });
  },
  install(file: File): Promise<unknown> {
    const form = new FormData();
    form.append('file', file);
    return api.upload('/api/v1/extensions/install', form);
  },
  remove(id: string): Promise<void> {
    return api.delete<void>(`/api/v1/extensions/${id}`);
  },
  loadConfig(id: string): Promise<ExtensionConfigView> {
    return api.get<ExtensionConfigView>(`/api/v1/extensions/${id}/config`);
  },
  saveConfig(id: string, values: Record<string, string>): Promise<ExtensionConfigView> {
    return api.put<ExtensionConfigView>(`/api/v1/extensions/${id}/config`, { values });
  },
  loadLogs(id: string): Promise<ExtensionLogView> {
    return api.get<ExtensionLogView>(`/api/v1/extensions/${id}/logs?tail=200`);
  },
  loadVersions(id: string): Promise<ExtensionVersionView[]> {
    return api.get<ExtensionVersionView[]>(`/api/v1/extensions/${id}/versions`);
  },
  rollback(id: string, version: string): Promise<ExtensionView> {
    return api.post<ExtensionView>(`/api/v1/extensions/${id}/versions/${encodeURIComponent(version)}/rollback`);
  },
  loadMcpServers(): Promise<GatewayServerOption[]> {
    return api.get<{ items: GatewayServerOption[] }>('/api/v1/admin/mcp-gateway/servers').then((data) => data.items);
  },
  previewDraft(values: PluginDraftInput): Promise<PluginDraftPreview> {
    return api.post<PluginDraftPreview>('/api/v1/extensions/drafts/preview', values);
  },
  createDraft(values: PluginDraftInput): Promise<ExtensionView> {
    return api.post<ExtensionView>('/api/v1/extensions/drafts/install', values);
  },
  createGatewayPlugin(values: GatewayPluginForm): Promise<unknown> {
    return api.post('/api/v1/extensions/gateway', {
      id: values.id.trim(),
      name: values.name.trim(),
      description: (values.description ?? '').trim(),
      serverRef: values.serverRef,
      tools: values.tools ?? [],
      trustLevel: values.trustLevel ?? 'community',
    });
  },
};
