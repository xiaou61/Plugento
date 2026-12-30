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

export type ImChannelView = {
  id: number;
  channelType: 'dingtalk' | 'feishu';
  channelKey: string;
  name: string;
  defaultAgentProfileId: number | null;
  enabled: boolean;
  appId: string;
  apiBaseUrl: string;
  hasSecret: boolean;
  createdAt: string;
  updatedAt: string;
};

export type ImChannelForm = {
  channelType: 'dingtalk' | 'feishu';
  channelKey?: string;
  name: string;
  defaultAgentProfileId?: number;
  enabled?: boolean;
  appId?: string;
  apiBaseUrl?: string;
  signingSecret?: string;
  appSecret?: string;
  verificationToken?: string;
  encryptKey?: string;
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

export type OAuthClientView = {
  id: number;
  name: string;
  clientId: string;
  secretPrefix: string;
  scopes: string[];
  enabled: boolean;
  lastUsedAt: string | null;
  createdAt: string;
  updatedAt: string;
};

export type OAuthClientCreated = {
  client: OAuthClientView;
  clientSecret: string;
};

export type ApiKeyView = {
  id: number;
  name: string;
  keyPrefix: string;
  agentProfileId: number | null;
  scopes: string[];
  enabled: boolean;
  lastUsedAt: string | null;
  expiresAt: string | null;
  createdAt: string;
  updatedAt: string;
};

export type ApiKeyCreated = {
  key: ApiKeyView;
  apiKey: string;
};

export type EmbedAppView = {
  id: number;
  name: string;
  publicKey: string;
  agentProfileId: number;
  title: string;
  allowedOrigins: string[];
  enabled: boolean;
  createdAt: string;
  updatedAt: string;
};

export type OAuthClientForm = {
  name: string;
  scopes: string[];
  enabled?: boolean;
};

export type ApiKeyForm = {
  name: string;
  scopes: string[];
  agentProfileId?: number;
  expiresInDays?: number;
  enabled?: boolean;
};

export type EmbedAppForm = {
  name: string;
  agentProfileId: number;
  title?: string;
  allowedOrigins?: string;
  enabled?: boolean;
};
