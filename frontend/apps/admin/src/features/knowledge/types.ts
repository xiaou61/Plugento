export type KnowledgeBaseView = {
  id: number;
  key: string;
  name: string;
  description: string;
  enabled: boolean;
  createdAt: string;
  updatedAt: string;
  embeddingProfileId?: number | null;
};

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
  duplicated?: boolean;
  embeddingModel?: string | null;
  sourceUrl?: string | null;
  tags?: string[];
  summary?: string;
  toc?: { anchor: string; headingPath: string }[];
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
  headingPath?: string | null;
  parentText?: string | null;
};

export type WikiSourceRef = { documentId: number; documentName: string; anchor: string };

export type WikiPageView = {
  id: number;
  slug: string;
  title: string;
  contentMd: string;
  sourceRefs: WikiSourceRef[];
  status: string;
  versionNo: number;
  updatedAt: string;
};

export type WikiRevisionView = {
  versionNo: number;
  title: string;
  contentMd: string;
  sourceRefs: WikiSourceRef[];
  createdAt: string;
  createdBy: number | null;
};

export type WikiCompileResult = { created: number; updated: number; skipped: number; total: number };

export type KnowledgeChunkRevisionView = {
  revisionNo: number;
  text: string;
  anchor: string;
  headingPath: string;
  parentText: string | null;
  contentHash: string;
  createdAt: string;
  createdBy: number | null;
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
  isDefault?: boolean;
};

export type KnowledgeBaseForm = {
  key?: string;
  name: string;
  description?: string;
  enabled?: boolean;
  embeddingProfileId?: number | null;
};

export type EmbeddingConfigForm = {
  name?: string;
  baseUrl: string;
  model: string;
  dimensions?: number;
  apiKey?: string;
  enabled?: boolean;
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
  hits?: KnowledgeSearchHit[];
};

export type EvalResult = {
  total: number;
  top1Accuracy: number;
  recall: number;
  mrr: number;
  cases: EvalCaseResult[];
};

export type EvalSetView = { id: number; name: string; cases: EvalCaseInput[]; createdAt: string; updatedAt: string };

export type EvalRunView = {
  id: number;
  setId: number;
  mode: number;
  topK: number;
  total: number;
  top1Accuracy: number;
  recall: number;
  mrr: number;
  createdAt: string;
  cases: EvalCaseResult[];
};

export type GapView = { query: string; count: number; maxTopScore: number; lastSeenAt: string };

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
  syncIntervalMinutes?: number;
  nextSyncAt?: string | null;
};

export type SourceSyncResult = { synced: number; status: string; lastError: string | null };

export type SourceRunView = {
  id: number;
  trigger: string;
  status: string;
  synced: number;
  skipped: number;
  archived: number;
  error: string | null;
  startedAt: string;
  finishedAt: string | null;
};

export type SearchDebugCandidate = {
  chunkId: number;
  documentId: number;
  documentName: string;
  anchor: string;
  snippet: string;
  lexicalRank: number;
  vectorRank: number;
  fusedScore: number;
  judgeScore: number | null;
  finalRank: number;
  injected: boolean;
};

export type SearchDebugView = {
  mode: number;
  rounds: number;
  candidateCount: number;
  judgedCount: number;
  latencyMs: number;
  variants: string[];
  hops: string[];
  candidates: SearchDebugCandidate[];
};

export const EVAL_MODE_LABELS: Record<number, string> = { 0: '快速', 1: '均衡', 2: '深度' };

export type KnowledgeTokenView = {
  id: number;
  name: string;
  tokenPrefix: string;
  kbKeys: string[] | null;
  enabled: boolean;
  lastUsedAt: string | null;
  expiresAt: string | null;
  createdAt: string;
  tools?: string[] | null;
  rateLimitPerMinute?: number;
};

export type KnowledgeTokenCreated = {
  id: number;
  name: string;
  tokenPrefix: string;
  token: string;
  kbKeys: string[] | null;
  createdAt: string;
  expiresAt: string | null;
};

export type KnowledgeTokenForm = {
  name: string;
  kbKeys?: string[];
  expiresInDays?: number;
  tools?: string[];
  rateLimitPerMinute?: number;
};
