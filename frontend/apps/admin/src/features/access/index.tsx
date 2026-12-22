import { lazy } from 'react';
import { ApiOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const AccessPage = lazy(() => import('./AccessPage'));

export const accessRoute: AdminFeatureRoute = {
  key: 'access',
  label: '企业接入',
  group: '组织管理',
  icon: <ApiOutlined />,
  title: '企业接入',
  subtitle: '配置企业单点登录（OIDC / 企业微信网页授权）与成员自动开通',
  component: AccessPage,
};
