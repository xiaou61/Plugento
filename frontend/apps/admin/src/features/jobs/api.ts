import { api } from '@plugento/core';
import type { BackgroundJobSummary, BackgroundJobView } from './types';

export const jobsApi = {
  summary(): Promise<BackgroundJobSummary> {
    return api.get<BackgroundJobSummary>('/api/v1/admin/jobs/summary');
  },
  retry(source: string, sourceId: number): Promise<BackgroundJobView> {
    return api.post<BackgroundJobView>(`/api/v1/admin/jobs/${encodeURIComponent(source)}/${sourceId}/retry`, {});
  },
};
