import { api } from '@plugento/core';
import type { SlotView } from './types';

export const slotsApi = {
  list(): Promise<SlotView[]> {
    return api.get<SlotView[]>('/api/v1/slots');
  },
  bind(slot: string, extensionId: string): Promise<SlotView[]> {
    return api.put<SlotView[]>(`/api/v1/slots/${slot}/binding`, { extensionId });
  },
};
