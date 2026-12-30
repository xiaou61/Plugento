import { lazy } from 'react';
import { LockOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const AclPage = lazy(() => import('./AclPage'));

export const aclRoute: AdminFeatureRoute = {
  key: 'acl',
  label: '权限治理',
  group: '组织管理',
  icon: <LockOutlined />,
  title: '权限治理',
  subtitle: '通用 ACL 条目查看、授予/撤销与有效权限判定（用户 / 角色 / 组织单元）',
  component: AclPage,
};
