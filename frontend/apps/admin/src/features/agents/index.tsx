import { lazy } from 'react';
import { RobotOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const AgentsPage = lazy(() => import('./AgentsPage'));

export const agentsRoute: AdminFeatureRoute = {
  key: 'agents',
  label: 'Agent 市场',
  group: '智能体',
  icon: <RobotOutlined />,
  title: 'Agent 市场',
  subtitle: '管理多 Agent：每个 Agent 可组合多个技能并绑定到会话',
  component: AgentsPage,
};
