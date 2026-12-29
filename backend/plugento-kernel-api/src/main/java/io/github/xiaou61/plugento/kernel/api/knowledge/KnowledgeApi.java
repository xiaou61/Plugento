package io.github.xiaou61.plugento.kernel.api.knowledge;

import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** 知识库模块（可选能力）对 Web 层暴露的管理与引用查询端口。 */
public interface KnowledgeApi {

    record KnowledgeBaseView(long id, String key, String name, String description, boolean enabled,
            Instant createdAt, Instant updatedAt, Long embeddingProfileId) {
        public KnowledgeBaseView(long id, String key, String name, String description, boolean enabled,
                Instant createdAt, Instant updatedAt) {
            this(id, key, name, description, enabled, createdAt, updatedAt, null);
        }
    }

    record TocEntry(String anchor, String headingPath) {}

    record DocumentView(long id, String kbKey, String name, String mimeType, long sizeBytes, String status,
            String errorMessage, int chunkCount, Instant createdAt, Instant indexedAt, boolean duplicated,
            String embeddingModel, String sourceUrl, List<String> tags, String summary, List<TocEntry> toc) {
        public DocumentView {
            tags = tags == null ? List.of() : List.copyOf(tags);
            summary = summary == null ? "" : summary;
            toc = toc == null ? List.of() : List.copyOf(toc);
        }

        public DocumentView(long id, String kbKey, String name, String mimeType, long sizeBytes, String status,
                String errorMessage, int chunkCount, Instant createdAt, Instant indexedAt, boolean duplicated,
                String embeddingModel, String sourceUrl, List<String> tags) {
            this(id, kbKey, name, mimeType, sizeBytes, status, errorMessage, chunkCount, createdAt, indexedAt,
                    duplicated, embeddingModel, sourceUrl, tags, "", List.of());
        }

        public DocumentView(long id, String kbKey, String name, String mimeType, long sizeBytes, String status,
                String errorMessage, int chunkCount, Instant createdAt, Instant indexedAt) {
            this(id, kbKey, name, mimeType, sizeBytes, status, errorMessage, chunkCount, createdAt, indexedAt,
                    false, null, null, List.of(), "", List.of());
        }
    }

    record SearchHit(long chunkId, long documentId, String documentName, String anchor, String snippet,
            double score) {}

    record CitationView(long id, long kbId, long documentId, long chunkId, int rankNo, double score,
            String documentName, String anchor, String snippet, String kbName, String sourceUrl, boolean stale) {
        public CitationView(long id, long kbId, long documentId, long chunkId, int rankNo, double score,
                String documentName, String anchor, String snippet) {
            this(id, kbId, documentId, chunkId, rankNo, score, documentName, anchor, snippet, null, null, false);
        }
    }

    record EmbeddingView(long id, String name, String baseUrl, String model, Integer dimensions,
            boolean hasApiKey, boolean enabled, boolean isDefault) {
        public EmbeddingView(long id, String name, String baseUrl, String model, Integer dimensions,
                boolean hasApiKey, boolean enabled) {
            this(id, name, baseUrl, model, dimensions, hasApiKey, enabled, true);
        }
    }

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

    record ChunkView(long id, int ordinal, String anchor, String text, int tokenCount, boolean hasEmbedding,
            String headingPath, String parentText) {
        public ChunkView(long id, int ordinal, String anchor, String text, int tokenCount, boolean hasEmbedding) {
            this(id, ordinal, anchor, text, tokenCount, hasEmbedding, null, null);
        }
    }

    record EmbeddingTestResult(boolean ok, String message, long latencyMs) {}

    PageResult<KnowledgeBaseView> listBases(long workspaceId, PageQuery query);

    KnowledgeBaseView createBase(long workspaceId, long actorId, String key, String name, String description,
            Boolean enabled);

    default KnowledgeBaseView createBase(long workspaceId, long actorId, String key, String name, String description,
            Boolean enabled, Long embeddingProfileId) {
        return createBase(workspaceId, actorId, key, name, description, enabled);
    }

    KnowledgeBaseView updateBase(long workspaceId, String kbKey, String name, String description, Boolean enabled);

    /** embeddingProfileId：null=不变，0=清除绑定（回到工作区默认），>0=绑定指定 Profile。 */
    default KnowledgeBaseView updateBase(long workspaceId, String kbKey, String name, String description,
            Boolean enabled, Long embeddingProfileId) {
        return updateBase(workspaceId, kbKey, name, description, enabled);
    }

    void deleteBase(long workspaceId, String kbKey);

    PageResult<DocumentView> listDocuments(long workspaceId, String kbKey, PageQuery query);

    DocumentView uploadDocument(long workspaceId, long actorId, String kbKey, String fileName, String mimeType,
            byte[] bytes);

