import { api } from '@plugento/core';
import type { UsageSummary } from './types';

export const usageApi = {
  summary(): Promise<UsageSummary> {
    return api.get<UsageSummary>('/api/v1/admin/usage/summary');
  },
};
