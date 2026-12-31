export type LatencyPercentiles = {
  samples: number;
  p50: number;
  p95: number;
  p99: number;
  avg: number;
};

export type RunPerf = {
  samples: number;
  successRate: number;
  durationMs: LatencyPercentiles;
  ttftMs: LatencyPercentiles;
  avgPromptTokens: number;
  avgCompletionTokens: number;
  avgCachedTokens: number;
  failureRatePercent: number;
  cacheHitRatePercent: number;
};

export type ModelPerf = {
  model: string;
  requests: number;
  latencyMs: LatencyPercentiles;
  avgTtftMs: number;
  avgPromptTokens: number;
  avgCompletionTokens: number;
  avgCachedTokens: number;
  cacheHitRatePercent: number;
};

export type AgentPerf = {
  agentProfileId: number | null;
  name: string;
  runs: number;
  successRate: number;
  durationMs: LatencyPercentiles;
  avgTtftMs: number;
  avgPromptTokens: number;
  avgCachedTokens: number;
};

export type PerfBreakdown = {
  avgLlmMs: number;
  avgToolMs: number;
  llmSharePercent: number;
  toolSharePercent: number;
  llmSpans: number;
  toolSpans: number;
  traceAvailable: boolean;
};

export type SloThreshold = {
  key: string;
  label: string;
  target: number;
  actual: number;
  unit: string;
  breached: boolean;
};

export type PerformanceOverviewView = {
  windowMinutes: number;
  generatedAt: string;
  runs: RunPerf;
  models: ModelPerf[];
  agents: AgentPerf[];
  breakdown: PerfBreakdown;
  slos: SloThreshold[];
  sloBreached: boolean;
};
