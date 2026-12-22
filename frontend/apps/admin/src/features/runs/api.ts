import { api } from '@plugento/core';
import type { RunFeedbackSummaryView, RunTraceView } from './types';

export const runsApi = {
  trace(runId: number): Promise<RunTraceView> {
    return api.get<RunTraceView>(`/api/v1/admin/runs/${runId}/trace`);
  },
  feedbackSummary(): Promise<RunFeedbackSummaryView> {
    return api.get<RunFeedbackSummaryView>('/api/v1/admin/runs/feedback-summary');
  },
};
