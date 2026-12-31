export type WorkflowStepType = 'agent' | 'a2a' | 'approval' | 'condition' | 'parallel' | 'subflow';

export type OnErrorMode = 'fail' | 'continue';

export type ParallelSubStep = {
  name: string;
  agentProfileId: number | null;
  prompt: string;
};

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
  subSteps?: ParallelSubStep[] | null;
  onError?: OnErrorMode | null;
  subWorkflowId?: number | null;
  inputTemplate?: string | null;
  remoteAgentId?: number | null;
};

export type WorkflowFormStep = Omit<WorkflowStep, 'index'>;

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
  steps: WorkflowFormStep[];
  enabled?: boolean;
};

export type WorkflowTemplate = {
  key: string;
  name: string;
  description: string;
  steps: WorkflowFormStep[];
};

export type WorkflowVersion = {
  versionNo: number;
  name: string;
  description: string;
  steps: WorkflowStep[];
  enabled: boolean;
  createdBy: number;
  createdAt: string;
};

export type DryRunStep = {
  index: number;
  name: string;
  type: WorkflowStepType;
  renderedPrompt: string | null;
  condition: string | null;
  note: string;
};

export type DryRunView = {
  workflowId: number;
  workflowName: string;
  input: string;
  steps: DryRunStep[];
};

export type RunSubStep = {
  name: string;
  agentProfileId: number | null;
  prompt: string;
  status: string;
  sessionId: number | null;
  childRunId: number | null;
  output: string | null;
  errorMessage: string | null;
  startedAt: string | null;
  finishedAt: string | null;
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
  subSteps?: RunSubStep[] | null;
  subWorkflowId?: number | null;
  inputTemplate?: string | null;
  remoteAgentId?: number | null;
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
  parentRunId?: number | null;
  input: string;
  status: string;
  currentStepIndex: number;
  errorMessage: string | null;
  createdAt: string;
  updatedAt: string;
  finishedAt: string | null;
  steps: WorkflowRunStep[];
};
