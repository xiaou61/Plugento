import { lazy } from 'react';
import { CheckOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const EvalPage = lazy(() => import('./EvalPage'));

export const evalRoute: AdminFeatureRoute = {
  key: 'eval',
  label: '评测中心',
  group: '运行治理',
  icon: <CheckOutlined />,
  title: 'Agent 评测中心',
  subtitle: '评测集与用例管理、逐用例发起真实 Run 回归并统计通过率与平均耗时',
  capability: 'eval',
  component: EvalPage,
};
