import { lazy } from 'react';
import { ClockCircleOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const ScheduledPage = lazy(() => import('./ScheduledPage'));

export const scheduledRoute: AdminFeatureRoute = {
  key: 'scheduled',
  label: '定时任务',
  group: '运行治理',
  icon: <ClockCircleOutlined />,
  title: '定时任务',
  subtitle: '按 cron 表达式定时向会话发起 Run',
  component: ScheduledPage,
};
