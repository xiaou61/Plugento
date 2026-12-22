import { lazy } from 'react';
import { TeamOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const MembersPage = lazy(() => import('./MembersPage'));

export const membersRoute: AdminFeatureRoute = {
  key: 'members',
  label: '成员管理',
  group: '组织管理',
  icon: <TeamOutlined />,
  title: '成员管理',
  subtitle: '管理当前工作区的成员与角色',
  component: MembersPage,
};
