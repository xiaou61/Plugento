import { lazy } from 'react';
import { AppstoreOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const ExtensionsPage = lazy(() => import('./ExtensionsPage'));

export const extensionsRoute: AdminFeatureRoute = {
  key: 'extensions',
  label: '插件管理',
  group: '能力接入',
  icon: <AppstoreOutlined />,
  title: '插件管理',
  subtitle: '给 Agent 增加能力的工具包，启用后可在「Agent 市场」的技能组合中使用',
  component: ExtensionsPage,
};
