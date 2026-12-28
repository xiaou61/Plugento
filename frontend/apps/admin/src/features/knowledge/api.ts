import { api } from '@plugento/core';
import type {
  EvalCaseInput,
  EvalResult,
  EmbeddingConfigForm,
  EmbeddingConfigView,
  EmbeddingTestResult,
  KnowledgeBaseForm,
  KnowledgeChunkView,
  KnowledgeDocumentView,
  KnowledgeSearchHit,
  KnowledgeSourceView,
  MemoryForm,
  MemoryView,
  SourceSyncResult,
} from './types';

const basePath = (key: string) => `/api/v1/admin/knowledge-bases/${encodeURIComponent(key)}`;

export const knowledgeApi = {
  async getEmbeddingConfig(): Promise<EmbeddingConfigView | null> {
    const config = await api.get<EmbeddingConfigView | null>('/api/v1/admin/knowledge-embedding');
    return config && config.id ? config : null;
  },
  async listMemories(): Promise<MemoryView[]> {
    const items = await api.get<MemoryView[]>('/api/v1/memory');
    return Array.isArray(items) ? items : [];
  },
  createBase(values: KnowledgeBaseForm): Promise<unknown> {
    return api.post('/api/v1/admin/knowledge-bases', { ...values, enabled: values.enabled !== false });
  },
  removeBase(key: string): Promise<void> {
    return api.delete<void>(basePath(key));
  },
  reindexBase(key: string): Promise<{ reindexed: number }> {
    return api.post<{ reindexed: number }>(`${basePath(key)}/reindex`);
  },
  uploadDoc(key: string, file: File): Promise<KnowledgeDocumentView> {
    const form = new FormData();
    form.append('file', file);
    return api.upload<KnowledgeDocumentView>(`${basePath(key)}/documents`, form);
  },
  listChunks(key: string, docId: number): Promise<KnowledgeChunkView[]> {
    return api
      .get<KnowledgeChunkView[]>(`${basePath(key)}/documents/${docId}/chunks`)
      .then((list) => (Array.isArray(list) ? list : []));
  },
  reindexDoc(key: string, docId: number): Promise<unknown> {
    return api.post(`${basePath(key)}/documents/${docId}/reindex`);
  },
  removeDoc(key: string, docId: number): Promise<void> {
    return api.delete<void>(`${basePath(key)}/documents/${docId}`);
  },
  search(key: string, query: string): Promise<KnowledgeSearchHit[]> {
    return api.post<KnowledgeSearchHit[]>(`${basePath(key)}/search`, { query, topK: 5 });
  },
  evaluate(key: string, cases: EvalCaseInput[], topK = 5): Promise<EvalResult> {
    return api.post<EvalResult>(`${basePath(key)}/evaluate`, { cases, topK });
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
  ): Promise<KnowledgeSourceView> {
    return api.post<KnowledgeSourceView>(`${basePath(key)}/sources`, { name, connectorType, config, secrets });
  },
  deleteSource(key: string, id: number): Promise<void> {
    return api.delete<void>(`${basePath(key)}/sources/${id}`);
  },
  syncSource(key: string, id: number): Promise<SourceSyncResult> {
    return api.post<SourceSyncResult>(`${basePath(key)}/sources/${id}/sync`);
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
