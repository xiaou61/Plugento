import { apiRequest, type NotificationView, type PageResult } from '@plugento/core';

export const notificationsApi = {
  list(token: string): Promise<PageResult<NotificationView>> {
    return apiRequest<PageResult<NotificationView>>('/api/v1/notifications?page=1&size=20', token);
  },
  unreadCount(token: string): Promise<{ count: number }> {
    return apiRequest<{ count: number }>('/api/v1/notifications/unread-count', token);
  },
  markRead(token: string, id: number): Promise<void> {
    return apiRequest<void>(`/api/v1/notifications/${id}/read`, token, { method: 'POST' });
  },
  markAllRead(token: string): Promise<void> {
    return apiRequest<void>('/api/v1/notifications/read-all', token, { method: 'POST' });
  },
};
