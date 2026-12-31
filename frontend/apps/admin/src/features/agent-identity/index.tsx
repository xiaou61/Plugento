import { lazy } from 'react';
import { KeyOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const AgentIdentityPage = lazy(() => import('./AgentIdentityPage'));

export const agentIdentityRoute: AdminFeatureRoute = {
  key: 'agent-identity',
  label: 'Agent 身份',
  group: '运行治理',
  icon: <KeyOutlined />,
  title: 'Agent 身份与按次授权',
  subtitle:
    'Agent 工作负载密钥（ES256 / JWKS 发布 / 轮换与撤销）、按次授权策略与提案记录、委托链（人 → 会话 → Agent → 工具）；总开关在系统设置「Agent 身份与按次授权」分组（默认关闭）',
  component: AgentIdentityPage,
};
