import { lazy } from 'react';
import { TeamOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const OrgPage = lazy(() => import('./OrgPage'));

export const orgRoute: AdminFeatureRoute = {
  key: 'org',
  label: '组织治理',
  group: '组织管理',
  icon: <TeamOutlined />,
  title: '组织治理',
  subtitle: '组织单元与 SCIM 2.0 入站同步、组织级策略模板',
  capability: 'org',
  component: OrgPage,
};
