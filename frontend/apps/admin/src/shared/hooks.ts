import { useOutletContext } from 'react-router-dom';

export type AdminOutletContext = { refreshToken: number };

/** 布局顶栏「刷新」按钮递增的令牌；列表/查询把它作为 params 或依赖可触发重新加载。 */
export function useAdminRefreshToken(): number {
  const context = useOutletContext<AdminOutletContext>();
  return context?.refreshToken ?? 0;
}
