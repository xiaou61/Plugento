import { api, type PageResult } from '@plugento/core';
import type {
  PromptBuiltin,
  PromptPreviewInput,
  PromptPreviewResult,
  PromptReference,
  PromptTemplateInput,
  PromptTemplateSummary,
  PromptTemplateView,
  PromptVersionView,
} from './types';

export const promptsApi = {
  listPage(page: number, size: number, keyword?: string, category?: string): Promise<PageResult<PromptTemplateView>> {
    const params = new URLSearchParams({ page: String(page), size: String(size) });
    if (keyword && keyword.trim()) params.set('keyword', keyword.trim());
    if (category && category.trim()) params.set('category', category.trim());
    return api.get<PageResult<PromptTemplateView>>(`/api/v1/admin/prompts?${params.toString()}`);
  },
  options(): Promise<PromptTemplateSummary[]> {
    return api.get<PromptTemplateSummary[]>('/api/v1/admin/prompts/options');
  },
  builtin(): Promise<PromptBuiltin[]> {
    return api.get<PromptBuiltin[]>('/api/v1/admin/prompts/builtin');
  },
  installBuiltin(key: string): Promise<PromptTemplateView> {
    return api.post<PromptTemplateView>(`/api/v1/admin/prompts/builtin/${key}/install`, {});
  },
  get(id: number): Promise<PromptTemplateView> {
    return api.get<PromptTemplateView>(`/api/v1/admin/prompts/${id}`);
  },
  create(input: PromptTemplateInput): Promise<PromptTemplateView> {
    return api.post<PromptTemplateView>('/api/v1/admin/prompts', input);
  },
  update(id: number, input: PromptTemplateInput): Promise<PromptTemplateView> {
    return api.patch<PromptTemplateView>(`/api/v1/admin/prompts/${id}`, input);
  },
  remove(id: number): Promise<void> {
    return api.delete<void>(`/api/v1/admin/prompts/${id}`);
  },
  versions(id: number, page = 1, size = 20): Promise<PageResult<PromptVersionView>> {
    return api.get<PageResult<PromptVersionView>>(
      `/api/v1/admin/prompts/${id}/versions?page=${page}&size=${size}`,
    );
  },
  version(id: number, versionNo: number): Promise<PromptVersionView> {
    return api.get<PromptVersionView>(`/api/v1/admin/prompts/${id}/versions/${versionNo}`);
  },
  publish(id: number, versionNo: number): Promise<PromptTemplateView> {
    return api.post<PromptTemplateView>(`/api/v1/admin/prompts/${id}/versions/${versionNo}/publish`, {});
  },
  restore(id: number, versionNo: number): Promise<PromptTemplateView> {
    return api.post<PromptTemplateView>(`/api/v1/admin/prompts/${id}/versions/${versionNo}/restore`, {});
  },
  references(id: number): Promise<PromptReference[]> {
    return api.get<PromptReference[]>(`/api/v1/admin/prompts/${id}/references`);
  },
  preview(input: PromptPreviewInput): Promise<PromptPreviewResult> {
    return api.post<PromptPreviewResult>('/api/v1/admin/prompts/preview', input);
  },
};
