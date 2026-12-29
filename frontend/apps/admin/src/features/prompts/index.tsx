import { lazy } from 'react';
import { FileTextOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const PromptsPage = lazy(() => import('./PromptsPage'));

export const promptsRoute: AdminFeatureRoute = {
  key: 'prompts',
  label: '提示词库',
  group: '智能体',
  icon: <FileTextOutlined />,
  title: '提示词库',
  subtitle: '集中管理可复用的提示词模板：变量、片段引用、版本发布与使用位置',
  component: PromptsPage,
};
