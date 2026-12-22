import { api } from '../http';
import type { CapabilitiesView } from '../types';

/** 当前工作区已装配/启用的可选模块能力清单。 */
export const capabilitiesApi = {
  get(): Promise<CapabilitiesView> {
    return api.get<CapabilitiesView>('/api/v1/capabilities');
  },
};
