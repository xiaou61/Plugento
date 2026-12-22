import { lazy } from 'react';
import { ApiOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const SlotsPage = lazy(() => import('./SlotsPage'));

export const slotsRoute: AdminFeatureRoute = {
  key: 'slots',
  label: '槽位绑定',
  group: '能力接入',
  icon: <ApiOutlined />,
  title: '槽位绑定',
  subtitle: '查看平台基础设施与 Agent 运行能力的实现绑定',
  component: SlotsPage,
};
