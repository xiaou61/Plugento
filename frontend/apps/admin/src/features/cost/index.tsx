import { lazy } from 'react';
import { RobotOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const CostPage = lazy(() => import('./CostPage'));

export const costRoute: AdminFeatureRoute = {
  key: 'cost',
  label: '成本与配额',
  group: '运行治理',
  icon: <RobotOutlined />,
  title: '成本与配额治理',
  subtitle: '模型单价、Token 成本归因（模型/Agent/用户）与日/月成本预算硬停',
  component: CostPage,
};
