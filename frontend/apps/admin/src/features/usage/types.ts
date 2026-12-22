export type UsageSummary = {
  requests: number;
  promptTokens: number;
  completionTokens: number;
  avgLatencyMs: number;
};

export type UsageRecordView = {
  id: number;
  runId: number | null;
  model: string;
  promptTokens: number;
  completionTokens: number;
  latencyMs: number;
  createdAt: string;
};
