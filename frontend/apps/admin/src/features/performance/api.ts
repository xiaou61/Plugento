import { api } from '@plugento/core';
import type { PerformanceOverviewView } from './types';

export const performanceApi = {
  overview(windowMinutes: number): Promise<PerformanceOverviewView> {
    return api.get<PerformanceOverviewView>(`/api/v1/admin/observability/performance?window=${windowMinutes}`);
  },
};
