import { createContext, useCallback, useContext, useMemo } from 'react';
import type { ReactNode } from 'react';
import { useQuery } from '@tanstack/react-query';
import { capabilitiesApi, type CapabilitiesView } from '@plugento/core';
import { useAuth } from './auth';

export const CAPABILITIES_QUERY_KEY = ['capabilities'] as const;

export type CapabilitiesContextValue = {
  capabilities: Set<string>;
  view: CapabilitiesView | null;
  loading: boolean;
  hasCapability: (capability: string) => boolean;
  refresh: () => Promise<void>;
};

const CapabilitiesContext = createContext<CapabilitiesContextValue | null>(null);

/** 可选模块能力清单上下文：菜单/路由按能力过滤，设置变更后可调用 refresh() 即时刷新。 */
export function CapabilitiesProvider({ children }: { children: ReactNode }) {
  const { user } = useAuth();
  const query = useQuery({
    queryKey: CAPABILITIES_QUERY_KEY,
    queryFn: capabilitiesApi.get,
    enabled: Boolean(user),
    staleTime: 30_000,
    retry: 1,
  });
  const capabilities = useMemo(() => new Set(query.data?.capabilities ?? []), [query.data]);
  const refresh = useCallback(async () => {
    if (!user) {
      return;
    }
    await query.refetch();
  }, [query, user]);
  const hasCapability = useCallback((capability: string) => capabilities.has(capability), [capabilities]);
  const value = useMemo<CapabilitiesContextValue>(
    () => ({
      capabilities,
      view: query.data ?? null,
      loading: query.isLoading,
      hasCapability,
      refresh,
    }),
    [capabilities, query.data, query.isLoading, hasCapability, refresh],
  );
  return <CapabilitiesContext.Provider value={value}>{children}</CapabilitiesContext.Provider>;
}

export function useCapabilities(): CapabilitiesContextValue {
  const context = useContext(CapabilitiesContext);
  if (!context) {
    throw new Error('useCapabilities 必须在 CapabilitiesProvider 内使用');
  }
  return context;
}
