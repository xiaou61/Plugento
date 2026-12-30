import { api, type PageResult } from '@plugento/core';
import type {
  ApiKeyCreated,
  ApiKeyForm,
  ApiKeyView,
  EmbedAppForm,
  EmbedAppView,
  OAuthClientCreated,
  OAuthClientForm,
  OAuthClientView,
} from './types';

export type AgentOption = { id: number; name: string; enabled: boolean };

export function parseOrigins(text?: string): string[] {
  if (!text) return [];
  return text
    .split(/[\n,]+/)
    .map((item) => item.trim())
    .filter(Boolean);
}

function parseScopes(value: unknown): string[] {
  if (Array.isArray(value)) return value.map(String).filter(Boolean);
  return [];
}

export const openPlatformApi = {
  listOAuthClients(): Promise<PageResult<OAuthClientView>> {
    return api.get<PageResult<OAuthClientView>>('/api/v1/admin/oauth-clients?page=1&size=100');
  },
  createOAuthClient(values: OAuthClientForm): Promise<OAuthClientCreated> {
    return api.post<OAuthClientCreated>('/api/v1/admin/oauth-clients', {
      name: values.name.trim(),
      scopes: parseScopes(values.scopes),
    });
  },
  updateOAuthClient(id: number, values: OAuthClientForm): Promise<OAuthClientView> {
    return api.patch<OAuthClientView>(`/api/v1/admin/oauth-clients/${id}`, {
      name: values.name?.trim(),
      scopes: parseScopes(values.scopes),
      enabled: Boolean(values.enabled),
    });
  },
  setOAuthClientEnabled(id: number, enabled: boolean): Promise<OAuthClientView> {
    return api.patch<OAuthClientView>(`/api/v1/admin/oauth-clients/${id}`, { enabled });
  },
  removeOAuthClient(id: number): Promise<void> {
    return api.delete<void>(`/api/v1/admin/oauth-clients/${id}`);
  },

  listApiKeys(): Promise<PageResult<ApiKeyView>> {
    return api.get<PageResult<ApiKeyView>>('/api/v1/admin/api-keys?page=1&size=100');
  },
  createApiKey(values: ApiKeyForm): Promise<ApiKeyCreated> {
    return api.post<ApiKeyCreated>('/api/v1/admin/api-keys', {
      name: values.name.trim(),
      scopes: parseScopes(values.scopes),
      agentProfileId: values.agentProfileId ? Number(values.agentProfileId) : undefined,
      expiresInDays: values.expiresInDays ? Number(values.expiresInDays) : undefined,
    });
  },
  updateApiKey(id: number, values: ApiKeyForm): Promise<ApiKeyView> {
    return api.patch<ApiKeyView>(`/api/v1/admin/api-keys/${id}`, {
      name: values.name?.trim(),
      scopes: parseScopes(values.scopes),
      agentProfileId: values.agentProfileId === undefined ? undefined : Number(values.agentProfileId),
      enabled: Boolean(values.enabled),
    });
  },
  setApiKeyEnabled(id: number, enabled: boolean): Promise<ApiKeyView> {
    return api.patch<ApiKeyView>(`/api/v1/admin/api-keys/${id}`, { enabled });
  },
  removeApiKey(id: number): Promise<void> {
    return api.delete<void>(`/api/v1/admin/api-keys/${id}`);
  },

  listEmbedApps(): Promise<PageResult<EmbedAppView>> {
    return api.get<PageResult<EmbedAppView>>('/api/v1/admin/embed-apps?page=1&size=100');
  },
  createEmbedApp(values: EmbedAppForm): Promise<EmbedAppView> {
    return api.post<EmbedAppView>('/api/v1/admin/embed-apps', {
      name: values.name.trim(),
      agentProfileId: Number(values.agentProfileId),
      title: values.title?.trim() || undefined,
      allowedOrigins: parseOrigins(values.allowedOrigins),
    });
  },
  updateEmbedApp(id: number, values: EmbedAppForm): Promise<EmbedAppView> {
    return api.patch<EmbedAppView>(`/api/v1/admin/embed-apps/${id}`, {
      name: values.name?.trim(),
      agentProfileId: Number(values.agentProfileId),
      title: values.title?.trim(),
      allowedOrigins: parseOrigins(values.allowedOrigins),
      enabled: Boolean(values.enabled),
    });
  },
  setEmbedAppEnabled(id: number, enabled: boolean): Promise<EmbedAppView> {
    return api.patch<EmbedAppView>(`/api/v1/admin/embed-apps/${id}`, { enabled });
  },
  removeEmbedApp(id: number): Promise<void> {
    return api.delete<void>(`/api/v1/admin/embed-apps/${id}`);
  },

  listAgents(): Promise<AgentOption[]> {
    return api.get<PageResult<AgentOption>>('/api/v1/agent-profiles?page=1&size=100').then((result) => result.items);
  },
};
