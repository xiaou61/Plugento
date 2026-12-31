import type { FileView } from '@plugento/core';

export type UploadedFile = FileView;

export type ToolCard = {
  stepId: number;
  toolName: string;
  argumentsJson: string;
  status: 'running' | 'done' | 'error';
  output?: string;
};

export type PlanEntry = { content: string; priority?: string; status?: string };

export type QueuedMessage = {
  eventId: number;
  runId: number | null;
  content: string;
  senderId?: number | null;
  senderName?: string;
};

export type PendingConfirmation = {
  runId: number;
  stepId: number;
  toolName: string;
  argumentsJson: string;
  /** 高风险双人确认（ADR-0105）：stage=1/2，requiredApprovals=2，firstApproverUserId 为第一位审批人 */
  stage?: number;
  requiredApprovals?: number;
  firstApproverUserId?: number | null;
  /** 按次授权（ADR-0104）：敏感工具调用需确认提案后签发一次性授权令牌。 */
  authorizationRequired?: boolean;
  proposalId?: number;
  operationSummary?: string;
  argumentsSummary?: string;
  argumentsHash?: string;
  expiresAt?: string;
  delegationJson?: string;
};

export type Artifact = { fileId: number; name: string; mimeType?: string; size?: number };

export type Citation = {
  id: number;
  kbId: number;
  documentId: number;
  chunkId: number;
  rankNo: number;
  score: number;
  documentName: string;
  anchor: string;
  snippet: string;
  kbName?: string | null;
  sourceUrl?: string | null;
  stale?: boolean;
};

export type SessionSummaryView = {
  sessionId: number;
  summary: string | null;
  coveredUntilMessageId: number | null;
  updatedAt: string | null;
};

export type MemoryItem = {
  id: number;
  title: string;
  content: string;
  shared: boolean;
  agentProfileId: number | null;
  userId: number | null;
  createdAt: string;
  updatedAt: string;
};

export type MemoryFormValues = { title: string; content: string; shared?: boolean };
