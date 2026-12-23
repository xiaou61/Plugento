import type { Agent } from '@plugento/core';

export type AgentProfileView = Agent;

export type AgentForm = {
  name: string;
  description?: string;
  systemPrompt: string;
  icon?: string;
  category?: string;
  skillKeys?: string[];
  pluginKeys?: string[];
  knowledgeBaseKeys?: string[];
  tokenQuotaM?: number | null;
  isDefault?: boolean;
  enabled?: boolean;
  runtimeKind?: string;
};
