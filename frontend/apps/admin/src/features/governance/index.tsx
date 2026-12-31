import { lazy } from 'react';
import { SafetyCertificateOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const GovernancePage = lazy(() => import('./GovernancePage'));

export const governanceRoute: AdminFeatureRoute = {
  key: 'governance',
  label: '治理中心',
  group: '运行治理',
  icon: <SafetyCertificateOutlined />,
  title: 'Agent 治理中心',
  subtitle: '统一查看 Agent 负责人、风险等级、自主等级、评审周期、发布版本、关联边界与最近异常；治理检查项一键跳转修复',
  component: GovernancePage,
};