    default DocumentView uploadDocument(long workspaceId, long actorId, String kbKey, String fileName,
            String mimeType, byte[] bytes, boolean force) {
        return uploadDocument(workspaceId, actorId, kbKey, fileName, mimeType, bytes);
    }

    DocumentView reindexDocument(long workspaceId, String kbKey, long documentId);

    int reindexBase(long workspaceId, String kbKey);

    List<ChunkView> listChunks(long workspaceId, String kbKey, long documentId);

    void deleteDocument(long workspaceId, String kbKey, long documentId);

    default DocumentView updateDocumentTags(long workspaceId, String kbKey, long documentId, List<String> tags) {
        throw new UnsupportedOperationException("当前知识库模块不支持修改文档标签");
    }

    default DocumentFile downloadDocument(long workspaceId, String kbKey, long documentId) {
        throw new UnsupportedOperationException("当前知识库模块不支持下载原文");
    }

    record DocumentFile(String fileName, String contentType, byte[] content) {}

    List<SearchHit> search(long workspaceId, String kbKey, String query, int topK);

    /** 带标签过滤的检索（tags 为空表示不过滤；多个标签按 AND 语义）。 */
    default List<SearchHit> search(long workspaceId, String kbKey, String query, int topK, List<String> tags) {
        return search(workspaceId, kbKey, query, topK);
    }

    default SearchDebugView searchDebug(long workspaceId, String kbKey, String query, int topK, Integer mode) {
        throw new UnsupportedOperationException("当前知识库模块不支持检索调试");
    }

    default SearchDebugView searchDebug(long workspaceId, String kbKey, String query, int topK, Integer mode,
            List<String> tags) {
        return searchDebug(workspaceId, kbKey, query, topK, mode);
    }

    // ---------- 知识组织层 P0：分块编辑与修订回滚 ----------

    record ChunkRevisionView(int revisionNo, String text, String anchor, String headingPath, String parentText,
            String contentHash, Instant createdAt, Long createdBy) {}

    default ChunkView updateChunk(long workspaceId, long actorId, String kbKey, long chunkId, String text) {
        throw new UnsupportedOperationException("当前知识库模块不支持编辑分块");
    }

    default List<ChunkRevisionView> listChunkRevisions(long workspaceId, String kbKey, long chunkId) {
        return List.of();
    }

    default ChunkView rollbackChunk(long workspaceId, long actorId, String kbKey, long chunkId, int revisionNo) {
        throw new UnsupportedOperationException("当前知识库模块不支持回滚分块");
    }

    record SearchDebugCandidate(long chunkId, long documentId, String documentName, String anchor, String snippet,
            int lexicalRank, int vectorRank, double fusedScore, Double judgeScore, int finalRank, boolean injected) {}

    record SearchDebugView(int mode, int rounds, int candidateCount, int judgedCount, long latencyMs,
            List<String> variants, List<String> hops, List<SearchDebugCandidate> candidates) {}

    EmbeddingView getEmbedding(long workspaceId);

    EmbeddingView saveEmbedding(long workspaceId, EmbeddingInput input);

    EmbeddingTestResult testEmbedding(long workspaceId, EmbeddingInput input);

    /** 用工作区默认 Embedding 服务把文本向量化（供轻量路由复用）；未配置或调用失败返回 null，不抛异常。 */
    float[] embedText(long workspaceId, String text);

    List<CitationView> listCitations(long workspaceId, long runId);

    // ---------- 多 Embedding Profile（知识库 v2，P3） ----------

    default List<EmbeddingView> listEmbeddingProfiles(long workspaceId) {
        EmbeddingView view = getEmbedding(workspaceId);
        return view == null ? List.of() : List.of(view);
    }

    /** id 为空=新增，非空=修改指定 Profile。 */
    default EmbeddingView saveEmbeddingProfile(long workspaceId, Long id, EmbeddingInput input) {
        return saveEmbedding(workspaceId, input);
    }

    default void deleteEmbeddingProfile(long workspaceId, long id) {
        throw new UnsupportedOperationException("当前知识库模块不支持删除 Embedding 配置");
    }

    // ---------- rc.3 Phase 3：召回评测与文档源同步 ----------

    record EvalCaseInput(String query, String expectedDocumentName) {}

    record EvalCaseResult(String query, String expectedDocumentName, boolean top1Hit, boolean recallHit, int rank,
            List<SearchHit> hits) {}

    record EvalResult(int total, double top1Accuracy, double recall, double mrr, List<EvalCaseResult> cases) {}

