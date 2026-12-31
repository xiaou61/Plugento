import type { ComponentType, LazyExoticComponent, ReactNode } from 'react';

/** 管理端路由 key：URL `/admin/<tab>` 与页面一一对应。 */
export const ADMIN_TABS = [
  'agents',
  'skills',
  'prompts',
  'workflow',
  'eval',
  'knowledge',
  'models',
  'slots',
  'extensions',
  'gateway',
  'mcp-gateway',
  'mcp-registry',
  'external',
  'a2a',
  'observability',
  'runs',
  'governance',
  'guardrails',
  'security',
  'agent-identity',
  'scheduled',
  'jobs',
  'cost',
  'performance',
  'capacity',
  'webhooks',
  'usage',
  'logs',
  'members',
  'org',
  'acl',
  'access',
  'settings',
] as const;

export type Tab = (typeof ADMIN_TABS)[number];

export type AdminMenuGroup = '智能体' | '能力接入' | '运行治理' | '组织管理';

/** feature 路由声明：业务页面自带的菜单/标题/能力依赖与懒加载组件。 */
export type AdminFeatureRoute = {
  key: Tab;
  label: string;
  group: AdminMenuGroup;
  icon: ReactNode;
  title: string;
  subtitle: string;
  capability?: string;
  component: LazyExoticComponent<ComponentType>;
};
