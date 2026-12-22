export type SsoProviderView = {
  id: number;
  key: string;
  kind: string;
  name: string;
  enabled: boolean;
  config: Record<string, unknown>;
  hasSecret: boolean;
  createdAt: string;
  updatedAt: string;
};

export type SsoProviderForm = {
  key?: string;
  kind: string;
  name: string;
  enabled?: boolean;
  issuer?: string;
  clientId?: string;
  scopes?: string;
  allowedDomains?: string;
  corpId?: string;
  agentId?: string;
  apiBase?: string;
  authorizeEndpoint?: string;
  secret?: string;
  autoProvision?: boolean;
};

export type WeComChannelView = {
  id: number;
  channelKey: string;
  name: string;
  providerId: number;
  defaultAgentProfileId: number | null;
  enabled: boolean;
  hasCallbackToken: boolean;
  hasEncodingAesKey: boolean;
  createdAt: string;
  updatedAt: string;
};

export type WeComChannelForm = {
  channelKey?: string;
  name: string;
  providerId: number;
  defaultAgentProfileId?: number;
  enabled?: boolean;
  callbackToken?: string;
  encodingAesKey?: string;
};