    record KnowledgeSourceView(long id, long kbId, String name, String connectorType, String configJson,
            String status, String lastError, Instant lastSyncAt, int lastSyncedCount, Instant createdAt,
            List<String> configuredSecrets, int syncIntervalMinutes, Instant nextSyncAt) {
        public KnowledgeSourceView {
            configuredSecrets = configuredSecrets == null ? List.of() : List.copyOf(configuredSecrets);
        }

        public KnowledgeSourceView(long id, long kbId, String name, String connectorType, String configJson,
                String status, String lastError, Instant lastSyncAt, int lastSyncedCount, Instant createdAt,
                List<String> configuredSecrets) {
            this(id, kbId, name, connectorType, configJson, status, lastError, lastSyncAt, lastSyncedCount,
                    createdAt, configuredSecrets, 0, null);
        }
    }

    record SourceSyncResult(int synced, String status, String lastError) {}

    EvalResult evaluate(long workspaceId, String kbKey, List<EvalCaseInput> cases, int topK);

    List<KnowledgeSourceView> listSources(long workspaceId, String kbKey);

    KnowledgeSourceView createSource(long workspaceId, long actorId, String kbKey, String name,
            String connectorType, String config, Map<String, String> secrets);

    default KnowledgeSourceView createSource(long workspaceId, long actorId, String kbKey, String name,
            String connectorType, String config, Map<String, String> secrets, Integer syncIntervalMinutes) {
        return createSource(workspaceId, actorId, kbKey, name, connectorType, config, secrets);
    }

    default KnowledgeSourceView updateSource(long workspaceId, String kbKey, long sourceId, SourceUpdateInput input) {
        throw new UnsupportedOperationException("当前知识库模块不支持修改文档源");
    }

    record SourceUpdateInput(String name, String config, Map<String, String> secrets, Integer syncIntervalMinutes) {}

    void deleteSource(long workspaceId, String kbKey, long sourceId);

    SourceSyncResult syncSource(long workspaceId, long actorId, String kbKey, long sourceId);

    default List<SourceRunView> listSourceRuns(long workspaceId, String kbKey, long sourceId) {
        return List.of();
    }

    record SourceRunView(long id, String trigger, String status, int synced, int skipped, int archived,
            String error, Instant startedAt, Instant finishedAt) {}

    // ---------- 知识库 v2（P1）：评测集、知识缺口、检索调试 ----------

    record EvalSetView(long id, String name, List<EvalCaseInput> cases, Instant createdAt, Instant updatedAt) {}

    record EvalSetInput(String name, List<EvalCaseInput> cases) {}

    record EvalRunView(long id, long setId, int mode, int topK, int total, double top1Accuracy, double recall,
            double mrr, Instant createdAt, List<EvalCaseResult> cases) {}

    record GapView(String query, long count, double maxTopScore, Instant lastSeenAt) {}

    default List<EvalSetView> listEvalSets(long workspaceId, String kbKey) {
        return List.of();
    }

    default EvalSetView createEvalSet(long workspaceId, long actorId, String kbKey, EvalSetInput input) {
        throw new UnsupportedOperationException("当前知识库模块不支持评测集");
    }

    default EvalSetView updateEvalSet(long workspaceId, String kbKey, long setId, EvalSetInput input) {
        throw new UnsupportedOperationException("当前知识库模块不支持评测集");
    }

    default void deleteEvalSet(long workspaceId, String kbKey, long setId) {
        throw new UnsupportedOperationException("当前知识库模块不支持评测集");
    }

    default EvalRunView runEvalSet(long workspaceId, long actorId, String kbKey, long setId) {
        throw new UnsupportedOperationException("当前知识库模块不支持评测集");
    }

    default List<EvalRunView> listEvalRuns(long workspaceId, String kbKey, long setId) {
        return List.of();
    }

    default List<GapView> listGaps(long workspaceId, String kbKey, int days, int limit) {
        return List.of();
    }

    // ---------- 知识库 v2（P2/P3）：成员可见知识库、分块读取、访问令牌 ----------

    record BaseBrief(String key, String name, String description) {}

    record ChunkDetail(long chunkId, long documentId, String kbKey, String kbName, String documentName, String anchor,
            String text, String parentText, String headingPath, String sourceUrl) {}

    record DocumentChunk(long chunkId, int ordinal, String anchor, String headingPath, String text,
            String parentText) {}

    record DocumentReadView(long documentId, String kbKey, String documentName, String summary,
            List<TocEntry> toc, List<DocumentChunk> chunks) {}

    record SearchSnippet(long chunkId, long documentId, String documentName, String anchor, String snippet,
            String sourceUrl, double score) {}

    default List<BaseBrief> listVisibleBases(long workspaceId, Long userId) {
        return List.of();
    }

    /** 访问令牌作用域的检索（MCP / 开放查询）：kbKeys 为 null 表示全部启用知识库。 */
    default List<SearchSnippet> searchScoped(long workspaceId, String query, int topK, List<String> kbKeys) {
        throw new UnsupportedOperationException("当前知识库模块不支持访问令牌检索");
    }

