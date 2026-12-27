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
  subtitle: '多 Agent 固定步骤串行：Agent 步骤 + 人工审批节点，每步复用会话、Run、确认与审计',
  capability: 'workflow',
  component: WorkflowPage,
};
