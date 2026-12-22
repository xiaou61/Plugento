import { api } from '@plugento/core';
import type { MemberForm } from './types';

export const membersApi = {
  create(input: MemberForm): Promise<unknown> {
    return api.post('/api/v1/members', input);
  },
  remove(id: number): Promise<void> {
    return api.delete<void>(`/api/v1/members/${id}`);
  },
};
