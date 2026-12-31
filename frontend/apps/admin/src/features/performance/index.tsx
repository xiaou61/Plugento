import { lazy } from 'react';
import { ThunderboltOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const PerformancePage = lazy(() => import('./PerformancePage'));

export const performanceRoute: AdminFeatureRoute = {
  key: 'performance',
  label: '性能与 SLO',
  group: '运行治理',
  icon: <ThunderboltOutlined />,
  title: '性能与 SLO 面板',
  subtitle: 'Run / 模型 / Agent 的 p50/p95/p99、TTFT、缓存命中、LLM/工具耗时分解与 SLO 判定',
  component: PerformancePage,
  capability: 'observability',
};
