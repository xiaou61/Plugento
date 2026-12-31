import { api } from '@plugento/core';
import type { RegistrySearchResult } from './types';

export const mcpRegistryApi = {
  search(q: string, limit: number, cursor?: string | null): Promise<RegistrySearchResult> {
    const params = new URLSearchParams({ q, limit: String(limit) });
    if (cursor) {
      params.set('cursor', cursor);
    }
    return api.get<RegistrySearchResult>(`/api/v1/admin/mcp-registry/search?${params.toString()}`);
  },
  serverCard(): Promise<Record<string, unknown>> {
    return api.get<Record<string, unknown>>('/api/v1/admin/mcp-registry/server-card');
  },
};
