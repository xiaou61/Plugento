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
