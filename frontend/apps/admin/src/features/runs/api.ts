import { api } from '@plugento/core';
import type { RunTraceView } from './types';

export const runsApi = {
  trace(runId: number): Promise<RunTraceView> {
    return api.get<RunTraceView>(`/api/v1/admin/runs/${runId}/trace`);
  },
};
