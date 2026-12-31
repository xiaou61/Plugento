import { api, type PageResult, type SkillTemplate } from '@plugento/core';
import type { SkillAdminView } from '../../shared/types';
import type { SkillForm, SkillImportInput, SkillImportResult } from './types';

/** 下载导出的标准 SKILL.md 包（zip）；文件名优先取响应头 Content-Disposition。 */
export async function downloadSkillPackage(id: number, fallbackFileName: string): Promise<void> {
  const response = await fetch(`/api/v1/admin/skills/${id}/export`, { credentials: 'same-origin' });
  if (!response.ok) {
    let message = `导出失败（HTTP ${response.status}）`;
    try {
      const body = (await response.json()) as { error?: unknown };
      if (typeof body?.error === 'string' && body.error.trim()) {
        message = body.error;
      }
    } catch {
      // 忽略非 JSON 错误体
    }
    throw new Error(message);
  }
  const disposition = response.headers.get('Content-Disposition') ?? '';
  const matched = /filename="([^"]+)"/.exec(disposition);
  const fileName = matched?.[1] ?? fallbackFileName;
  const blob = await response.blob();
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = fileName;
  document.body.appendChild(link);
  link.click();
  link.remove();
  URL.revokeObjectURL(url);
}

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
  importSkill(input: SkillImportInput): Promise<SkillImportResult> {
    return api.post<SkillImportResult>('/api/v1/admin/skills/import', input);
  },
  exportSkill(id: number, fallbackFileName: string): Promise<void> {
    return downloadSkillPackage(id, fallbackFileName);
  },
};
