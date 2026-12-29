import { api } from '@plugento/core';
import type {
  EmbeddingConfigForm,
  EmbeddingConfigView,
  EmbeddingTestResult,
  EvalCaseInput,
  EvalResult,
  EvalRunView,
  EvalSetView,
  GapView,
  KnowledgeBaseForm,
  KnowledgeBaseView,
  KnowledgeChunkRevisionView,
  KnowledgeChunkView,
  KnowledgeDocumentView,
  KnowledgeSourceView,
  KnowledgeSearchHit,
  KnowledgeTokenCreated,
  KnowledgeTokenForm,
  KnowledgeTokenView,
  MemoryForm,
  MemoryView,
  SearchDebugView,
  SourceRunView,
  SourceSyncResult,
  WikiCompileResult,
  WikiPageView,
  WikiRevisionView,
} from './types';

const basePath = (key: string) => `/api/v1/admin/knowledge-bases/${encodeURIComponent(key)}`;

export const knowledgeApi = {
  async getEmbeddingConfig(): Promise<EmbeddingConfigView | null> {
    const config = await api.get<EmbeddingConfigView | null>('/api/v1/admin/knowledge-embedding');
    return config && config.id ? config : null;
  },
  async listEmbeddingProfiles(): Promise<EmbeddingConfigView[]> {
    const list = await api.get<EmbeddingConfigView[]>('/api/v1/admin/knowledge-embedding/profiles');
    return Array.isArray(list) ? list : [];
  },
  createEmbeddingProfile(values: EmbeddingConfigForm): Promise<EmbeddingConfigView> {
    return api.post<EmbeddingConfigView>('/api/v1/admin/knowledge-embedding/profiles', {
      ...values,
      apiKey: values.apiKey || undefined,
    });
  },
  updateEmbeddingProfile(id: number, values: EmbeddingConfigForm): Promise<EmbeddingConfigView> {
    return api.put<EmbeddingConfigView>(`/api/v1/admin/knowledge-embedding/profiles/${id}`, {
      ...values,
      apiKey: values.apiKey || undefined,
    });
  },
  deleteEmbeddingProfile(id: number): Promise<void> {
    return api.delete<void>(`/api/v1/admin/knowledge-embedding/profiles/${id}`);
  },
  async listTokens(): Promise<KnowledgeTokenView[]> {
    const list = await api.get<KnowledgeTokenView[]>('/api/v1/admin/knowledge-api-tokens');
    return Array.isArray(list) ? list : [];
  },
  createToken(values: KnowledgeTokenForm): Promise<KnowledgeTokenCreated> {
    return api.post<KnowledgeTokenCreated>('/api/v1/admin/knowledge-api-tokens', {
      name: values.name,
      kbKeys: values.kbKeys && values.kbKeys.length > 0 ? values.kbKeys : undefined,
      expiresInDays: values.expiresInDays || undefined,
      tools: values.tools && values.tools.length > 0 ? values.tools : undefined,
      rateLimitPerMinute: values.rateLimitPerMinute || undefined,
    });
  },
  revokeToken(id: number): Promise<void> {
    return api.delete<void>(`/api/v1/admin/knowledge-api-tokens/${id}`);
  },
  async listMemories(): Promise<MemoryView[]> {
    const items = await api.get<MemoryView[]>('/api/v1/memory');
    return Array.isArray(items) ? items : [];
  },
  createBase(values: KnowledgeBaseForm): Promise<KnowledgeBaseView> {
    return api.post<KnowledgeBaseView>('/api/v1/admin/knowledge-bases', {
      ...values,
      enabled: values.enabled !== false,
      embeddingProfileId: values.embeddingProfileId || undefined,
    });
  },
  updateBase(key: string, values: Partial<KnowledgeBaseForm>): Promise<KnowledgeBaseView> {
    return api.patch<KnowledgeBaseView>(basePath(key), values);
  },
  removeBase(key: string): Promise<void> {
    return api.delete<void>(basePath(key));
  },
  reindexBase(key: string): Promise<{ reindexed: number }> {
    return api.post<{ reindexed: number }>(`${basePath(key)}/reindex`);
  },
  uploadDoc(key: string, file: File, force = false): Promise<KnowledgeDocumentView> {
    const form = new FormData();
    form.append('file', file);
    return api.upload<KnowledgeDocumentView>(`${basePath(key)}/documents${force ? '?force=true' : ''}`, form);
  },
  listChunks(key: string, docId: number): Promise<KnowledgeChunkView[]> {
    return api
      .get<KnowledgeChunkView[]>(`${basePath(key)}/documents/${docId}/chunks`)
      .then((list) => (Array.isArray(list) ? list : []));
  },
  updateChunk(key: string, chunkId: number, text: string): Promise<KnowledgeChunkView> {
    return api.patch<KnowledgeChunkView>(`${basePath(key)}/chunks/${chunkId}`, { text });
  },
  async listChunkRevisions(key: string, chunkId: number): Promise<KnowledgeChunkRevisionView[]> {
    const list = await api.get<KnowledgeChunkRevisionView[]>(`${basePath(key)}/chunks/${chunkId}/revisions`);
    return Array.isArray(list) ? list : [];
  },
  rollbackChunk(key: string, chunkId: number, revisionNo: number): Promise<KnowledgeChunkView> {
    return api.post<KnowledgeChunkView>(`${basePath(key)}/chunks/${chunkId}/revisions/${revisionNo}/rollback`);
  },
  reindexDoc(key: string, docId: number): Promise<KnowledgeDocumentView> {
    return api.post<KnowledgeDocumentView>(`${basePath(key)}/documents/${docId}/reindex`);
  },
  updateDocTags(key: string, docId: number, tags: string[]): Promise<KnowledgeDocumentView> {
    return api.patch<KnowledgeDocumentView>(`${basePath(key)}/documents/${docId}`, { tags });
  },
  removeDoc(key: string, docId: number): Promise<void> {
    return api.delete<void>(`${basePath(key)}/documents/${docId}`);
  },
  documentDownloadUrl(key: string, docId: number): string {
    return `${basePath(key)}/documents/${docId}/download`;
  },
  search(key: string, query: string): Promise<KnowledgeSearchHit[]> {
    return api.post<KnowledgeSearchHit[]>(`${basePath(key)}/search`, { query, topK: 5 });
  },
  searchDebug(key: string, query: string, topK: number, mode?: number, tags?: string[]): Promise<SearchDebugView> {
    return api.post<SearchDebugView>(`${basePath(key)}/search`, { query, topK, mode, tags, debug: true });
  },
  compileWiki(key: string): Promise<WikiCompileResult> {
    return api.post<WikiCompileResult>(`${basePath(key)}/wiki/compile`);
  },
  async listWikiPages(key: string): Promise<WikiPageView[]> {
    const list = await api.get<WikiPageView[]>(`${basePath(key)}/wiki/pages`);
    return Array.isArray(list) ? list : [];
  },
  getWikiPage(key: string, slug: string): Promise<WikiPageView> {
    return api.get<WikiPageView>(`${basePath(key)}/wiki/pages/${encodeURIComponent(slug)}`);
  },
  updateWikiPage(key: string, slug: string, title: string, contentMd: string): Promise<WikiPageView> {
    return api.patch<WikiPageView>(`${basePath(key)}/wiki/pages/${encodeURIComponent(slug)}`, { title, contentMd });
  },
  async listWikiRevisions(key: string, slug: string): Promise<WikiRevisionView[]> {
    const list = await api.get<WikiRevisionView[]>(`${basePath(key)}/wiki/pages/${encodeURIComponent(slug)}/revisions`);
    return Array.isArray(list) ? list : [];
  },
  rollbackWikiPage(key: string, slug: string, versionNo: number): Promise<WikiPageView> {
    return api.post<WikiPageView>(
      `${basePath(key)}/wiki/pages/${encodeURIComponent(slug)}/revisions/${versionNo}/rollback`,
    );
  },
  evaluate(key: string, cases: EvalCaseInput[], topK = 5): Promise<EvalResult> {
    return api.post<EvalResult>(`${basePath(key)}/evaluate`, { cases, topK });
  },
  async listEvalSets(key: string): Promise<EvalSetView[]> {
    const list = await api.get<EvalSetView[]>(`${basePath(key)}/eval-sets`);
    return Array.isArray(list) ? list : [];
  },
  createEvalSet(key: string, name: string, cases: EvalCaseInput[]): Promise<EvalSetView> {
    return api.post<EvalSetView>(`${basePath(key)}/eval-sets`, { name, cases });
  },
  updateEvalSet(key: string, id: number, name: string, cases: EvalCaseInput[]): Promise<EvalSetView> {
    return api.patch<EvalSetView>(`${basePath(key)}/eval-sets/${id}`, { name, cases });
  },
  deleteEvalSet(key: string, id: number): Promise<void> {
    return api.delete<void>(`${basePath(key)}/eval-sets/${id}`);
  },
  runEvalSet(key: string, id: number): Promise<EvalRunView> {
    return api.post<EvalRunView>(`${basePath(key)}/eval-sets/${id}/run`);
  },
  async listEvalRuns(key: string, id: number): Promise<EvalRunView[]> {
    const list = await api.get<EvalRunView[]>(`${basePath(key)}/eval-sets/${id}/runs`);
    return Array.isArray(list) ? list : [];
  },
  async gaps(key: string, days: number, limit = 20): Promise<GapView[]> {
    const list = await api.get<GapView[]>(`${basePath(key)}/gaps?days=${days}&limit=${limit}`);
    return Array.isArray(list) ? list : [];
  },
  listSources(key: string): Promise<KnowledgeSourceView[]> {
    return api.get<KnowledgeSourceView[]>(`${basePath(key)}/sources`).then((list) => (Array.isArray(list) ? list : []));
  },
  createSource(
    key: string,
    name: string,
    connectorType: string,
    config: string,
    secrets: Record<string, string>,
    syncIntervalMinutes?: number,
  ): Promise<KnowledgeSourceView> {
    return api.post<KnowledgeSourceView>(`${basePath(key)}/sources`, {
      name,
      connectorType,
      config,
      secrets,
      syncIntervalMinutes,
    });
  },
  updateSource(
    key: string,
    id: number,
    payload: { name?: string; config?: string; secrets?: Record<string, string>; syncIntervalMinutes?: number },
  ): Promise<KnowledgeSourceView> {
    return api.patch<KnowledgeSourceView>(`${basePath(key)}/sources/${id}`, payload);
  },
  deleteSource(key: string, id: number): Promise<void> {
    return api.delete<void>(`${basePath(key)}/sources/${id}`);
  },
  syncSource(key: string, id: number): Promise<SourceSyncResult> {
    return api.post<SourceSyncResult>(`${basePath(key)}/sources/${id}/sync`);
  },
  async listSourceRuns(key: string, id: number): Promise<SourceRunView[]> {
    const list = await api.get<SourceRunView[]>(`${basePath(key)}/sources/${id}/runs`);
    return Array.isArray(list) ? list : [];
  },
  testEmbedding(): Promise<EmbeddingTestResult> {
    return api.post<EmbeddingTestResult>('/api/v1/admin/knowledge-embedding/test', {});
  },
  saveEmbedding(values: EmbeddingConfigForm): Promise<unknown> {
    return api.put('/api/v1/admin/knowledge-embedding', { ...values, apiKey: values.apiKey || undefined });
  },
  createMemory(values: MemoryForm): Promise<unknown> {
    return api.post('/api/v1/memory', { ...values, shared: values.shared !== false });
  },
  removeMemory(id: number): Promise<void> {
    return api.delete<void>(`/api/v1/memory/${id}`);
  },
};
