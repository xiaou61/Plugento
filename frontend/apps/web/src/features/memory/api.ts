import { apiRequest } from '@plugento/core';
import type { MemoryFormValues, MemoryItem } from '../../shared/types';

export const memoryApi = {
  list(token: string): Promise<MemoryItem[]> {
    return apiRequest<MemoryItem[]>('/api/v1/memory', token);
  },
  create(token: string, userRole: string | undefined, values: MemoryFormValues): Promise<unknown> {
    return apiRequest('/api/v1/memory', token, {
      method: 'POST',
      body: JSON.stringify({
        title: values.title,
        content: values.content,
        shared: userRole === 'ADMIN' ? Boolean(values.shared) : false,
      }),
    });
  },
  remove(token: string, id: number): Promise<void> {
    return apiRequest<void>(`/api/v1/memory/${id}`, token, { method: 'DELETE' });
  },
};
