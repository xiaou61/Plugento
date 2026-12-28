import { lazy } from 'react';
import { BarChartOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const ObservabilityPage = lazy(() => import('./ObservabilityPage'));

export const observabilityRoute: AdminFeatureRoute = {
  key: 'observability',
  label: '监控大盘',
  group: '运行治理',
  icon: <BarChartOutlined />,
  title: '实时监控大盘',
  subtitle: 'Agent 运行、模型与工具调用的实时指标与追踪管线状态',
  capability: 'observability',
  component: ObservabilityPage,
};
