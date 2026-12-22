import { lazy } from 'react';
import { AppstoreOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const SkillsPage = lazy(() => import('./SkillsPage'));

export const skillsRoute: AdminFeatureRoute = {
  key: 'skills',
  label: '技能市场',
  group: '智能体',
  icon: <AppstoreOutlined />,
  title: '技能市场',
  subtitle: '管理插件技能与自定义技能，可从模板市场快速安装',
  component: SkillsPage,
};
