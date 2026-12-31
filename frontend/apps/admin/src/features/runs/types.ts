import type { AuditLogView } from '../../shared/types';

export type RunAdminView = {
  id: number;
  sessionId: number;
  status: string;
  promptTokens: number | null;
  completionTokens: number | null;
  errorMessage: string | null;
  startedAt: string | null;
  finishedAt: string | null;
  /** 该 Run 的用户反馈（UP/DOWN，未反馈为 null） */
  feedback: 'UP' | 'DOWN' | null;
};

export type RunFeedbackSummaryView = {
  up: number;
  down: number;
  total: number;
  upRate: number;
};

export type RunStepView = {
  id: number;
  seq: number;
  type: string;
  toolName: string | null;
  requestJson: string | null;
  responseJson: string | null;
  status: string;
  errorMessage: string | null;
  startedAt: string | null;
  finishedAt: string | null;
};

export type TraceEventView = {
  id: number;
  eventId: string;
  runId: number | null;
  traceId: string;
  spanId: string | null;
  seq: number | null;
  type: string;
  name: string | null;
  status: string | null;
  payloadJson: string | null;
  createdAt: string;
};

export type RunAnomalyView = {
  id: number;
  runId: number;
  sessionId: number;
  agentProfileId: number | null;
  rule: 'FALSE_SUCCESS' | 'MISSING_ENTITY_ARG' | 'COST_DRIFT' | string;
  severity: 'HIGH' | 'WARN' | 'INFO' | string;
  summary: string;
  evidenceJson: string | null;
  detectedAt: string;
  runStatus: string | null;
  promptTokens: number | null;
  completionTokens: number | null;
  startedAt: string | null;
  finishedAt: string | null;
};

export type AnomalyScanResult = { scanned: number; flagged: number };

export type RunTraceView = {
  traceId: string;
  run: RunAdminView;
  steps: RunStepView[];
  events: TraceEventView[];
  auditLogs: AuditLogView[];
  anomalies: RunAnomalyView[];
};
