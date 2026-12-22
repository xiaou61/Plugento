import { api, type PageResult, type SkillTemplate } from '@plugento/core';
import type { SkillAdminView } from '../../shared/types';
import type { SkillForm } from './types';

export const skillsApi = {
  listPage(page: number, size: number): Promise<PageResult<SkillAdminView>> {
    return api.get<PageResult<SkillAdminView>>(`/api/v1/admin/skills?page=${page}&size=${size}`);
  },
  templates(): Promise<SkillTemplate[]> {
    return api.get<SkillTemplate[]>('/api/v1/admin/skills/templates');
  },
  create(input: SkillForm): Promise<unknown> {
    return api.post('/api/v1/admin/skills', input);
  },
  update(id: number, input: SkillForm): Promise<unknown> {
    return api.patch(`/api/v1/admin/skills/${id}`, input);
  },
  remove(id: number): Promise<void> {
    return api.delete<void>(`/api/v1/admin/skills/${id}`);
  },
  installTemplate(key: string): Promise<unknown> {
    return api.post(`/api/v1/admin/skills/templates/${key}/install`);
  },
};
