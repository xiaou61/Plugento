import { lazy } from 'react';
import { DeploymentUnitOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const WorkflowPage = lazy(() => import('./WorkflowPage'));

export const workflowRoute: AdminFeatureRoute = {
  key: 'workflow',
  label: '工作流编排',
  group: '智能体',
  icon: <DeploymentUnitOutlined />,
  title: '工作流编排',
  subtitle: '多 Agent 工作流：串行 / 条件分支 / 并行子步骤 / 子流程 / 人工审批，支持画布编排与运行回放',
  capability: 'workflow',
  component: WorkflowPage,
};
