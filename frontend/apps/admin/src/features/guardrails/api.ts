import { api } from '@plugento/core';
import type { GuardrailPolicyForm, GuardrailPolicyView } from './types';

export const guardrailsApi = {
  create(input: GuardrailPolicyForm): Promise<GuardrailPolicyView> {
    return api.post<GuardrailPolicyView>('/api/v1/admin/guardrails/policies', input);
  },
  update(id: number, input: GuardrailPolicyForm): Promise<GuardrailPolicyView> {
    return api.put<GuardrailPolicyView>(`/api/v1/admin/guardrails/policies/${id}`, input);
  },
  remove(id: number): Promise<void> {
    return api.delete<void>(`/api/v1/admin/guardrails/policies/${id}`);
  },
};
