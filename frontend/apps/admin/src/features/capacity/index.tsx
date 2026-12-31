import { lazy } from 'react';
import { DeploymentUnitOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const CapacityPage = lazy(() => import('./CapacityPage'));

export const capacityRoute: AdminFeatureRoute = {
  key: 'capacity',
  label: '容量与背压',
  group: '运行治理',
  icon: <DeploymentUnitOutlined />,
  title: '工作区容量与背压',
  subtitle: '单工作区并发/排队上限、饱和状态与多实例锁状态；阈值在「系统设置 · 容量与背压」调整',
  component: CapacityPage,
};
