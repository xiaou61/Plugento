import { api } from '@plugento/core';
import type { PushDeliveryView, ScheduledTaskForm } from './types';

export const scheduledTasksApi = {
  create(input: ScheduledTaskForm): Promise<unknown> {
    return api.post('/api/v1/admin/scheduled-tasks', { ...input, sessionId: Number(input.sessionId) });
  },
  update(id: number, input: ScheduledTaskForm): Promise<unknown> {
    return api.patch(`/api/v1/admin/scheduled-tasks/${id}`, {
      ...input,
      sessionId: Number(input.sessionId),
    });
  },
  setEnabled(id: number, enabled: boolean): Promise<unknown> {
    return api.patch(`/api/v1/admin/scheduled-tasks/${id}`, { enabled });
  },
  remove(id: number): Promise<void> {
    return api.delete<void>(`/api/v1/admin/scheduled-tasks/${id}`);
  },
};

export const pushDeliveriesApi = {
  retry(id: number): Promise<PushDeliveryView> {
    return api.post<PushDeliveryView>(`/api/v1/admin/push-deliveries/${id}/retry`, {});
  },
};
