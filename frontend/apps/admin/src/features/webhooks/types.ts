export type WebhookTriggerView = {
  id: number;
  name: string;
  tokenPrefix: string;
  sessionId: number;
  prompt: string;
  rateLimitPerMinute: number | null;
  enabled: boolean;
  createdBy: number;
  lastTriggeredAt: string | null;
  lastError: string | null;
  createdAt: string;
  updatedAt: string;
  promptTemplateId?: number | null;
  promptVersionNo?: number | null;
  promptVariables?: Record<string, string>;
};

export type WebhookTriggerForm = {
  name: string;
  sessionId: number;
  prompt?: string;
  promptTemplateId?: number | null;
  promptVersionNo?: number | null;
  promptVariables?: Record<string, string>;
  rateLimitPerMinute?: number | null;
  usePlatformRateLimit?: boolean;
  enabled?: boolean;
};

export type WebhookTriggerCreateResult = { trigger: WebhookTriggerView; token: string };
