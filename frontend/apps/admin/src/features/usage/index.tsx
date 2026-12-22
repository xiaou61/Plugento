import { lazy } from 'react';
import { BarChartOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const UsagePage = lazy(() => import('./UsagePage'));

export const usageRoute: AdminFeatureRoute = {
  key: 'usage',
  label: '用量统计',
  group: '运行治理',
  icon: <BarChartOutlined />,
  title: '用量统计',
  subtitle: '统计模型调用次数、Token 用量与平均耗时',
  component: UsagePage,
};
