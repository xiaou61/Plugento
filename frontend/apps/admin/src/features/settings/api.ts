import { api } from '@plugento/core';
import type { SettingsView } from './types';

export const settingsApi = {
  get(): Promise<SettingsView> {
    return api.get<SettingsView>('/api/v1/admin/settings');
  },
  update(values: Record<string, boolean | number>): Promise<SettingsView> {
    return api.put<SettingsView>('/api/v1/admin/settings', { values });
  },
  reset(keys: string[]): Promise<SettingsView> {
    // 后端把缺省/空数组解释为“重置全部设置”，空数组必须按无操作处理
    if (keys.length === 0) {
      return api.get<SettingsView>('/api/v1/admin/settings');
    }
    return api.post<SettingsView>('/api/v1/admin/settings/reset', { keys });
  },
};
