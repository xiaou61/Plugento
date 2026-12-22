import { lazy } from 'react';
import { ApiOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const WebhooksPage = lazy(() => import('./WebhooksPage'));

export const webhooksRoute: AdminFeatureRoute = {
  key: 'webhooks',
  label: 'Webhook 触发器',
  group: '运行治理',
  icon: <ApiOutlined />,
  title: 'Webhook 触发器',
  subtitle: '用 URL token 触发会话 Run 的事件入口',
  component: WebhooksPage,
};
