export type LlmProfileView = {
  id: number;
  name: string;
  providerKind: string;
  baseUrl: string;
  model: string;
  contextWindow: number;
  isDefault: boolean;
  enabled: boolean;
  hasApiKey: boolean;
};

export type LlmForm = {
  name: string;
  baseUrl: string;
  model: string;
  contextWindow?: number;
  apiKey?: string;
  isDefault?: boolean;
};
