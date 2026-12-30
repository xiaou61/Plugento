export type ScheduledTaskView = {
  id: number;
  sessionId: number;
  name: string;
  cronExpression: string;
  prompt: string;
  enabled: boolean;
  createdBy: number;
  lastRunAt: string | null;
  lastError: string | null;
  nextRunAt: string | null;
  createdAt: string;
  updatedAt: string;
  promptTemplateId?: number | null;
  promptVersionNo?: number | null;
  promptVariables?: Record<string, string>;
  pushChannelType?: string | null;
  pushChannelKey?: string | null;
  pushTarget?: string | null;
};

export type PushDeliveryView = {
  id: number;
  workspaceId: number;
  sourceType: string;
  sourceId: number | null;
  channelType: string;
  channelKey: string;
  target: string;
  content: string;
  status: 'PENDING' | 'SUCCESS' | 'FAILED' | string;
  attempts: number;
  lastError: string | null;
  createdAt: string;
  updatedAt: string;
};

export type ScheduledTaskForm = {
  name: string;
  sessionId: number;
  cronExpression: string;
  prompt?: string;
  enabled?: boolean;
  promptTemplateId?: number | null;
  promptVersionNo?: number | null;
  promptVariables?: Record<string, string>;
  pushChannelType?: string | null;
  pushChannelKey?: string | null;
  pushTarget?: string | null;
};
