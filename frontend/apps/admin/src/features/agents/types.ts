import type { Agent, AgentAvatarStyle, AgentQuota } from '@plugento/core';

export type AgentProfileView = Agent;

export type AgentForm = {
  name: string;
  description?: string;
  systemPrompt: string;
  icon?: string;
  avatar?: AgentAvatarStyle;
  category?: string;
  skillKeys?: string[];
  pluginKeys?: string[];
  knowledgeBaseKeys?: string[];
  quota?: AgentQuota | null;
  isDefault?: boolean;
  enabled?: boolean;
  runtimeKind?: string;
};
