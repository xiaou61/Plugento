export type UsageSummary = {
  requests: number;
  promptTokens: number;
  completionTokens: number;
  cachedTokens: number;
  totalCost: number;
  avgLatencyMs: number;
};

export type UsageRecordView = {
  id: number;
  runId: number | null;
  model: string;
  promptTokens: number;
  completionTokens: number;
  cachedTokens: number;
  costAmount: number | null;
  currency: string | null;
  ttftMs: number | null;
  latencyMs: number;
  createdAt: string;
};
