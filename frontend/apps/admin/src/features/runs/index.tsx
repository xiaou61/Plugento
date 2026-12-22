import { lazy } from 'react';
import { HistoryOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const RunsPage = lazy(() => import('./RunsPage'));

export const runsRoute: AdminFeatureRoute = {
  key: 'runs',
  label: '运行记录',
  group: '运行治理',
  icon: <HistoryOutlined />,
  title: '运行记录',
  subtitle: '查看 Agent 运行记录与步骤时间线',
  component: RunsPage,
};
