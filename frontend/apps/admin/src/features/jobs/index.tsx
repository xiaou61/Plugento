import { lazy } from 'react';
import { HistoryOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const JobCenterPage = lazy(() => import('./JobCenterPage'));

export const jobsRoute: AdminFeatureRoute = {
  key: 'jobs',
  label: '任务中心',
  group: '运行治理',
  icon: <HistoryOutlined />,
  title: '后台任务中心',
  subtitle: '统一查看定时任务、出站 Webhook、推送投递、评测与工作流运行，支持失败重试与死信处理',
  component: JobCenterPage,
};
