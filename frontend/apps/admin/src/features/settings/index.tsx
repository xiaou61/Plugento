import { lazy } from 'react';
import { SettingOutlined } from '@plugento/ui';
import type { AdminFeatureRoute } from '../../app/route-types';

const SettingsPage = lazy(() => import('./SettingsPage'));

export const settingsRoute: AdminFeatureRoute = {
  key: 'settings',
  label: '系统设置',
  group: '组织管理',
  icon: <SettingOutlined />,
  title: '系统设置',
  subtitle: '配置功能开关与运行参数：改完即时生效、记录审计，机密密钥仍在各模块配置中单独保存',
  component: SettingsPage,
};
