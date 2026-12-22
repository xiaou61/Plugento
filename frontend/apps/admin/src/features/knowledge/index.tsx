import { lazy } from 'react';
import { AppstoreOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const KnowledgePage = lazy(() => import('./KnowledgePage'));

export const knowledgeRoute: AdminFeatureRoute = {
  key: 'knowledge',
  label: '知识库',
  group: '智能体',
  icon: <AppstoreOutlined />,
  title: '知识库',
  subtitle: '企业知识库：上传文档自动解析分块，Run 自动检索注入并生成可点击引用',
  capability: 'knowledge',
  component: KnowledgePage,
};
