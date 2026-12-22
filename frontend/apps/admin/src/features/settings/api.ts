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
    return api.post<SettingsView>('/api/v1/admin/settings/reset', { keys });
  },
};
