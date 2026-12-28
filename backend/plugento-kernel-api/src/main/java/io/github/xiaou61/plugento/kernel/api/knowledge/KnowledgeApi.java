package io.github.xiaou61.plugento.kernel.api.knowledge;

import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** 知识库模块（可选能力）对 Web 层暴露的管理与引用查询端口。 */
public interface KnowledgeApi {

    record KnowledgeBaseView(long id, String key, String name, String description, boolean enabled,
            Instant createdAt, Instant updatedAt) {}

    record DocumentView(long id, String kbKey, String name, String mimeType, long sizeBytes, String status,
            String errorMessage, int chunkCount, Instant createdAt, Instant indexedAt) {}

    record SearchHit(long chunkId, long documentId, String documentName, String anchor, String snippet,
            double score) {}

    record CitationView(long id, long kbId, long documentId, long chunkId, int rankNo, double score,
            String documentName, String anchor, String snippet) {}

    record EmbeddingView(long id, String name, String baseUrl, String model, Integer dimensions,
            boolean hasApiKey, boolean enabled) {}

    record EmbeddingInput(String name, String baseUrl, String model, Integer dimensions, String apiKey,
            Boolean enabled) {
        private static final String MASK = "******";

        @Override
        public String toString() {
            return "EmbeddingInput[name=" + name + ", baseUrl=" + baseUrl + ", model=" + model
                    + ", dimensions=" + dimensions
                    + ", apiKey=" + (apiKey == null || apiKey.isBlank() ? "" : MASK)
                    + ", enabled=" + enabled + "]";
        }
    }

    record ChunkView(long id, int ordinal, String anchor, String text, int tokenCount, boolean hasEmbedding) {}

    record EmbeddingTestResult(boolean ok, String message, long latencyMs) {}

    PageResult<KnowledgeBaseView> listBases(long workspaceId, PageQuery query);

    KnowledgeBaseView createBase(long workspaceId, long actorId, String key, String name, String description,
            Boolean enabled);

    KnowledgeBaseView updateBase(long workspaceId, String kbKey, String name, String description, Boolean enabled);

    void deleteBase(long workspaceId, String kbKey);

    PageResult<DocumentView> listDocuments(long workspaceId, String kbKey, PageQuery query);

    DocumentView uploadDocument(long workspaceId, long actorId, String kbKey, String fileName, String mimeType,
            byte[] bytes);

    DocumentView reindexDocument(long workspaceId, String kbKey, long documentId);

    int reindexBase(long workspaceId, String kbKey);

    List<ChunkView> listChunks(long workspaceId, String kbKey, long documentId);

    void deleteDocument(long workspaceId, String kbKey, long documentId);

    List<SearchHit> search(long workspaceId, String kbKey, String query, int topK);

    EmbeddingView getEmbedding(long workspaceId);

    EmbeddingView saveEmbedding(long workspaceId, EmbeddingInput input);

    EmbeddingTestResult testEmbedding(long workspaceId, EmbeddingInput input);

    /** 用工作区默认 Embedding 服务把文本向量化（供轻量路由复用）；未配置或调用失败返回 null，不抛异常。 */
    float[] embedText(long workspaceId, String text);

    List<CitationView> listCitations(long workspaceId, long runId);

    // ---------- rc.3 Phase 3：召回评测与文档源同步 ----------

    record EvalCaseInput(String query, String expectedDocumentName) {}

    record EvalCaseResult(String query, String expectedDocumentName, boolean top1Hit, boolean recallHit, int rank,
            List<SearchHit> hits) {}

    record EvalResult(int total, double top1Accuracy, double recall, double mrr, List<EvalCaseResult> cases) {}

    record KnowledgeSourceView(long id, long kbId, String name, String connectorType, String configJson,
            String status, String lastError, Instant lastSyncAt, int lastSyncedCount, Instant createdAt,
            List<String> configuredSecrets) {
        public KnowledgeSourceView {
            configuredSecrets = configuredSecrets == null ? List.of() : List.copyOf(configuredSecrets);
        }
    }

    record SourceSyncResult(int synced, String status, String lastError) {}

    EvalResult evaluate(long workspaceId, String kbKey, List<EvalCaseInput> cases, int topK);

    List<KnowledgeSourceView> listSources(long workspaceId, String kbKey);

    KnowledgeSourceView createSource(long workspaceId, long actorId, String kbKey, String name,
            String connectorType, String config, Map<String, String> secrets);

    void deleteSource(long workspaceId, String kbKey, long sourceId);

    SourceSyncResult syncSource(long workspaceId, long actorId, String kbKey, long sourceId);
}
