import { api, type PageResult } from '@plugento/core';
import { DEFAULT_PAGE_SIZE } from '@plugento/ui';
import { errorText } from './format';

export type PagedData<T> = { data: T[]; total: number; success: boolean };
export type PagedQueryParams = { current?: number; pageSize?: number } & Record<string, unknown>;

/** ProTable 统一分页请求：调用 `/api/v1` 分页接口并转换成 ProTable 需要的结构。 */
export async function fetchPaged<T>(
  path: string,
  params: PagedQueryParams,
  extraKeys: string[] = [],
  onError?: (message: string) => void,
): Promise<PagedData<T>> {
  const page = params.current ?? 1;
  const size = params.pageSize ?? DEFAULT_PAGE_SIZE;
  const query = new URLSearchParams({ page: String(page), size: String(size) });
  for (const key of extraKeys) {
    const value = params[key];
    if (value !== undefined && value !== null && value !== '') {
      query.set(key, String(value));
    }
  }
  try {
    const result = await api.get<PageResult<T>>(`${path}?${query.toString()}`);
    return { data: result.items, total: result.total, success: true };
  } catch (e) {
    onError?.(errorText(e, '加载失败'));
    return { data: [], total: 0, success: false };
  }
}
