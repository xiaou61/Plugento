import { api } from '@plugento/core';
import type { ObservabilityOverviewView } from './types';

export const observabilityApi = {
  overview(windowMinutes: number): Promise<ObservabilityOverviewView> {
    return api.get<ObservabilityOverviewView>(`/api/v1/admin/observability/overview?window=${windowMinutes}`);
  },
};
