import { api } from '@plugento/core';
import type {
  ImChannelForm,
  ImChannelView,
  SsoProviderForm,
  SsoProviderView,
  WeComChannelForm,
  WeComChannelView,
} from './types';

export function buildSsoProviderBody(values: SsoProviderForm) {
  const config: Record<string, unknown> =
    values.kind === 'wecom'
      ? {
          corpId: values.corpId,
          agentId: values.agentId,
          apiBase: values.apiBase || undefined,
          authorizeEndpoint: values.authorizeEndpoint || undefined,
          allowedDomains: values.allowedDomains || undefined,
          autoProvision: values.autoProvision !== false,
        }
      : {
          issuer: values.issuer,
          clientId: values.clientId,
          scopes: values.scopes || 'openid profile email',
          allowedDomains: values.allowedDomains || undefined,
          autoProvision: values.autoProvision !== false,
        };
  return {
    key: values.key,
    kind: values.kind,
    name: values.name,
    enabled: values.enabled !== false,
    config,
    secret: values.secret || undefined,
  };
}

function buildImChannelBody(values: ImChannelForm) {
  return {
    channelType: values.channelType,
    channelKey: values.channelKey,
    name: values.name,
    defaultAgentProfileId: values.defaultAgentProfileId ? Number(values.defaultAgentProfileId) : undefined,
    enabled: values.enabled !== false,
    appId: values.appId || undefined,
    apiBaseUrl: values.apiBaseUrl || undefined,
    signingSecret: values.signingSecret || undefined,
    appSecret: values.appSecret || undefined,
    verificationToken: values.verificationToken || undefined,
    encryptKey: values.encryptKey || undefined,
  };
}

export const accessApi = {
  listProviders(): Promise<SsoProviderView[]> {
    return api.get<SsoProviderView[]>('/api/v1/admin/sso-providers');
  },
  listWecomChannels(): Promise<WeComChannelView[]> {
    return api.get<WeComChannelView[]>('/api/v1/admin/wecom-channels');
  },
  createProvider(values: SsoProviderForm): Promise<unknown> {
    return api.post('/api/v1/admin/sso-providers', buildSsoProviderBody(values));
  },
  updateProvider(id: number, values: SsoProviderForm): Promise<unknown> {
    return api.patch(`/api/v1/admin/sso-providers/${id}`, buildSsoProviderBody(values));
  },
  removeProvider(id: number): Promise<void> {
    return api.delete<void>(`/api/v1/admin/sso-providers/${id}`);
  },
  createWecomChannel(values: WeComChannelForm): Promise<unknown> {
    return api.post('/api/v1/admin/wecom-channels', {
      channelKey: values.channelKey,
      name: values.name,
      providerId: Number(values.providerId),
      defaultAgentProfileId: values.defaultAgentProfileId ? Number(values.defaultAgentProfileId) : undefined,
      enabled: values.enabled !== false,
      callbackToken: values.callbackToken || undefined,
      encodingAesKey: values.encodingAesKey || undefined,
    });
  },
  updateWecomChannel(id: number, values: WeComChannelForm): Promise<unknown> {
    return api.patch(`/api/v1/admin/wecom-channels/${id}`, {
      channelKey: values.channelKey,
      name: values.name,
      providerId: Number(values.providerId),
      defaultAgentProfileId: values.defaultAgentProfileId ? Number(values.defaultAgentProfileId) : undefined,
      enabled: values.enabled !== false,
      callbackToken: values.callbackToken || undefined,
      encodingAesKey: values.encodingAesKey || undefined,
    });
  },
  removeWecomChannel(id: number): Promise<void> {
    return api.delete<void>(`/api/v1/admin/wecom-channels/${id}`);
  },
  listImChannels(): Promise<ImChannelView[]> {
    return api.get<ImChannelView[]>('/api/v1/admin/im-channels');
  },
  createImChannel(values: ImChannelForm): Promise<unknown> {
    return api.post('/api/v1/admin/im-channels', buildImChannelBody(values));
  },
  updateImChannel(id: number, values: ImChannelForm): Promise<unknown> {
    return api.patch(`/api/v1/admin/im-channels/${id}`, buildImChannelBody(values));
  },
  removeImChannel(id: number): Promise<void> {
    return api.delete<void>(`/api/v1/admin/im-channels/${id}`);
  },
};