    default List<SearchSnippet> searchScoped(long workspaceId, String query, int topK, List<String> kbKeys,
            List<String> tags) {
        return searchScoped(workspaceId, query, topK, kbKeys);
    }

    /** 按文档读取摘要、章节目录与分块（section 非空时按 anchor/headingPath 模糊过滤）。 */
    default DocumentReadView readDocument(long workspaceId, long documentId, List<String> kbKeys, String section) {
        throw new UnsupportedOperationException("当前知识库模块不支持按文档读取");
    }

    default ChunkDetail fetchChunk(long workspaceId, long chunkId, List<String> kbKeys) {
        throw new UnsupportedOperationException("当前知识库模块不支持按分块读取");
    }

    // ---------- 知识库 Wiki 知识编译（rc.5，ADR-0065） ----------

    record WikiSourceRef(long documentId, String documentName, String anchor) {}

    record WikiPageView(long id, String slug, String title, String contentMd, List<WikiSourceRef> sourceRefs,
            String status, int versionNo, Instant updatedAt) {
        public WikiPageView {
            sourceRefs = sourceRefs == null ? List.of() : List.copyOf(sourceRefs);
            contentMd = contentMd == null ? "" : contentMd;
            status = status == null ? "PUBLISHED" : status;
        }
    }

    record WikiRevisionView(int versionNo, String title, String contentMd, List<WikiSourceRef> sourceRefs,
            Instant createdAt, Long createdBy) {
        public WikiRevisionView {
            sourceRefs = sourceRefs == null ? List.of() : List.copyOf(sourceRefs);
            contentMd = contentMd == null ? "" : contentMd;
        }
    }

    record WikiCompileResult(int created, int updated, int skipped, int total) {}

    default List<WikiPageView> listWikiPages(long workspaceId, String kbKey) {
        return List.of();
    }

    default WikiPageView getWikiPage(long workspaceId, String kbKey, String slug) {
        throw new UnsupportedOperationException("当前知识库模块不支持 Wiki 页面");
    }

    default WikiCompileResult compileWiki(long workspaceId, long actorId, String kbKey) {
        throw new UnsupportedOperationException("当前知识库模块不支持 Wiki 编译");
    }

    default WikiPageView updateWikiPage(long workspaceId, long actorId, String kbKey, String slug, String title,
            String contentMd) {
        throw new UnsupportedOperationException("当前知识库模块不支持编辑 Wiki 页面");
    }

    default List<WikiRevisionView> listWikiRevisions(long workspaceId, String kbKey, String slug) {
        return List.of();
    }

    default WikiPageView rollbackWikiPage(long workspaceId, long actorId, String kbKey, String slug, int versionNo) {
        throw new UnsupportedOperationException("当前知识库模块不支持回滚 Wiki 页面");
    }

    record KnowledgeTokenCreated(long id, String name, String tokenPrefix, String token, List<String> kbKeys,
            Instant createdAt, Instant expiresAt) {}

    record KnowledgeTokenView(long id, String name, String tokenPrefix, List<String> kbKeys, boolean enabled,
            Instant lastUsedAt, Instant expiresAt, Instant createdAt, List<String> tools, int rateLimitPerMinute) {
        public KnowledgeTokenView(long id, String name, String tokenPrefix, List<String> kbKeys, boolean enabled,
                Instant lastUsedAt, Instant expiresAt, Instant createdAt) {
            this(id, name, tokenPrefix, kbKeys, enabled, lastUsedAt, expiresAt, createdAt, null, 0);
        }
    }

    record TokenPrincipal(long tokenId, long workspaceId, List<String> kbKeys, List<String> tools,
            int rateLimitPerMinute) {
        public TokenPrincipal(long tokenId, long workspaceId, List<String> kbKeys) {
            this(tokenId, workspaceId, kbKeys, null, 0);
        }
    }

    default KnowledgeTokenCreated createToken(long workspaceId, long actorId, String name, List<String> kbKeys,
            Instant expiresAt) {
        throw new UnsupportedOperationException("当前知识库模块不支持访问令牌");
    }

    /** tools 为空/null 表示允许全部 MCP 工具；rateLimitPerMinute=0 表示不限流。 */
    default KnowledgeTokenCreated createToken(long workspaceId, long actorId, String name, List<String> kbKeys,
            Instant expiresAt, List<String> tools, int rateLimitPerMinute) {
        return createToken(workspaceId, actorId, name, kbKeys, expiresAt);
    }

    default List<KnowledgeTokenView> listTokens(long workspaceId) {
        return List.of();
    }

    default void revokeToken(long workspaceId, long tokenId) {
        throw new UnsupportedOperationException("当前知识库模块不支持访问令牌");
    }

    /** 校验访问令牌（只比对 SHA-256 哈希）；无效/过期/停用返回 null。 */
    default TokenPrincipal authenticateToken(String token) {
        return null;
    }
}
