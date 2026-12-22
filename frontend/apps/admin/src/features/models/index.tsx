import { lazy } from 'react';
import { ThunderboltOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const ModelsPage = lazy(() => import('./ModelsPage'));

export const modelsRoute: AdminFeatureRoute = {
  key: 'models',
  label: '模型配置',
  group: '能力接入',
  icon: <ThunderboltOutlined />,
  title: '模型配置',
  subtitle: '配置可用的模型服务与默认模型',
  component: ModelsPage,
};
