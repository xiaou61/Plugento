import type { RunAdminView } from '../runs/types';

export type ObservabilitySummary = {
  totalRuns: number;
  completedRuns: number;
  failedRuns: number;
  cancelledRuns: number;
  successRate: number;
  activeRuns: number;
  waitingConfirmation: number;
  avgDurationMs: number;
  p95DurationMs: number;
  promptTokens: number;
  completionTokens: number;
  llmCalls: number;
  llmErrors: number;
  toolCalls: number;
  toolErrors: number;
  p95LlmMs: number;
  p95ToolMs: number;
};

export type ObservabilitySeriesPoint = {
  minute: number;
  completed: number;
  failed: number;
  cancelled: number;
  llmCalls: number;
  llmErrors: number;
  toolCalls: number;
  toolErrors: number;
  promptTokens: number;
  completionTokens: number;
  avgDurationMs: number;
};

export type ObservabilityToolStat = {
  toolName: string;
  calls: number;
  errors: number;
  avgDurationMs: number;
};

export type ObservabilityPipeline = {
  traceEnabled: boolean;
  transport: string;
  samplingEnabled: boolean;
  samplingRate: number;
  enqueued: number;
  dropped: number;
  sampledOut: number;
  written: number;
  failedBatches: number;
  storeAvailable: boolean;
};

export type ObservabilityAgentStat = {
  agentProfileId: number | null;
  name: string;
  runs: number;
  completedRuns: number;
  successRate: number;
  avgPromptTokens: number;
  avgDurationMs: number;
  anomalies: number;
  anomalyRate: number;
};

export type ObservabilityOverviewView = {
  windowMinutes: number;
  generatedAt: string;
  summary: ObservabilitySummary;
  series: ObservabilitySeriesPoint[];
  topTools: ObservabilityToolStat[];
  recentRuns: RunAdminView[];
  pipeline: ObservabilityPipeline;
  byAgent: ObservabilityAgentStat[];
};
