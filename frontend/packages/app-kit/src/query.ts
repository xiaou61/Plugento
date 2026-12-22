import { QueryClient } from '@tanstack/react-query';

/** 统一的 QueryClient 默认策略：服务端状态短缓存、失败重试一次、后台不自动抢焦刷新。 */
export function createAppQueryClient(): QueryClient {
  return new QueryClient({
    defaultOptions: {
      queries: {
        staleTime: 10_000,
        retry: 1,
        refetchOnWindowFocus: false,
      },
      mutations: {
        retry: 0,
      },
    },
  });
}
