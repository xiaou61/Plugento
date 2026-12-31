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
};

export type EvalCaseForm = { name?: string; input: string; expected: string; matchMode: string };

export type EvalResultView = {
  caseId: number;
  caseName: string;
  input: string;
  expected: string;
  actual: string;
  passed: boolean;
  latencyMs: number;
  errorMessage: string | null;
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

export type EvalRunView = {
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
  errorMessage: string | null;
  createdAt: string;
  startedAt: string | null;
  finishedAt: string | null;
  results: EvalResultView[];
};

export type EvalRunSummary = Omit<EvalRunView, 'results'>;
