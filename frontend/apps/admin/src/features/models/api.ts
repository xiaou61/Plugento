import { api } from '@plugento/core';
import type { LlmForm } from './types';

export const modelsApi = {
  create(input: LlmForm): Promise<unknown> {
    return api.post('/api/v1/llm-profiles', { ...input, apiKey: input.apiKey ?? '' });
  },
  remove(id: number): Promise<void> {
    return api.delete<void>(`/api/v1/llm-profiles/${id}`);
  },
  fetchModels(baseUrl: string, apiKey: string): Promise<string[]> {
    return api.post<string[]>('/api/v1/llm-profiles/models', { baseUrl, apiKey });
  },
};
