import { lazy } from 'react';
import { FileTextOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const LogsPage = lazy(() => import('./LogsPage'));

export const logsRoute: AdminFeatureRoute = {
  key: 'logs',
  label: '操作日志',
  group: '运行治理',
  icon: <FileTextOutlined />,
  title: '操作日志',
  subtitle: '统一审计登录与所有写操作',
  component: LogsPage,
};
