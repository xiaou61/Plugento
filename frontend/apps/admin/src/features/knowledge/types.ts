export type KnowledgeDocumentView = {
  id: number;
  kbKey: string;
  name: string;
  mimeType: string;
  sizeBytes: number;
  status: string;
  errorMessage: string | null;
  chunkCount: number;
  createdAt: string;
  indexedAt: string | null;
};

export type KnowledgeSearchHit = {
  chunkId: number;
  documentId: number;
  documentName: string;
  anchor: string;
  snippet: string;
  score: number;
};

export type KnowledgeChunkView = {
  id: number;
  ordinal: number;
  anchor: string;
  text: string;
  tokenCount: number;
  hasEmbedding: boolean;
};

export type EmbeddingTestResult = { ok: boolean; message: string; latencyMs: number };

export type EmbeddingConfigView = {
  id: number;
  name: string;
  baseUrl: string;
  model: string;
  dimensions: number | null;
  hasApiKey: boolean;
  enabled: boolean;
};

export type KnowledgeBaseForm = { key?: string; name: string; description?: string; enabled?: boolean };

export type EmbeddingConfigForm = {
  name?: string;
  baseUrl: string;
  model: string;
  dimensions?: number;
  apiKey?: string;
};

export type MemoryView = {
  id: number;
  title: string;
  content: string;
  shared: boolean;
  agentProfileId: number | null;
  userId: number | null;
  createdAt: string;
  updatedAt: string;
};

export type MemoryForm = { title: string; content: string; shared?: boolean };

export type EvalCaseInput = { query: string; expectedDocumentName: string };

export type EvalCaseResult = {
  query: string;
  expectedDocumentName: string;
  top1Hit: boolean;
  recallHit: boolean;
  rank: number;
};

export type EvalResult = {
  total: number;
  top1Accuracy: number;
  recall: number;
  mrr: number;
  cases: EvalCaseResult[];
};

export type KnowledgeSourceView = {
  id: number;
  kbId: number;
  name: string;
  connectorType: string;
  configJson: string;
  status: string;
  lastError: string | null;
  lastSyncAt: string | null;
  lastSyncedCount: number;
  createdAt: string;
  configuredSecrets?: string[];
};

export type SourceSyncResult = { synced: number; status: string; lastError: string | null };
