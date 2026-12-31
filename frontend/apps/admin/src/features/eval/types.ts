export type EvalDatasetView = {
  id: number;
  name: string;
  description: string | null;
  agentProfileId: number;
  caseCount: number;
  createdBy: number;
  createdAt: string;
  updatedAt: string;
};

export type EvalDatasetForm = { name: string; description?: string; agentProfileId: number };

export type EvalCaseView = {
  id: number;
  datasetId: number;
  name: string;
  input: string;
  expected: string;
  matchMode: string;
  expectedTools: string[];
  followUps: string[];
  mockResponses: Record<string, unknown> | null;
};

export type EvalCaseForm = {
  name?: string;
  input: string;
  expected: string;
  matchMode: string;
  expectedTools?: string[];
  followUps?: string[];
  mockResponses?: Record<string, unknown>;
};

export type EvalTrajectoryView = {
  steps: number;
  redundantCalls: number;
  invalidToolErrors: number;
  invalidToolRate: number | null;
  firstSuccessStep: number | null;
  expectedTools: string[];
  actualTools: string[];
  toolSelectionAccuracy: number | null;
  trajectoryPassed: boolean;
};

export type EvalResultView = {
  caseId: number;
  caseName: string;
  input: string;
  expected: string;
  actual: string;
  passed: boolean;
  latencyMs: number;
  errorMessage: string | null;
  trajectory: EvalTrajectoryView | null;
};

export type EvalAnnotationView = {
  id: number;
  sourceType: string;
  sourceId: number;
  runId: number | null;
  title: string;
  input: string | null;
  actual: string | null;
  note: string | null;
  tags: string[];
  status: string;
  assigneeId: number | null;
  createdBy: number;
  createdAt: string;
  updatedAt: string;
};

export type EvalDatasetExportView = {
  dataset: EvalDatasetView;
  cases: EvalCaseView[];
};

export type EvalRunSummary = {
  id: number;
  datasetId: number;
  datasetName: string;
  agentProfileId: number;
  triggeredBy: number;
  status: string;
  totalCases: number;
  passedCases: number;
  avgLatencyMs: number | null;
  p95LatencyMs: number | null;
  avgTtftMs: number | null;
  totalCost: number | null;
  toolAccuracy: number | null;
  avgSteps: number | null;
  redundantCalls: number | null;
  invalidToolRate: number | null;
  avgFirstSuccessStep: number | null;
  errorMessage: string | null;
  createdAt: string;
  startedAt: string | null;
  finishedAt: string | null;
};

export type EvalRunView = EvalRunSummary & { results: EvalResultView[] };

export type EvalOnlineConfig = {
  enabled: boolean;
  sampleRate: number;
  rubric: string;
  updatedBy: number;
  updatedAt: string | null;
};

export type EvalOnlineSampleView = {
  id: number;
  workspaceId: number;
  runId: number;
  sessionId: number;
  agentProfileId: number | null;
  status: string;
  verdict: string | null;
  reason: string | null;
  input: string | null;
  output: string | null;
  promptTokens: number | null;
  completionTokens: number | null;
  annotationId: number | null;
  sampledAt: string;
  judgedAt: string | null;
};

export type EvalOnlineScanResult = { sampled: number; judged: number; flagged: number };

export type EvalExperimentVariant = {
  label: string;
  agentProfileId: number | null;
  systemPrompt: string | null;
  modelProfileId: number | null;
};

export type EvalExperimentView = {
  id: number;
  datasetId: number;
  datasetName: string;
  name: string;
  status: string;
  variantA: EvalExperimentVariant;
  variantB: EvalExperimentVariant;
  runAId: number | null;
  runBId: number | null;
  totalCases: number;
  winsA: number;
  winsB: number;
  ties: number;
  winRateA: number | null;
  winRateB: number | null;
  costA: number | null;
  costB: number | null;
  costDiff: number | null;
  errorMessage: string | null;
  createdBy: number;
  createdAt: string;
  startedAt: string | null;
  finishedAt: string | null;
};
