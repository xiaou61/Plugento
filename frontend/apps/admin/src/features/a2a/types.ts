export type A2aSkillView = {
  id: string;
  name: string;
  description: string;
  tags: string[];
  examples: string[];
};

export type RemoteAgentView = {
  id: number;
  name: string;
  description: string;
  agentCardUrl: string;
  endpointUrl: string;
  protocolBinding: string;
  protocolVersion: string;
  tenant: string | null;
  trustLevel: string;
  authType: string;
  authHeaderName: string | null;
  hasCredential: boolean;
  enabled: boolean;
  cardSigned: boolean;
  signatureVerified: boolean;
  skills: A2aSkillView[];
  lastError: string | null;
  lastCheckedAt: string | null;
  createdAt: string;
  updatedAt: string;
};

export type RemoteAgentForm = {
  name?: string;
  agentCardUrl: string;
  trustLevel: string;
  authType: string;
  authToken?: string;
  authHeaderName?: string;
  enabled: boolean;
};

export type ExposedTargetView = {
  targetKey: string;
  targetType: string;
  targetId: number;
  name: string;
  description: string;
  isDefault: boolean;
  agentCardPath: string;
};

export type A2aTaskSummaryView = {
  taskId: string;
  contextId: string;
  targetKey: string;
  targetType: string;
  targetId: number;
  state: string;
  errorMessage: string | null;
  runId: number | null;
  workflowRunId: number | null;
  sessionId: number | null;
  createdBy: number;
  createdAt: string;
  updatedAt: string;
};
