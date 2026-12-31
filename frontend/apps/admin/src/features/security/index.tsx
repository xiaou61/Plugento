import { lazy } from 'react';
import { LockOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const SecurityCenterPage = lazy(() => import('./SecurityCenterPage'));

export const securityRoute: AdminFeatureRoute = {
  key: 'security',
  label: '安全事件中心',
  group: '运行治理',
  icon: <LockOutlined />,
  title: 'Agentic 安全事件中心',
  subtitle:
    'OWASP Agentic Top 10（ASI01–ASI10）事件聚合、工具指纹 rug-pull 复核、共享记忆复核与红队评测集；开关默认关闭，在系统设置「Agentic 安全 2.0」启用',
  component: SecurityCenterPage,
};
