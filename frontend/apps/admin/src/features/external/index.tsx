import { lazy } from 'react';
import { DeploymentUnitOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const ExternalPage = lazy(() => import('./ExternalPage'));

export const externalRoute: AdminFeatureRoute = {
  key: 'external',
  label: '运行底座',
  group: '能力接入',
  icon: <DeploymentUnitOutlined />,
  title: '运行底座',
  subtitle: '管理 Agent 可选的运行底座（Claude Code / Codex / Pi），在 Docker 云端沙箱中执行',
  capability: 'external-agents',
  component: ExternalPage,
};
