import { api } from '@plugento/core';
import type { AnomalyScanResult, RunAnomalyView, RunFeedbackSummaryView, RunTraceView } from './types';

export const runsApi = {
  trace(runId: number): Promise<RunTraceView> {
    return api.get<RunTraceView>(`/api/v1/admin/runs/${runId}/trace`);
  },
  feedbackSummary(): Promise<RunFeedbackSummaryView> {
    return api.get<RunFeedbackSummaryView>('/api/v1/admin/runs/feedback-summary');
  },
  anomaliesByRunIds(runIds: number[]): Promise<RunAnomalyView[]> {
    if (runIds.length === 0) return Promise.resolve([]);
    const query = new URLSearchParams({ runIds: runIds.join(','), page: '1', size: '100' });
    return api
      .get<{ items: RunAnomalyView[] }>(`/api/v1/admin/observability/anomalies?${query.toString()}`)
      .then((page) => page.items ?? []);
  },
  scanAnomalies(sinceMinutes = 60): Promise<AnomalyScanResult> {
    return api.post<AnomalyScanResult>(`/api/v1/admin/observability/anomalies/scan?sinceMinutes=${sinceMinutes}`, {});
  },
};
