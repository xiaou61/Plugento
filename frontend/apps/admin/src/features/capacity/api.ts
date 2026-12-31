import { api } from '@plugento/core';
import type { WorkspaceCapacityView } from './types';

export const capacityApi = {
  status(): Promise<WorkspaceCapacityView> {
    return api.get<WorkspaceCapacityView>('/api/v1/admin/capacity/status');
  },
};
