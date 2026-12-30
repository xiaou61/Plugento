export type WorkflowStepType = 'agent' | 'approval' | 'condition';

export type WorkflowStep = {
  index?: number;
  name: string;
  type: WorkflowStepType;
  agentProfileId: number | null;
  prompt: string;
  condition?: string | null;
  trueStep?: number | null;
  falseStep?: number | null;
  approvalMode?: 'ANY' | 'ALL' | null;
  approverUserIds?: number[] | null;
  timeoutMinutes?: number | null;
  timeoutSeconds?: number | null;
  maxRetries?: number | null;
};

export type WorkflowView = {
  id: number;
  name: string;
  description: string;
  steps: WorkflowStep[];
  enabled: boolean;
  createdBy: number;
  createdAt: string;
  updatedAt: string;
};

export type WorkflowForm = {
  name: string;
  description?: string;
  steps: Array<{
    name: string;
    type: WorkflowStepType;
    agentProfileId?: number | null;
    prompt?: string;
    condition?: string | null;
    trueStep?: number | null;
    falseStep?: number | null;
    approvalMode?: 'ANY' | 'ALL' | null;
    approverUserIds?: number[] | null;
    timeoutMinutes?: number | null;
    timeoutSeconds?: number | null;
    maxRetries?: number | null;
  }>;
  enabled?: boolean;
};

export type WorkflowRunStep = {
  index: number;
  name: string;
  type: WorkflowStepType;
  agentProfileId: number | null;
  prompt: string;
  condition: string | null;
  trueStep: number | null;
  falseStep: number | null;
  status: string;
  sessionId: number | null;
  childRunId: number | null;
  output: string | null;
  errorMessage: string | null;
  startedAt: string | null;
  finishedAt: string | null;
  approval?: WorkflowApprovalState | null;
  timeoutSeconds?: number | null;
  maxRetries?: number | null;
};

export type WorkflowApprovalRecord = {
  userId: number;
  action: 'APPROVE' | 'REJECT' | 'TRANSFER' | 'TIMEOUT_REJECT' | string;
  toUserId: number | null;
  comment: string | null;
  at: string | null;
};

export type WorkflowApprovalState = {
  mode: 'ANY' | 'ALL' | string;
  approverUserIds: number[];
  timeoutMinutes: number | null;
  pendingApproverUserIds: number[];
  approvedUserIds: number[];
  records: WorkflowApprovalRecord[];
};

export type WorkflowRunView = {
  id: number;
  workflowId: number;
  workflowName: string;
  triggeredBy: number;
  sourceSessionId?: number | null;
  input: string;
  status: string;
  currentStepIndex: number;
  errorMessage: string | null;
  createdAt: string;
  updatedAt: string;
  finishedAt: string | null;
  steps: WorkflowRunStep[];
};
