export type BackgroundJobView = {
  key: string;
  source: 'job' | 'scheduled' | 'outbound' | 'push' | 'eval' | 'workflow' | string;
  sourceId: number;
  jobType: string;
  name: string;
  status: string;
  attempts: number;
  maxAttempts: number;
  idempotencyKey: string | null;
  lastError: string | null;
  nextRetryAt: string | null;
  startedAt: string | null;
  finishedAt: string | null;
  createdAt: string | null;
  updatedAt: string | null;
  retryable: boolean;
};

export type BackgroundJobSummary = {
  total: number;
  pending: number;
  running: number;
  failed: number;
  dead: number;
  succeeded: number;
  scheduled: number;
};
