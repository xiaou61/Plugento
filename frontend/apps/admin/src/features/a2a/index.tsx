import { lazy } from 'react';
import { ApiOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const A2aPage = lazy(() => import('./A2aPage'));

export const a2aRoute: AdminFeatureRoute = {
  key: 'a2a',
  label: 'A2A 互操作',
  group: '能力接入',
  icon: <ApiOutlined />,
  title: 'A2A 互操作',
  subtitle:
    'A2A v1.0 双向互操作：出站 Agent Card 与任务协议服务端、入站远程 A2A Agent 登记（默认关闭，需在系统设置开启 features.a2a）',
  capability: 'a2a',
  component: A2aPage,
};
