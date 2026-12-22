import { api } from '@plugento/core';
import type { WebhookTriggerCreateResult, WebhookTriggerForm } from './types';

function payload(values: WebhookTriggerForm) {
  const rateLimitPerMinute =
    values.rateLimitPerMinute == null || values.rateLimitPerMinute === undefined
      ? null
      : Number(values.rateLimitPerMinute);
  return {
    ...values,
    sessionId: Number(values.sessionId),
    rateLimitPerMinute,
    usePlatformRateLimit: rateLimitPerMinute == null,
  };
}

export const webhooksApi = {
  create(values: WebhookTriggerForm): Promise<WebhookTriggerCreateResult> {
    return api.post<WebhookTriggerCreateResult>('/api/v1/admin/webhook-triggers', payload(values));
  },
  update(id: number, values: WebhookTriggerForm): Promise<unknown> {
    return api.patch(`/api/v1/admin/webhook-triggers/${id}`, payload(values));
  },
  setEnabled(id: number, enabled: boolean): Promise<unknown> {
    return api.patch(`/api/v1/admin/webhook-triggers/${id}`, { enabled });
  },
  remove(id: number): Promise<void> {
    return api.delete<void>(`/api/v1/admin/webhook-triggers/${id}`);
  },
};
