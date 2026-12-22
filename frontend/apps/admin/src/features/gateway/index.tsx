import { lazy } from 'react';
import { DeploymentUnitOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const GatewayPage = lazy(() => import('./GatewayPage'));

export const gatewayRoute: AdminFeatureRoute = {
  key: 'gateway',
  label: '路由网关',
  group: '能力接入',
  icon: <DeploymentUnitOutlined />,
  title: '路由网关',
  subtitle: '模型路由网关：Provider / Key、模型路由、客户端 Key 与实时流转图',
  capability: 'model-gateway',
  component: GatewayPage,
};
