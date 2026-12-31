export type AgentIdentityView = {
  id: number;
  workspaceId: number;
  subjectType: 'AGENT' | 'EXTERNAL_TOOL' | string;
  subjectId: number;
  subjectName: string;
  kid: string;
  algorithm: string;
  publicKeyJwk: string;
  status: 'ACTIVE' | 'RETIRED' | 'REVOKED' | string;
  createdAt: string;
  rotatedAt?: string | null;
  retiredAt?: string | null;
  lastUsedAt?: string | null;
};

export type AgentIdentityForm = {
  subjectType: 'AGENT' | 'EXTERNAL_TOOL';
  agentId?: number;
  name?: string;
};

export type AgentAuthPolicyView = {
  id: number;
  workspaceId: number;
  name: string;
  toolPattern: string;
  agentProfileId: number;
  enabled: boolean;
  createdBy: number;
  createdAt: string;
  updatedAt: string;
};

export type AgentAuthPolicyForm = {
  name: string;
  toolPattern: string;
  agentProfileId: number;
  enabled: boolean;
};

export type AgentAuthProposalView = {
  id: number;
  workspaceId: number;
  runId: number;
  sessionId?: number | null;
  stepId: number;
  agentProfileId?: number | null;
  userId?: number | null;
  toolName: string;
  operationSummary: string;
  argumentsHash: string;
  argumentsSummary: string;
  status: string;
  delegationJson: string;
  tokenPrefix?: string | null;
  tokenExpiresAt?: string | null;
  decidedBy?: number | null;
  decidedAt?: string | null;
  consumedAt?: string | null;
  expiresAt: string;
  createdAt: string;
};

export type AgentOption = { id: number; name: string };
