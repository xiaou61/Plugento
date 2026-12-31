import { lazy } from 'react';
import { CheckOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const EvalPage = lazy(() => import('./EvalPage'));

export const evalRoute: AdminFeatureRoute = {
  key: 'eval',
  label: '评测中心',
  group: '运行治理',
  icon: <CheckOutlined />,
  title: 'Agent 评测中心',
  subtitle: '评测集与用例管理、轨迹指标、模拟用户/环境、在线抽样评测与 A/B 实验',
  capability: 'eval',
  component: EvalPage,
};
