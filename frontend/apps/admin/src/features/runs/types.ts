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

export type RunTraceView = {
  traceId: string;
  run: RunAdminView;
  steps: RunStepView[];
  events: TraceEventView[];
  auditLogs: AuditLogView[];
};
