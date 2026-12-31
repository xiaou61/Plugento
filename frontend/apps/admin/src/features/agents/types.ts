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
  /** 引用的提示词模板 ID；0=改回自定义提示词（后端哨兵值） */
  promptTemplateId?: number | null;
  promptVersionNo?: number | null;
  promptVariables?: Record<string, string>;
};

export type AgentVersionView = {
  versionNo: number;
  changeNote?: string | null;
  createdBy?: number | null;
  createdAt: string;
  published: boolean;
  canary: boolean;
};

export type AgentVersionDetail = {
  versionNo: number;
  snapshotJson: string;
  changeNote?: string | null;
  createdBy?: number | null;
  createdAt: string;
};

export type AgentVersionDiffItem = {
  field: string;
  fromValue: string | null;
  toValue: string | null;
};

export type AgentVersionDiff = {
  fromVersionNo: number;
  toVersionNo: number;
  changes: AgentVersionDiffItem[];
};

export type AgentReleaseView = {
  agentId: number;
  publishedVersionNo?: number | null;
  latestVersionNo: number;
  canaryVersionNo?: number | null;
  canaryPercent: number;
};

export type EvalDatasetOption = {
  id: number;
  name: string;
  agentProfileId: number;
};
