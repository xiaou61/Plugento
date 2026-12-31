import { lazy } from 'react';
import { LockOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const GuardrailPage = lazy(() => import('./GuardrailPage'));

export const guardrailsRoute: AdminFeatureRoute = {
  key: 'guardrails',
  label: '安全护栏',
  group: '运行治理',
  icon: <LockOutlined />,
  title: '安全护栏与 DLP',
  subtitle: '输入 / 模型输出 / 工具输出的关键词与正则策略，支持拦截与脱敏；总开关与 PII 脱敏在系统设置 guardrails 分组',
  component: GuardrailPage,
};
