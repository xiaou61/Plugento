package io.github.xiaou61.plugento.knowledge;

import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.acl.AclApi;
import io.github.xiaou61.plugento.kernel.api.acl.AclEntryView;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.knowledge.KnowledgeApi;
import io.github.xiaou61.plugento.kernel.api.security.SecretCipher;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import io.github.xiaou61.plugento.knowledge.parse.AsrClient;
import io.github.xiaou61.plugento.knowledge.parse.DocumentParser;
import io.github.xiaou61.plugento.knowledge.parse.EmbeddingClient;
import io.github.xiaou61.plugento.knowledge.parse.OcrClient;
import io.github.xiaou61.plugento.knowledge.parse.TextChunker;
import io.github.xiaou61.plugento.knowledge.persistence.EmbeddingProfileMapper;
import io.github.xiaou61.plugento.knowledge.persistence.EmbeddingProfileRow;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeApiTokenMapper;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeApiTokenRow;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeBaseMapper;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeBaseRow;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeChunkMapper;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeChunkRevisionMapper;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeChunkRevisionRow;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeChunkRow;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeCitationMapper;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeCitationRow;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeDocumentMapper;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeDocumentRow;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeEvalRunMapper;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeEvalRunRow;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeEvalSetMapper;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeEvalSetRow;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeRetrievalLogMapper;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeSourceMapper;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeSourceRow;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeSourceRunMapper;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeSourceRunRow;
import io.github.xiaou61.plugento.knowledge.retrieve.KnowledgeHit;
import io.github.xiaou61.plugento.knowledge.retrieve.RetrievalPipeline;
import io.github.xiaou61.plugento.knowledge.vector.VectorIndex;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/** 知识库核心服务：知识库/文档管理、解析分块与索引作业、Embedding 配置、引用、评测集、文档源同步与访问令牌。 */
@Service
public class KnowledgeService implements KnowledgeApi {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeService.class);
    private static final Pattern KB_KEY = Pattern.compile("^[a-z0-9][a-z0-9-]{1,63}$");
    private static final int MAX_SYNC_INTERVAL_MINUTES = 10080;
    private static final int RETRIEVAL_LOG_RETENTION_DAYS = 30;

    private final KnowledgeBaseMapper baseMapper;
    private final KnowledgeDocumentMapper documentMapper;
    private final KnowledgeChunkMapper chunkMapper;
    private final KnowledgeCitationMapper citationMapper;
    private final EmbeddingProfileMapper embeddingMapper;
    private final SecretCipher secretCipher;
    private final PlatformSettingsApi settingsApi;
    private final VectorIndex vectorIndex;
    private final OcrClient ocrClient;
    private final AsrClient asrClient;
    private final EmbeddingSupport embeddingSupport;
    private final RetrievalPipeline pipeline;
    private final KnowledgeChunkStore chunkStore;
    private final IndexSignal indexSignal;
    private final KnowledgeSourceMapper sourceMapper;
    private final KnowledgeSourceRunMapper sourceRunMapper;
    private final KnowledgeRetrievalLogMapper retrievalLogMapper;
    private final KnowledgeEvalSetMapper evalSetMapper;
    private final KnowledgeEvalRunMapper evalRunMapper;
    private final KnowledgeApiTokenMapper tokenMapper;
    private final KnowledgeChunkRevisionMapper revisionMapper;
    private final KnowledgeWikiService wikiService;
    private final DocumentSourceConnector sourceConnector;
    private final AclApi aclApi;
    private final Path storageRoot;
    private final SecureRandom random = new SecureRandom();

    public KnowledgeService(KnowledgeBaseMapper baseMapper, KnowledgeDocumentMapper documentMapper,
            KnowledgeChunkMapper chunkMapper, KnowledgeCitationMapper citationMapper,
            EmbeddingProfileMapper embeddingMapper, SecretCipher secretCipher, PlatformSettingsApi settingsApi,
            VectorIndex vectorIndex, OcrClient ocrClient, AsrClient asrClient,
            EmbeddingSupport embeddingSupport, RetrievalPipeline pipeline, KnowledgeChunkStore chunkStore,
            IndexSignal indexSignal, KnowledgeSourceMapper sourceMapper,
            KnowledgeSourceRunMapper sourceRunMapper, KnowledgeRetrievalLogMapper retrievalLogMapper,
            KnowledgeEvalSetMapper evalSetMapper, KnowledgeEvalRunMapper evalRunMapper,
            KnowledgeApiTokenMapper tokenMapper, KnowledgeChunkRevisionMapper revisionMapper,
            KnowledgeWikiService wikiService, DocumentSourceConnector sourceConnector, AclApi aclApi,
            @Value("${plugento.knowledge.dir:data/knowledge}") String storageDir) {
        this.baseMapper = baseMapper;
        this.documentMapper = documentMapper;
        this.chunkMapper = chunkMapper;
        this.citationMapper = citationMapper;
        this.embeddingMapper = embeddingMapper;
        this.secretCipher = secretCipher;
        this.settingsApi = settingsApi;
        this.vectorIndex = vectorIndex;
        this.ocrClient = ocrClient;
        this.asrClient = asrClient;
        this.embeddingSupport = embeddingSupport;
        this.pipeline = pipeline;
        this.chunkStore = chunkStore;
        this.indexSignal = indexSignal;
        this.sourceMapper = sourceMapper;
        this.sourceRunMapper = sourceRunMapper;
        this.retrievalLogMapper = retrievalLogMapper;
        this.evalSetMapper = evalSetMapper;
        this.evalRunMapper = evalRunMapper;
        this.tokenMapper = tokenMapper;
        this.revisionMapper = revisionMapper;
        this.wikiService = wikiService;
        this.sourceConnector = sourceConnector;
        this.aclApi = aclApi;
        this.storageRoot = Path.of(storageDir).toAbsolutePath().normalize();
    }

    // ---------- 知识库 ----------

    @Override
    public PageResult<KnowledgeBaseView> listBases(long workspaceId, PageQuery query) {
        List<KnowledgeBaseView> items = baseMapper.listByWorkspace(workspaceId).stream().map(this::toBaseView).toList();
        return PageResult.slice(items, query);
    }

    @Override
    @Transactional
    public KnowledgeBaseView createBase(long workspaceId, long actorId, String key, String name, String description,
            Boolean enabled) {
        return createBase(workspaceId, actorId, key, name, description, enabled, null);
    }

    @Override
    @Transactional
    public KnowledgeBaseView createBase(long workspaceId, long actorId, String key, String name, String description,
            Boolean enabled, Long embeddingProfileId) {
        String kbKey = key == null ? "" : key.trim();
        if (!KB_KEY.matcher(kbKey).matches()) {
            throw new IllegalArgumentException("知识库 key 必须为小写字母、数字与连字符（2~64 位）");
        }
        if (baseMapper.findByKey(workspaceId, kbKey).isPresent()) {
            throw new IllegalArgumentException("知识库 key 已存在：" + kbKey);
        }
        if (embeddingProfileId != null && embeddingProfileId > 0) {
            embeddingMapper.findById(embeddingProfileId, workspaceId)
                    .orElseThrow(() -> new IllegalArgumentException("Embedding 配置不存在：" + embeddingProfileId));
        }
        String cleanName = requireText(name, "name", 100);
        Instant now = Instant.now();
        KnowledgeBaseRow row = new KnowledgeBaseRow();
        row.workspaceId = workspaceId;
        row.kbKey = kbKey;
        row.name = cleanName;
        row.description = Utils.truncateOrNull(description, 500);
        row.enabled = enabled == null || enabled;
        row.embeddingProfileId = embeddingProfileId == null || embeddingProfileId <= 0 ? null : embeddingProfileId;
        row.createdBy = actorId;
        row.createdAt = now;
        row.updatedAt = now;
        baseMapper.insert(row);
        Map<String, Object> after = snapshot(row);
        after.put("id", row.id);
        AuditChanges.record(null, after);
        return toBaseView(row);
    }

    @Override
    @Transactional
    public KnowledgeBaseView updateBase(long workspaceId, String kbKey, String name, String description,
            Boolean enabled) {
        return updateBase(workspaceId, kbKey, name, description, enabled, null);
    }

    @Override
    @Transactional
    public KnowledgeBaseView updateBase(long workspaceId, String kbKey, String name, String description,
            Boolean enabled, Long embeddingProfileId) {
        KnowledgeBaseRow row = requireBase(workspaceId, kbKey);
        Map<String, Object> before = snapshot(row);
        if (name != null) {
            row.name = requireText(name, "name", 100);
        }
        if (description != null) {
            row.description = Utils.truncateOrNull(description, 500);
        }
        if (enabled != null) {
            row.enabled = enabled;
        }
        if (embeddingProfileId != null) {
            if (embeddingProfileId == 0) {
                row.embeddingProfileId = null;
            } else {
                embeddingMapper.findById(embeddingProfileId, workspaceId)
                        .orElseThrow(() -> new IllegalArgumentException("Embedding 配置不存在：" + embeddingProfileId));
                row.embeddingProfileId = embeddingProfileId;
            }
        }
        row.updatedAt = Instant.now();
        baseMapper.update(row);
        AuditChanges.record(before, snapshot(row));
        return toBaseView(row);
    }

    @Override
    @Transactional
    public void deleteBase(long workspaceId, String kbKey) {
        KnowledgeBaseRow row = requireBase(workspaceId, kbKey);
        Map<String, Object> before = snapshot(row);
        int offset = 0;
        for (;;) {
            List<KnowledgeDocumentRow> docs = documentMapper.listPage(workspaceId, row.id, 1000, offset);
            if (docs.isEmpty()) {
                break;
            }
            for (KnowledgeDocumentRow doc : docs) {
                deleteStoredFile(doc.storedPath);
                clearDocumentAcl(workspaceId, doc.id);
            }
            if (docs.size() < 1000) {
                break;
            }
            offset += docs.size();
        }
        revisionMapper.deleteByKb(workspaceId, row.id);
        wikiService.deleteByKb(workspaceId, row.id);
        chunkMapper.deleteByKb(row.id, workspaceId);
        documentMapper.deleteByKb(row.id, workspaceId);
        baseMapper.delete(row.id, workspaceId);
        AuditChanges.record(before, null);
    }

    private void clearDocumentAcl(long workspaceId, long documentId) {
        if (aclApi == null) {
            return;
        }
        try {
            for (AclEntryView entry : aclApi.list(workspaceId, "knowledge_document", documentId)) {
                aclApi.revoke(workspaceId, "knowledge_document", documentId, entry.id());
            }
        } catch (RuntimeException ignored) {
            // ACL 清理失败不阻塞文档删除
        }
    }

    private KnowledgeBaseRow requireBase(long workspaceId, String kbKey) {
        return baseMapper.findByKey(workspaceId, kbKey)
                .orElseThrow(() -> new NotFoundException("知识库不存在：" + kbKey));
    }

    // ---------- 文档 ----------

    @Override
    public PageResult<DocumentView> listDocuments(long workspaceId, String kbKey, PageQuery query) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        List<DocumentView> items = documentMapper.listPage(workspaceId, base.id, query.size(),
                (long) (query.page() - 1) * query.size()).stream()
                .map(doc -> toDocumentView(doc, base.kbKey, false)).toList();
        return new PageResult<>(items, documentMapper.countByKb(workspaceId, base.id), query.page(), query.size());
    }

    @Override
    public DocumentView uploadDocument(long workspaceId, long actorId, String kbKey, String fileName, String mimeType,
            byte[] bytes) {
        return uploadDocument(workspaceId, actorId, kbKey, fileName, mimeType, bytes, false);
    }

    @Override
    public DocumentView uploadDocument(long workspaceId, long actorId, String kbKey, String fileName, String mimeType,
            byte[] bytes, boolean force) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        if (bytes == null || bytes.length == 0) {
            throw new IllegalArgumentException("文件内容为空");
        }
        int maxDocMb = settingsApi.getInt(workspaceId, "knowledge.maxDocMB");
        if (bytes.length > maxDocMb * 1024L * 1024L) {
            throw new IllegalArgumentException("文档不能超过 " + maxDocMb + "MB");
        }
        String checksum = Utils.sha256Hex(bytes);
        if (!force) {
            KnowledgeDocumentRow existing = documentMapper.findByChecksum(workspaceId, base.id, checksum).orElse(null);
            if (existing != null) {
                return toDocumentView(existing, base.kbKey, true);
            }
        }
        String name = sanitizeFileName(fileName);
        KnowledgeDocumentRow row = storeAndInsertDocument(workspaceId, actorId, base, name, mimeType, bytes, checksum,
                null, null, null);
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("id", row.id);
        after.put("kbKey", kbKey);
        after.put("name", name);
        after.put("sizeBytes", row.sizeBytes);
        after.put("status", row.status);
        AuditChanges.record(null, after);
        return toDocumentView(row, base.kbKey, false);
    }

    private KnowledgeDocumentRow storeAndInsertDocument(long workspaceId, long actorId, KnowledgeBaseRow base,
            String name, String mimeType, byte[] bytes, String checksum, Long sourceId, String externalId,
            String sourceUrl) {
        Instant now = Instant.now();
        Path stored = storageRoot.resolve(String.valueOf(workspaceId)).resolve(String.valueOf(base.id))
                .resolve(java.util.UUID.randomUUID().toString().replace("-", "") + "-" + name).normalize();
        if (!stored.startsWith(storageRoot)) {
            throw new IllegalArgumentException("非法文件名");
        }
        try {
            Files.createDirectories(stored.getParent());
            Files.write(stored, bytes, StandardOpenOption.CREATE_NEW);
        } catch (IOException e) {
            throw new IllegalStateException("保存文档失败：" + e.getMessage());
        }
        KnowledgeDocumentRow row = new KnowledgeDocumentRow();
        row.workspaceId = workspaceId;
        row.kbId = base.id;
        row.name = name;
        row.mimeType = Utils.truncateOrNull(mimeType, 100);
        row.sizeBytes = (long) bytes.length;
        row.checksumSha256 = checksum;
        row.storedPath = stored.toString();
        row.status = "PENDING";
        row.chunkCount = 0;
        row.sourceId = sourceId;
        row.externalId = externalId;
        row.sourceUrl = sourceUrl;
        row.createdBy = actorId;
        row.createdAt = now;
        row.updatedAt = now;
        documentMapper.insert(row);
        indexSignal.wake();
        return row;
    }

    @Override
    public DocumentView reindexDocument(long workspaceId, String kbKey, long documentId) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        KnowledgeDocumentRow row = requireDocument(workspaceId, base, documentId);
        Instant now = Instant.now();
        documentMapper.markPending(row.id, workspaceId, now);
        row.status = "PENDING";
        row.updatedAt = now;
        indexSignal.wake();
        return toDocumentView(row, base.kbKey, false);
    }

    @Override
    public int reindexBase(long workspaceId, String kbKey) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        int queued = documentMapper.markPendingByKb(workspaceId, base.id, Instant.now());
        indexSignal.wake();
        return queued;
    }

    @Override
    public List<ChunkView> listChunks(long workspaceId, String kbKey, long documentId) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        KnowledgeDocumentRow row = requireDocument(workspaceId, base, documentId);
        return chunkMapper.listByDocument(workspaceId, row.id).stream()
                .map(this::toChunkView)
                .toList();
    }

    private ChunkView toChunkView(KnowledgeChunkRow chunk) {
        boolean hasEmbedding = chunk.hasEmbedding != null
                ? Boolean.TRUE.equals(chunk.hasEmbedding)
                : chunk.embedding != null && chunk.embedding.length > 0;
        return new ChunkView(
                chunk.id == null ? 0 : chunk.id,
                chunk.ordinal == null ? 0 : chunk.ordinal,
                chunk.anchor == null ? "" : chunk.anchor,
                chunk.text == null ? "" : chunk.text,
                chunk.tokenCount == null ? 0 : chunk.tokenCount,
                hasEmbedding,
                chunk.headingPath == null ? "" : chunk.headingPath,
                chunk.parentText == null ? "" : chunk.parentText);
    }

    // ---------- 知识组织层 P0：分块编辑、修订与回滚 ----------

    @Override
    @Transactional
    public ChunkView updateChunk(long workspaceId, long actorId, String kbKey, long chunkId, String text) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        KnowledgeChunkRow chunk = requireChunk(workspaceId, base, chunkId);
        KnowledgeDocumentRow doc = documentMapper.find(chunk.documentId, workspaceId)
                .orElseThrow(() -> new NotFoundException("文档不存在：" + chunk.documentId));
        String clean = requireText(text, "text", 20000);
        snapshotChunk(chunk, actorId);
        applyChunkContent(base, doc, chunk, clean, chunk.anchor, chunk.headingPath, chunk.parentText);
        return toChunkView(chunk);
    }

    @Override
    public List<ChunkRevisionView> listChunkRevisions(long workspaceId, String kbKey, long chunkId) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        requireChunk(workspaceId, base, chunkId);
        return revisionMapper.listByChunk(workspaceId, chunkId).stream()
                .map(row -> new ChunkRevisionView(
                        row.revisionNo == null ? 0 : row.revisionNo,
                        row.text == null ? "" : row.text,
                        row.anchor == null ? "" : row.anchor,
                        row.headingPath == null ? "" : row.headingPath,
                        row.parentText == null ? "" : row.parentText,
                        row.contentHash == null ? "" : row.contentHash,
                        row.createdAt, row.createdBy))
                .toList();
    }

    @Override
    @Transactional
    public ChunkView rollbackChunk(long workspaceId, long actorId, String kbKey, long chunkId, int revisionNo) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        KnowledgeChunkRow chunk = requireChunk(workspaceId, base, chunkId);
        KnowledgeChunkRevisionRow revision = revisionMapper.find(workspaceId, chunkId, revisionNo)
                .orElseThrow(() -> new NotFoundException("分块修订不存在：" + revisionNo));
        KnowledgeDocumentRow doc = documentMapper.find(chunk.documentId, workspaceId)
                .orElseThrow(() -> new NotFoundException("文档不存在：" + chunk.documentId));
        snapshotChunk(chunk, actorId);
        applyChunkContent(base, doc, chunk, revision.text == null ? "" : revision.text,
                revision.anchor, revision.headingPath, revision.parentText);
        return toChunkView(chunk);
    }

    private KnowledgeChunkRow requireChunk(long workspaceId, KnowledgeBaseRow base, long chunkId) {
        KnowledgeChunkRow chunk = chunkMapper.findAnyById(workspaceId, chunkId);
        if (chunk == null || chunk.kbId == null || !chunk.kbId.equals(base.id)) {
            throw new NotFoundException("知识分块不存在：" + chunkId);
        }
        return chunk;
    }

    private void snapshotChunk(KnowledgeChunkRow chunk, long actorId) {
        KnowledgeChunkRevisionRow rev = new KnowledgeChunkRevisionRow();
        rev.workspaceId = chunk.workspaceId;
        rev.kbId = chunk.kbId;
        rev.documentId = chunk.documentId;
        rev.chunkId = chunk.id;
        rev.revisionNo = revisionMapper.maxRevisionNo(chunk.workspaceId, chunk.id) + 1;
        rev.text = chunk.text == null ? "" : chunk.text;
        rev.anchor = chunk.anchor;
        rev.headingPath = chunk.headingPath;
        rev.parentText = chunk.parentText;
        rev.contentHash = chunk.contentHash;
        rev.createdBy = actorId;
        rev.createdAt = Instant.now();
        revisionMapper.insert(rev);
    }

    private void applyChunkContent(KnowledgeBaseRow base, KnowledgeDocumentRow doc, KnowledgeChunkRow chunk,
            String text, String anchor, String headingPath, String parentText) {
        String indexText = composeIndexText(doc.name, headingPath, text);
        byte[] embedding = null;
        String embeddingModel = null;
        Long embeddingProfileId = null;
        EmbeddingSupport.Profile profile = embeddingSupport.resolve(chunk.workspaceId, base.embeddingProfileId);
        if (profile != null) {
            try {
                List<byte[]> vectors = embeddingSupport.embedTexts(profile, List.of(indexText));
                embedding = vectors.get(0);
                embeddingModel = profile.model();
                embeddingProfileId = profile.id();
            } catch (Exception e) {
                String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                throw new IllegalStateException("分块向量化失败：" + message);
            }
        }
        chunk.text = text;
        chunk.indexText = indexText;
        chunk.anchor = anchor;
        chunk.headingPath = headingPath;
        chunk.parentText = parentText;
        chunk.contentHash = Utils.sha256Hex(text);
        chunk.tokenCount = TextChunker.estimateTokens(text);
        chunk.embedding = embedding;
        chunk.embeddingModel = embeddingModel;
        chunk.embeddingProfileId = embeddingProfileId;
        chunkMapper.updateContent(chunk);
        documentMapper.touchUpdated(doc.id, doc.workspaceId, Instant.now());
        syncDocumentVectors(chunk.workspaceId, chunk.kbId, chunk.documentId);
    }

    private void syncDocumentVectors(long workspaceId, long kbId, long documentId) {
        try {
            List<VectorIndex.Entry> entries = new ArrayList<>();
            for (KnowledgeChunkRow row : chunkMapper.listWithEmbeddingByDocument(workspaceId, documentId)) {
                if (row.id != null && row.embedding != null && row.embedding.length > 0) {
                    entries.add(new VectorIndex.Entry(row.id, EmbeddingClient.fromBytes(row.embedding)));
                }
            }
            if (!entries.isEmpty()) {
                vectorIndex.upsert(workspaceId, kbId, documentId, entries);
            }
        } catch (RuntimeException e) {
            log.warn("同步外部向量索引失败（doc={}）：{}", documentId, e.getMessage());
        }
    }

    @Override
    @Transactional
    public void deleteDocument(long workspaceId, String kbKey, long documentId) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        KnowledgeDocumentRow row = requireDocument(workspaceId, base, documentId);
        removeDocumentRow(workspaceId, kbKey, row);
    }

    private void removeDocumentRow(long workspaceId, String kbKey, KnowledgeDocumentRow row) {
        clearDocumentAcl(workspaceId, row.id);
        revisionMapper.deleteByDocument(workspaceId, row.id);
        wikiService.deleteDocumentPage(workspaceId, row.kbId, row.id);
        chunkMapper.deleteByDocument(row.id, workspaceId);
        pipeline.invalidateWorkspace(workspaceId);
        documentMapper.delete(row.id, workspaceId);
        vectorIndex.deleteDocument(workspaceId, row.id);
        deleteStoredFile(row.storedPath);
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("id", row.id);
        before.put("kbKey", kbKey);
        before.put("name", row.name);
        AuditChanges.record(before, null);
    }

    @Override
    public DocumentView updateDocumentTags(long workspaceId, String kbKey, long documentId, List<String> tags) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        KnowledgeDocumentRow row = requireDocument(workspaceId, base, documentId);
        List<String> clean = normalizeTags(tags);
        documentMapper.updateTags(row.id, workspaceId, Utils.stringifyOrFallback(clean, "[]"), Instant.now());
        row.tagsJson = Utils.stringifyOrFallback(clean, "[]");
        return toDocumentView(row, base.kbKey, false);
    }

    @Override
    public DocumentFile downloadDocument(long workspaceId, String kbKey, long documentId) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        KnowledgeDocumentRow row = requireDocument(workspaceId, base, documentId);
        if (row.storedPath == null) {
            throw new NotFoundException("文档原文件不存在：" + documentId);
        }
        Path path = Path.of(row.storedPath).normalize();
        if (!path.startsWith(storageRoot) || !Files.isRegularFile(path)) {
            throw new NotFoundException("文档原文件不存在：" + documentId);
        }
        try {
            byte[] bytes = Files.readAllBytes(path);
            String contentType = row.mimeType == null || row.mimeType.isBlank()
                    ? "application/octet-stream" : row.mimeType;
            return new DocumentFile(row.name, contentType, bytes);
        } catch (IOException e) {
            throw new IllegalStateException("读取文档原文件失败");
        }
    }

    private KnowledgeDocumentRow requireDocument(long workspaceId, KnowledgeBaseRow base, long documentId) {
        KnowledgeDocumentRow row = documentMapper.find(documentId, workspaceId)
                .orElseThrow(() -> new NotFoundException("文档不存在：" + documentId));
        if (!row.kbId.equals(base.id)) {
            throw new NotFoundException("文档不存在：" + documentId);
        }
        return row;
    }

    private static List<String> normalizeTags(List<String> tags) {
        List<String> out = new ArrayList<>();
        if (tags == null) {
            return out;
        }
        for (String tag : tags) {
            String value = tag == null ? "" : tag.trim();
            if (value.isEmpty() || value.length() > 40) {
                continue;
            }
            if (!out.contains(value) && out.size() < 20) {
                out.add(value);
            }
        }
        return out;
    }

    // ---------- 索引 worker 接口 ----------

    public List<KnowledgeDocumentRow> listUnfinishedDocuments() {
        return documentMapper.listUnfinished();
    }

    /** 认领并处理一篇待索引文档；被其他实例先认领时返回 false。 */
    public boolean processIndexJob(long workspaceId, long documentId) {
        Instant now = Instant.now();
        int claimed = documentMapper.claimForIndex(documentId, workspaceId, now, now.minusSeconds(300));
        if (claimed == 0) {
            return false;
        }
        KnowledgeDocumentRow row = documentMapper.find(documentId, workspaceId).orElse(null);
        if (row == null) {
            return true;
        }
        row.status = "PARSING";
        indexDocument(row);
        return true;
    }

    private void indexDocument(KnowledgeDocumentRow row) {
        try {
            row.errorMessage = null;
            row.updatedAt = Instant.now();
            documentMapper.updateStatus(row);
            Path file = Path.of(row.storedPath);
            List<DocumentParser.Section> sections;
            String lowerName = row.name == null ? "" : row.name.toLowerCase(Locale.ROOT);
            if (isImage(lowerName)) {
                String ocrText = ocrClient.recognize(row.name, row.mimeType, Files.readAllBytes(file));
                if (ocrText == null || ocrText.isBlank()) {
                    throw new IllegalArgumentException("OCR 未配置或未识别到文本，无法解析图片文档");
                }
                sections = List.of(new DocumentParser.Section("OCR", "OCR", ocrText));
            } else if (isAudio(lowerName)) {
                List<AsrClient.Segment> segments = asrClient.transcribe(row.name, row.mimeType,
                        Files.readAllBytes(file));
                if (segments == null || segments.isEmpty()) {
                    throw new IllegalArgumentException("ASR 未配置或转写失败，无法解析音频文档");
                }
                sections = asrSections(segments);
            } else {
                sections = DocumentParser.parse(file, row.name);
                long parsedChars = sections.stream()
                        .mapToLong(sec -> sec.text() == null ? 0 : sec.text().strip().length()).sum();
                if (lowerName.endsWith(".pdf") && parsedChars < 20 && ocrClient.configured()) {
                    String ocrText = ocrClient.recognize(row.name, row.mimeType, Files.readAllBytes(file));
                    if (ocrText != null && !ocrText.isBlank()) {
                        sections = List.of(new DocumentParser.Section("OCR", "OCR", ocrText));
                    }
                }
            }
            int chunkMaxChars = settingsApi.getInt(row.workspaceId, "knowledge.chunkMaxChars");
            int chunkOverlap = settingsApi.getInt(row.workspaceId, "knowledge.chunkOverlap");
            List<TextChunker.Chunk> chunks = TextChunker.chunk(sections, chunkMaxChars, chunkOverlap);
            if (chunks.isEmpty()) {
                throw new IllegalArgumentException("未解析到可用文本内容");
            }
            KnowledgeBaseRow base = baseMapper.find(row.kbId, row.workspaceId).orElse(null);
            EmbeddingSupport.Profile profile = embeddingSupport.resolve(row.workspaceId,
                    base == null ? null : base.embeddingProfileId);
            String embeddingModel = null;
            Long embeddingProfileId = null;
            List<byte[]> vectors = null;
            boolean lexicalOnly = true;
            List<String> indexTexts = chunks.stream()
                    .map(chunk -> composeIndexText(row.name, chunk.headingPath(), chunk.text()))
                    .toList();
            if (profile != null) {
                try {
                    row.status = "EMBEDDING";
                    row.updatedAt = Instant.now();
                    documentMapper.updateStatus(row);
                    vectors = embeddingSupport.embedTexts(profile, indexTexts);
                    embeddingModel = profile.model();
                    embeddingProfileId = profile.id();
                    lexicalOnly = false;
                } catch (Exception e) {
                    log.warn("知识文档向量化失败，降级为关键词索引（doc={}）：{}", row.id, e.getMessage());
                    vectors = null;
                    embeddingModel = null;
                    embeddingProfileId = null;
                }
            }
            Instant now = Instant.now();
            List<KnowledgeChunkRow> chunkRows = new ArrayList<>();
            for (int i = 0; i < chunks.size(); i++) {
                TextChunker.Chunk chunk = chunks.get(i);
                KnowledgeChunkRow chunkRow = new KnowledgeChunkRow();
                chunkRow.workspaceId = row.workspaceId;
                chunkRow.kbId = row.kbId;
                chunkRow.documentId = row.id;
                chunkRow.ordinal = i;
                chunkRow.text = chunk.text();
                chunkRow.indexText = indexTexts.get(i);
                chunkRow.tokenCount = chunk.tokenCount();
                chunkRow.anchor = Utils.truncateOrNull(chunk.anchor(), 255);
                chunkRow.headingPath = Utils.truncateOrNull(chunk.headingPath(), 500);
                chunkRow.parentText = chunk.parentText();
                chunkRow.contentHash = Utils.sha256Hex(chunk.text());
                chunkRow.embedding = vectors == null ? null : vectors.get(i);
                chunkRow.embeddingModel = embeddingModel;
                chunkRow.embeddingProfileId = embeddingProfileId;
                chunkRow.createdAt = now;
                chunkRows.add(chunkRow);
            }
            row.summary = buildSummary(sections);
            row.tocJson = Utils.stringifyOrFallback(buildToc(sections), "[]");
            chunkStore.replaceChunks(row, chunkRows, embeddingModel, embeddingProfileId,
                    lexicalOnly ? "READY_LEXICAL" : "READY");
            try {
                if (vectors != null) {
                    List<VectorIndex.Entry> entries = new ArrayList<>();
                    for (int i = 0; i < chunkRows.size(); i++) {
                        entries.add(new VectorIndex.Entry(chunkRows.get(i).id, EmbeddingClient.fromBytes(vectors.get(i))));
                    }
                    vectorIndex.upsert(row.workspaceId, row.kbId, row.id, entries);
                } else {
                    vectorIndex.deleteDocument(row.workspaceId, row.id);
                }
            } catch (RuntimeException e) {
                log.warn("同步外部向量索引失败（doc={}）：{}", row.id, e.getMessage());
            }
        } catch (Exception e) {
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            row.status = "FAILED";
            row.errorMessage = Utils.truncateOrNull(message, 1000);
            row.updatedAt = Instant.now();
            documentMapper.updateStatus(row);
        }
    }

    private static boolean isImage(String lowerName) {
        return lowerName.endsWith(".png") || lowerName.endsWith(".jpg") || lowerName.endsWith(".jpeg")
                || lowerName.endsWith(".webp");
    }

    private static boolean isAudio(String lowerName) {
        return lowerName.endsWith(".mp3") || lowerName.endsWith(".m4a") || lowerName.endsWith(".wav")
                || lowerName.endsWith(".ogg") || lowerName.endsWith(".mp4") || lowerName.endsWith(".webm");
    }

    private static List<DocumentParser.Section> asrSections(List<AsrClient.Segment> segments) {
        List<DocumentParser.Section> out = new ArrayList<>();
        StringBuilder buffer = new StringBuilder();
        String speaker = "";
        long startMs = 0;
        boolean timed = false;
        for (AsrClient.Segment segment : segments) {
            String currentSpeaker = segment.speaker() == null ? "" : segment.speaker().trim();
            boolean segmentTimed = segment.endMs() > 0 || segment.startMs() > 0;
            if (buffer.length() > 0 && (!currentSpeaker.equals(speaker) || buffer.length() > 1500)) {
                out.add(asrSection(buffer, speaker, startMs, timed));
                buffer.setLength(0);
            }
            if (buffer.length() == 0) {
                speaker = currentSpeaker;
                startMs = segment.startMs();
                timed = segmentTimed;
            }
            if (buffer.length() > 0) {
                buffer.append('\n');
            }
            buffer.append(segment.text());
        }
        if (buffer.length() > 0) {
            out.add(asrSection(buffer, speaker, startMs, timed));
        }
        return out;
    }

    private static DocumentParser.Section asrSection(StringBuilder buffer, String speaker, long startMs, boolean timed) {
        String anchor;
        if (timed) {
            anchor = formatMs(startMs) + (speaker.isEmpty() ? "" : " · " + speaker);
        } else {
            anchor = speaker.isEmpty() ? "录音转写" : speaker;
        }
        return new DocumentParser.Section(anchor, "录音转写", buffer.toString());
    }

    private static String formatMs(long ms) {
        long seconds = Math.max(0, ms / 1000);
        long h = seconds / 3600;
        long m = (seconds % 3600) / 60;
        long s = seconds % 60;
        return String.format("%02d:%02d:%02d", h, m, s);
    }

    // ---------- 检索（委托 RetrievalPipeline） ----------

    public List<KnowledgeHit> retrieve(long workspaceId, String query, int topK, List<String> kbKeys) {
        return retrieveWithOutcome(RetrievalPipeline.RetrieveRequest.of(workspaceId, query, topK, kbKeys, List.of(),
                null, RetrievalPipeline.SOURCE_RUN, null, null)).hits();
    }

    public List<KnowledgeHit> retrieve(long workspaceId, String query, int topK, List<String> kbKeys,
            List<String> recentTurns, Long userId, String source, Long runId, Long sessionId) {
        return retrieveWithOutcome(RetrievalPipeline.RetrieveRequest.of(workspaceId, query, topK, kbKeys,
                recentTurns, userId, source, runId, sessionId)).hits();
    }

    public RetrievalPipeline.Outcome retrieveWithOutcome(RetrievalPipeline.RetrieveRequest request) {
        return pipeline.retrieve(request);
    }

    @Override
    public List<SearchHit> search(long workspaceId, String kbKey, String query, int topK) {
        return search(workspaceId, kbKey, query, topK, List.of());
    }

    @Override
    public List<SearchHit> search(long workspaceId, String kbKey, String query, int topK, List<String> tags) {
        List<String> kbKeys = kbKey == null || kbKey.isBlank() ? null : List.of(kbKey);
        if (kbKeys != null) {
            requireBase(workspaceId, kbKey);
        }
        List<KnowledgeHit> hits = pipeline.retrieve(RetrievalPipeline.RetrieveRequest.of(workspaceId, query, topK,
                kbKeys, List.of(), null, RetrievalPipeline.SOURCE_TEST, null, null, tags)).hits();
        return hits.stream().map(this::toSearchHit).toList();
    }

    private SearchHit toSearchHit(KnowledgeHit hit) {
        return new SearchHit(hit.chunkId(), hit.documentId(), hit.documentName(), hit.anchor(),
                Utils.truncateOrNull(hit.injectText(), 500), hit.score());
    }

    @Override
    public SearchDebugView searchDebug(long workspaceId, String kbKey, String query, int topK, Integer mode) {
        return searchDebug(workspaceId, kbKey, query, topK, mode, List.of());
    }

    @Override
    public SearchDebugView searchDebug(long workspaceId, String kbKey, String query, int topK, Integer mode,
            List<String> tags) {
        List<String> kbKeys = null;
        if (kbKey != null && !kbKey.isBlank()) {
            requireBase(workspaceId, kbKey);
            kbKeys = List.of(kbKey);
        }
        RetrievalPipeline.Outcome outcome = pipeline.retrieve(new RetrievalPipeline.RetrieveRequest(workspaceId, query,
                topK, kbKeys, List.of(), null, RetrievalPipeline.SOURCE_TEST, null, null, tags, mode, true));
        RetrievalPipeline.Debug debug = outcome.debug();
        List<SearchDebugCandidate> candidates = debug == null ? List.of() : debug.candidates().stream()
                .map(item -> new SearchDebugCandidate(item.chunkId(), item.documentId(), item.documentName(),
                        item.anchor(), item.snippet(), item.lexicalRank(), item.vectorRank(), item.fusedScore(),
                        item.judgeScore(), item.finalRank(), item.injected()))
                .toList();
        return new SearchDebugView(outcome.mode(), outcome.rounds(), outcome.candidateCount(), outcome.judgedCount(),
                debug == null ? 0 : debug.latencyMs(), debug == null ? List.of() : debug.variants(),
                debug == null ? List.of() : debug.hops(), candidates);
    }

    // ---------- 引用 ----------

    public int nextCitationRank(long workspaceId, long runId) {
        return citationMapper.maxRank(workspaceId, runId) + 1;
    }

    public void recordCitations(long workspaceId, long sessionId, long runId, List<KnowledgeHit> hits) {
        Instant now = Instant.now();
        int rank = nextCitationRank(workspaceId, runId) - 1;
        for (KnowledgeHit hit : hits) {
            rank++;
            KnowledgeBaseRow base = baseMapper.find(hit.kbId(), workspaceId).orElse(null);
            KnowledgeDocumentRow doc = documentMapper.find(hit.documentId(), workspaceId).orElse(null);
            KnowledgeCitationRow row = new KnowledgeCitationRow();
            row.workspaceId = workspaceId;
            row.runId = runId;
            row.sessionId = sessionId;
            row.kbId = hit.kbId();
            row.documentId = hit.documentId();
            row.chunkId = hit.chunkId();
            row.rankNo = rank;
            row.score = hit.score();
            row.documentNameSnapshot = Utils.truncateOrNull(hit.documentName(), 255);
            row.anchorSnapshot = Utils.truncateOrNull(hit.anchor(), 255);
            row.snippetSnapshot = Utils.truncateOrNull(hit.injectText(), 2000);
            row.kbNameSnapshot = base == null ? null : Utils.truncateOrNull(base.name, 100);
            row.sourceUrl = Utils.truncateOrNull(hit.sourceUrl(), 1000);
            row.chunkHash = hit.contentHash();
            row.documentChecksum = doc == null ? null : doc.checksumSha256;
            row.createdAt = now;
            citationMapper.insert(row);
        }
    }

    @Override
    public List<CitationView> listCitations(long workspaceId, long runId) {
        List<KnowledgeCitationRow> rows = citationMapper.listByRun(workspaceId, runId);
        if (rows.isEmpty()) {
            return List.of();
        }
        List<Long> chunkIds = rows.stream().map(row -> row.chunkId).filter(id -> id != null).distinct().toList();
        Map<Long, String> currentHashes = new LinkedHashMap<>();
        if (!chunkIds.isEmpty()) {
            for (KnowledgeChunkRow chunk : chunkMapper.findByIdsAny(workspaceId, chunkIds)) {
                currentHashes.put(chunk.id, chunk.contentHash);
            }
        }
        return rows.stream().map(row -> {
            boolean stale = false;
            if (row.chunkHash != null && !row.chunkHash.isBlank()) {
                String current = currentHashes.get(row.chunkId);
                stale = current == null || !row.chunkHash.equals(current);
            }
            return new CitationView(row.id, row.kbId, row.documentId, row.chunkId, row.rankNo, row.score,
                    row.documentNameSnapshot, row.anchorSnapshot, row.snippetSnapshot, row.kbNameSnapshot,
                    row.sourceUrl, stale);
        }).toList();
    }

    // ---------- Embedding 配置 ----------

    @Override
    public EmbeddingView getEmbedding(long workspaceId) {
        EmbeddingProfileRow row = embeddingMapper.findAny(workspaceId).orElse(null);
        return row == null ? null : toEmbeddingView(row);
    }

    @Override
    @Transactional
    public EmbeddingView saveEmbedding(long workspaceId, EmbeddingInput input) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        String baseUrl = requireHttpUrl(input.baseUrl(), "baseUrl");
        String model = requireText(input.model(), "model", 160);
        String name = input.name() == null || input.name().isBlank() ? "默认 Embedding" : input.name().trim();
        Instant now = Instant.now();
        EmbeddingProfileRow existing = embeddingMapper.findAny(workspaceId).orElse(null);
        Map<String, Object> before = existing == null ? null : embeddingSnapshot(existing);
        EmbeddingProfileRow row = existing == null ? new EmbeddingProfileRow() : existing;
        row.workspaceId = workspaceId;
        row.name = Utils.truncateOrNull(name, 100);
        row.providerKind = row.providerKind == null ? "openai" : row.providerKind;
        row.baseUrl = Utils.truncateOrNull(baseUrl, 500);
        row.model = model;
        row.dimensions = input.dimensions();
        if (input.apiKey() != null && !input.apiKey().isBlank()) {
            row.apiKeyEnc = secretCipher.encrypt(input.apiKey().trim());
        }
        row.isDefault = true;
        row.enabled = input.enabled() == null || input.enabled();
        row.updatedAt = now;
        if (existing == null) {
            row.createdAt = now;
            embeddingMapper.insert(row);
        } else {
            embeddingMapper.clearDefault(workspaceId);
            embeddingMapper.update(row);
            embeddingMapper.markDefault(row.id, workspaceId, now);
            row.isDefault = true;
        }
        AuditChanges.record(before, embeddingSnapshot(row));
        embeddingSupport.invalidate(workspaceId);
        pipeline.invalidateWorkspace(workspaceId);
        return toEmbeddingView(row);
    }

    @Override
    public List<EmbeddingView> listEmbeddingProfiles(long workspaceId) {
        return embeddingMapper.listByWorkspace(workspaceId).stream().map(this::toEmbeddingView).toList();
    }

    @Override
    @Transactional
    public EmbeddingView saveEmbeddingProfile(long workspaceId, Long id, EmbeddingInput input) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        String baseUrl = requireHttpUrl(input.baseUrl(), "baseUrl");
        String model = requireText(input.model(), "model", 160);
        String name = input.name() == null || input.name().isBlank() ? "Embedding 配置" : input.name().trim();
        Instant now = Instant.now();
        EmbeddingProfileRow row;
        Map<String, Object> before = null;
        if (id == null) {
            row = new EmbeddingProfileRow();
            row.workspaceId = workspaceId;
            row.providerKind = "openai";
            row.isDefault = embeddingMapper.listByWorkspace(workspaceId).isEmpty();
            row.createdAt = now;
        } else {
            row = embeddingMapper.findById(id, workspaceId)
                    .orElseThrow(() -> new NotFoundException("Embedding 配置不存在：" + id));
            before = embeddingSnapshot(row);
        }
        row.name = Utils.truncateOrNull(name, 100);
        row.baseUrl = Utils.truncateOrNull(baseUrl, 500);
        row.model = model;
        row.dimensions = input.dimensions();
        if (input.apiKey() != null && !input.apiKey().isBlank()) {
            row.apiKeyEnc = secretCipher.encrypt(input.apiKey().trim());
        }
        row.enabled = input.enabled() == null ? (row.enabled == null || row.enabled) : input.enabled();
        row.updatedAt = now;
        if (id == null) {
            embeddingMapper.insert(row);
        } else {
            embeddingMapper.update(row);
        }
        AuditChanges.record(before, embeddingSnapshot(row));
        embeddingSupport.invalidate(workspaceId);
        pipeline.invalidateWorkspace(workspaceId);
        return toEmbeddingView(row);
    }

    @Override
    @Transactional
    public void deleteEmbeddingProfile(long workspaceId, long id) {
        EmbeddingProfileRow row = embeddingMapper.findById(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("Embedding 配置不存在：" + id));
        if (baseMapper.countByEmbeddingProfile(workspaceId, id) > 0) {
            throw new IllegalArgumentException("仍有知识库绑定该 Embedding 配置，请先解除绑定");
        }
        embeddingMapper.delete(id, workspaceId);
        if (Boolean.TRUE.equals(row.isDefault)) {
            List<EmbeddingProfileRow> rest = embeddingMapper.listByWorkspace(workspaceId);
            if (!rest.isEmpty()) {
                embeddingMapper.markDefault(rest.get(0).id, workspaceId, Instant.now());
            }
        }
        embeddingSupport.invalidate(workspaceId);
        pipeline.invalidateWorkspace(workspaceId);
        AuditChanges.record(embeddingSnapshot(row), null);
    }

    private EmbeddingView toEmbeddingView(EmbeddingProfileRow row) {
        return new EmbeddingView(row.id, row.name, row.baseUrl, row.model, row.dimensions,
                row.apiKeyEnc != null && !row.apiKeyEnc.isBlank(), row.enabled == null || row.enabled,
                Boolean.TRUE.equals(row.isDefault));
    }

    @Override
    public EmbeddingTestResult testEmbedding(long workspaceId, EmbeddingInput input) {
        EmbeddingProfileRow saved = embeddingMapper.findAny(workspaceId).orElse(null);
        String baseUrl = input != null && input.baseUrl() != null && !input.baseUrl().isBlank()
                ? requireHttpUrl(input.baseUrl(), "baseUrl")
                : saved == null ? "" : saved.baseUrl;
        String model = input != null && input.model() != null && !input.model().isBlank()
                ? requireText(input.model(), "model", 160)
                : saved == null ? "" : saved.model;
        if (baseUrl.isBlank() || model.isBlank()) {
            throw new IllegalArgumentException("请先配置 Embedding 服务的 baseUrl 与 model");
        }
        String apiKey = input != null && input.apiKey() != null && !input.apiKey().isBlank()
                ? input.apiKey().trim()
                : saved == null ? "" : embeddingSupport.decryptApiKey(saved);
        Integer dimensions = input != null && input.dimensions() != null
                ? input.dimensions() : saved == null ? null : saved.dimensions;
        long started = System.currentTimeMillis();
        try {
            float[] vector = EmbeddingClient.embed(baseUrl, model, apiKey, "ping", dimensions);
            long elapsed = System.currentTimeMillis() - started;
            return new EmbeddingTestResult(true, "连接成功，返回向量维度 " + vector.length, elapsed);
        } catch (RuntimeException e) {
            long elapsed = System.currentTimeMillis() - started;
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return new EmbeddingTestResult(false, Utils.truncateOrNull(message, 300), elapsed);
        }
    }

    @Override
    public float[] embedText(long workspaceId, String text) {
        return embeddingSupport.embedText(workspaceId, text);
    }

    // ---------- 召回评测与评测集 ----------

    @Override
    public EvalResult evaluate(long workspaceId, String kbKey, List<EvalCaseInput> cases, int topK) {
        int k = Math.max(1, Math.min(topK <= 0 ? 5 : topK, 20));
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        List<EvalCaseResult> results = new ArrayList<>();
        int top1 = 0;
        int recall = 0;
        double mrr = 0;
        if (cases != null) {
            for (EvalCaseInput item : cases) {
                if (item == null || item.query() == null || item.query().isBlank()) {
                    continue;
                }
                List<KnowledgeHit> hits = pipeline.retrieve(RetrievalPipeline.RetrieveRequest.of(workspaceId,
                        item.query(), k, List.of(base.kbKey), List.of(), null, RetrievalPipeline.SOURCE_EVAL, null,
                        null)).hits();
                List<SearchHit> searchHits = hits.stream().map(this::toSearchHit).toList();
                String expected = item.expectedDocumentName() == null ? "" : item.expectedDocumentName().trim();
                int rank = 0;
                if (!expected.isEmpty()) {
                    for (int i = 0; i < searchHits.size(); i++) {
                        String docName = searchHits.get(i).documentName() == null ? "" : searchHits.get(i).documentName();
                        if (docName.contains(expected)) {
                            rank = i + 1;
                            break;
                        }
                    }
                }
                boolean top1Hit = rank == 1;
                boolean recallHit = rank > 0;
                if (top1Hit) {
                    top1++;
                }
                if (recallHit) {
                    recall++;
                    mrr += 1.0 / rank;
                }
                results.add(new EvalCaseResult(item.query(), expected, top1Hit, recallHit, rank, searchHits));
            }
        }
        int total = results.size();
        double denom = total == 0 ? 1.0 : total;
        return new EvalResult(total, round4(top1 / denom), round4(recall / denom), round4(mrr / denom), results);
    }

    @Override
    public List<EvalSetView> listEvalSets(long workspaceId, String kbKey) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        return evalSetMapper.listByBase(workspaceId, base.id).stream().map(this::toEvalSetView).toList();
    }

    @Override
    @Transactional
    public EvalSetView createEvalSet(long workspaceId, long actorId, String kbKey, EvalSetInput input) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        String name = requireText(input.name(), "name", 100);
        List<Map<String, String>> cases = normalizeEvalCases(input.cases());
        Instant now = Instant.now();
        KnowledgeEvalSetRow row = new KnowledgeEvalSetRow();
        row.workspaceId = workspaceId;
        row.kbId = base.id;
        row.name = name;
        row.casesJson = Utils.stringifyOrFallback(cases, "[]");
        row.createdAt = now;
        row.updatedAt = now;
        evalSetMapper.insert(row);
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("id", row.id);
        after.put("kbKey", kbKey);
        after.put("name", name);
        after.put("cases", cases.size());
        AuditChanges.record(null, after);
        return toEvalSetView(row);
    }

    @Override
    @Transactional
    public EvalSetView updateEvalSet(long workspaceId, String kbKey, long setId, EvalSetInput input) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        KnowledgeEvalSetRow row = evalSetMapper.find(setId, workspaceId, base.id)
                .orElseThrow(() -> new NotFoundException("评测集不存在：" + setId));
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("name", row.name);
        before.put("cases", parseEvalCases(row.casesJson).size());
        if (input.name() != null) {
            row.name = requireText(input.name(), "name", 100);
        }
        if (input.cases() != null) {
            row.casesJson = Utils.stringifyOrFallback(normalizeEvalCases(input.cases()), "[]");
        }
        row.updatedAt = Instant.now();
        evalSetMapper.update(row);
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("name", row.name);
        after.put("cases", parseEvalCases(row.casesJson).size());
        AuditChanges.record(before, after);
        return toEvalSetView(row);
    }

    @Override
    @Transactional
    public void deleteEvalSet(long workspaceId, String kbKey, long setId) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        KnowledgeEvalSetRow row = evalSetMapper.find(setId, workspaceId, base.id)
                .orElseThrow(() -> new NotFoundException("评测集不存在：" + setId));
        evalSetMapper.delete(setId, workspaceId, base.id);
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("id", row.id);
        before.put("name", row.name);
        AuditChanges.record(before, null);
    }

    @Override
    public EvalRunView runEvalSet(long workspaceId, long actorId, String kbKey, long setId) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        KnowledgeEvalSetRow row = evalSetMapper.find(setId, workspaceId, base.id)
                .orElseThrow(() -> new NotFoundException("评测集不存在：" + setId));
        Map<String, Object> settings = settingsApi.effectiveValues(workspaceId);
        int topK = clampInt(settings.get("knowledge.topK") instanceof Number n ? n.intValue() : 5, 1, 20);
        int mode = clampInt(settings.get("knowledge.retrievalMode") instanceof Number n ? n.intValue() : 0, 0, 2);
        EvalResult result = evaluate(workspaceId, kbKey, parseEvalCases(row.casesJson), topK);
        Instant now = Instant.now();
        KnowledgeEvalRunRow run = new KnowledgeEvalRunRow();
        run.workspaceId = workspaceId;
        run.setId = setId;
        run.mode = mode;
        run.topK = topK;
        run.total = result.total();
        run.top1Accuracy = result.top1Accuracy();
        run.recall = result.recall();
        run.mrr = result.mrr();
        run.detailJson = Utils.stringifyOrFallback(evalResultToMap(result), "{}");
        run.createdAt = now;
        evalRunMapper.insert(run);
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("setId", setId);
        after.put("mode", mode);
        after.put("top1Accuracy", result.top1Accuracy());
        after.put("recall", result.recall());
        after.put("mrr", result.mrr());
        AuditChanges.record(null, after);
        return toEvalRunView(run);
    }

    @Override
    public List<EvalRunView> listEvalRuns(long workspaceId, String kbKey, long setId) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        evalSetMapper.find(setId, workspaceId, base.id)
                .orElseThrow(() -> new NotFoundException("评测集不存在：" + setId));
        return evalRunMapper.listBySet(workspaceId, setId).stream().map(this::toEvalRunView).toList();
    }

    private static List<Map<String, String>> normalizeEvalCases(List<EvalCaseInput> cases) {
        List<Map<String, String>> out = new ArrayList<>();
        if (cases == null) {
            return out;
        }
        for (EvalCaseInput item : cases) {
            if (item == null) {
                continue;
            }
            String query = item.query() == null ? "" : item.query().trim();
            String expected = item.expectedDocumentName() == null ? "" : item.expectedDocumentName().trim();
            if (query.isEmpty() || expected.isEmpty()) {
                continue;
            }
            if (query.length() > 500 || expected.length() > 255) {
                throw new IllegalArgumentException("评测用例过长（问题 ≤500 字、期望文档名 ≤255 字）");
            }
            Map<String, String> entry = new LinkedHashMap<>();
            entry.put("query", query);
            entry.put("expectedDocumentName", expected);
            out.add(entry);
        }
        if (out.isEmpty()) {
            throw new IllegalArgumentException("评测集至少需要一条有效用例（查询 + 期望文档名）");
        }
        if (out.size() > 200) {
            throw new IllegalArgumentException("单个评测集最多 200 条用例");
        }
        return out;
    }

    private List<EvalCaseInput> parseEvalCases(String json) {
        List<EvalCaseInput> out = new ArrayList<>();
        if (json == null || json.isBlank()) {
            return out;
        }
        try {
            JsonNode node = Utils.jsonMapper().readTree(json);
            if (node != null && node.isArray()) {
                for (JsonNode item : node) {
                    out.add(new EvalCaseInput(item.path("query").asText(""),
                            item.path("expectedDocumentName").asText("")));
                }
            }
        } catch (Exception e) {
            log.debug("解析评测集用例失败：{}", e.getMessage());
        }
        return out;
    }

    private static Map<String, Object> evalResultToMap(EvalResult result) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", result.total());
        out.put("top1Accuracy", result.top1Accuracy());
        out.put("recall", result.recall());
        out.put("mrr", result.mrr());
        List<Map<String, Object>> cases = new ArrayList<>();
        for (EvalCaseResult item : result.cases()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("query", item.query());
            entry.put("expectedDocumentName", item.expectedDocumentName());
            entry.put("top1Hit", item.top1Hit());
            entry.put("recallHit", item.recallHit());
            entry.put("rank", item.rank());
            List<Map<String, Object>> hits = new ArrayList<>();
            for (SearchHit hit : item.hits()) {
                Map<String, Object> h = new LinkedHashMap<>();
                h.put("chunkId", hit.chunkId());
                h.put("documentId", hit.documentId());
                h.put("documentName", hit.documentName());
                h.put("anchor", hit.anchor());
                h.put("snippet", hit.snippet());
                h.put("score", hit.score());
                hits.add(h);
            }
            entry.put("hits", hits);
            cases.add(entry);
        }
        out.put("cases", cases);
        return out;
    }

    private EvalResult parseEvalResult(String json) {
        if (json == null || json.isBlank()) {
            return new EvalResult(0, 0, 0, 0, List.of());
        }
        try {
            JsonNode node = Utils.jsonMapper().readTree(json);
            List<EvalCaseResult> cases = new ArrayList<>();
            for (JsonNode item : node.path("cases")) {
                List<SearchHit> hits = new ArrayList<>();
                for (JsonNode h : item.path("hits")) {
                    hits.add(new SearchHit(h.path("chunkId").asLong(0), h.path("documentId").asLong(0),
                            h.path("documentName").asText(""), h.path("anchor").asText(""),
                            h.path("snippet").asText(""), h.path("score").asDouble(0)));
                }
                cases.add(new EvalCaseResult(item.path("query").asText(""),
                        item.path("expectedDocumentName").asText(""), item.path("top1Hit").asBoolean(false),
                        item.path("recallHit").asBoolean(false), item.path("rank").asInt(0), hits));
            }
            return new EvalResult(node.path("total").asInt(0), node.path("top1Accuracy").asDouble(0),
                    node.path("recall").asDouble(0), node.path("mrr").asDouble(0), cases);
        } catch (Exception e) {
            return new EvalResult(0, 0, 0, 0, List.of());
        }
    }

    private EvalSetView toEvalSetView(KnowledgeEvalSetRow row) {
        return new EvalSetView(row.id, row.name, parseEvalCases(row.casesJson), row.createdAt, row.updatedAt);
    }

    private EvalRunView toEvalRunView(KnowledgeEvalRunRow row) {
        EvalResult detail = parseEvalResult(row.detailJson);
        return new EvalRunView(row.id, row.setId, row.mode == null ? 0 : row.mode, row.topK == null ? 5 : row.topK,
                row.total == null ? 0 : row.total, row.top1Accuracy == null ? 0 : row.top1Accuracy,
                row.recall == null ? 0 : row.recall, row.mrr == null ? 0 : row.mrr, row.createdAt, detail.cases());
    }

    @Override
    public List<GapView> listGaps(long workspaceId, String kbKey, int days, int limit) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        int windowDays = Math.max(1, Math.min(days <= 0 ? 7 : days, 90));
        int max = Math.max(1, Math.min(limit <= 0 ? 20 : limit, 100));
        Instant since = Instant.now().minus(Duration.ofDays(windowDays));
        return retrievalLogMapper.listGaps(workspaceId, base.id, since, max).stream()
                .map(row -> new GapView(row.query, row.hitCount == null ? 0 : row.hitCount,
                        row.maxTopScore == null ? 0 : row.maxTopScore, row.lastSeenAt))
                .toList();
    }

    // ---------- 文档源同步 ----------

    @Override
    public List<KnowledgeSourceView> listSources(long workspaceId, String kbKey) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        return sourceMapper.listByBase(workspaceId, base.id).stream().map(this::toSourceView).toList();
    }

    @Override
    @Transactional
    public KnowledgeSourceView createSource(long workspaceId, long actorId, String kbKey, String name,
            String connectorType, String config, Map<String, String> secrets) {
        return createSource(workspaceId, actorId, kbKey, name, connectorType, config, secrets, null);
    }

    @Override
    @Transactional
    public KnowledgeSourceView createSource(long workspaceId, long actorId, String kbKey, String name,
            String connectorType, String config, Map<String, String> secrets, Integer syncIntervalMinutes) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        String cleanName = requireText(name, "name", 100);
        String type = DocumentSourceConnector.normalizeType(connectorType);
        String cleanConfig = config == null || config.isBlank() ? "{}" : config.trim();
        Map<String, String> cleanSecrets = cleanSourceSecrets(secrets);
        DocumentSourceConnector.validate(type, cleanConfig, cleanSecrets);
        int interval = clampInt(syncIntervalMinutes == null ? 0 : syncIntervalMinutes, 0, MAX_SYNC_INTERVAL_MINUTES);
        Instant now = Instant.now();
        KnowledgeSourceRow row = new KnowledgeSourceRow();
        row.workspaceId = workspaceId;
        row.kbId = base.id;
        row.name = cleanName;
        row.connectorType = type;
        row.configJson = cleanConfig;
        row.secretsEnc = cleanSecrets.isEmpty() ? null : secretCipher.encrypt(Utils.stringify(cleanSecrets));
        row.status = "IDLE";
        row.lastSyncedCount = 0;
        row.syncIntervalMinutes = interval;
        row.nextSyncAt = interval > 0 ? now.plusSeconds(interval * 60L) : null;
        row.createdBy = actorId;
        row.createdAt = now;
        row.updatedAt = now;
        sourceMapper.insert(row);
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("id", row.id);
        after.put("kbKey", kbKey);
        after.put("name", cleanName);
        after.put("connectorType", row.connectorType);
        after.put("syncIntervalMinutes", interval);
        AuditChanges.record(null, after);
        return toSourceView(row);
    }

    @Override
    @Transactional
    public KnowledgeSourceView updateSource(long workspaceId, String kbKey, long sourceId, SourceUpdateInput input) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        KnowledgeSourceRow row = sourceMapper.find(sourceId, workspaceId, base.id)
                .orElseThrow(() -> new NotFoundException("文档源不存在：" + sourceId));
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("name", row.name);
        before.put("connectorType", row.connectorType);
        before.put("syncIntervalMinutes", row.syncIntervalMinutes);
        if (input.name() != null) {
            row.name = requireText(input.name(), "name", 100);
        }
        if (input.config() != null) {
            String cleanConfig = input.config().isBlank() ? "{}" : input.config().trim();
            Map<String, String> secrets = input.secrets() != null
                    ? cleanSourceSecrets(input.secrets()) : readSourceSecrets(row.secretsEnc);
            DocumentSourceConnector.validate(row.connectorType, cleanConfig, secrets);
            row.configJson = cleanConfig;
            if (input.secrets() != null) {
                row.secretsEnc = secrets.isEmpty() ? null : secretCipher.encrypt(Utils.stringify(secrets));
            }
        } else if (input.secrets() != null) {
            Map<String, String> secrets = cleanSourceSecrets(input.secrets());
            DocumentSourceConnector.validate(row.connectorType, row.configJson, secrets);
            row.secretsEnc = secrets.isEmpty() ? null : secretCipher.encrypt(Utils.stringify(secrets));
        }
        Instant now = Instant.now();
        if (input.syncIntervalMinutes() != null) {
            row.syncIntervalMinutes = clampInt(input.syncIntervalMinutes(), 0, MAX_SYNC_INTERVAL_MINUTES);
        }
        row.nextSyncAt = row.syncIntervalMinutes != null && row.syncIntervalMinutes > 0
                ? now.plusSeconds(row.syncIntervalMinutes * 60L) : null;
        row.updatedAt = now;
        sourceMapper.updateConfig(row);
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("name", row.name);
        after.put("connectorType", row.connectorType);
        after.put("syncIntervalMinutes", row.syncIntervalMinutes);
        AuditChanges.record(before, after);
        return toSourceView(row);
    }

    @Override
    @Transactional
    public void deleteSource(long workspaceId, String kbKey, long sourceId) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        KnowledgeSourceRow row = sourceMapper.find(sourceId, workspaceId, base.id)
                .orElseThrow(() -> new NotFoundException("文档源不存在：" + sourceId));
        sourceMapper.delete(sourceId, workspaceId, base.id);
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("id", row.id);
        before.put("kbKey", kbKey);
        before.put("name", row.name);
        before.put("connectorType", row.connectorType);
        AuditChanges.record(before, null);
    }

    @Override
    public SourceSyncResult syncSource(long workspaceId, long actorId, String kbKey, long sourceId) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        KnowledgeSourceRow row = sourceMapper.find(sourceId, workspaceId, base.id)
                .orElseThrow(() -> new NotFoundException("文档源不存在：" + sourceId));
        return doSync(workspaceId, actorId, kbKey, base, row, "MANUAL");
    }

    private SourceSyncResult doSync(long workspaceId, long actorId, String kbKey, KnowledgeBaseRow base,
            KnowledgeSourceRow row, String trigger) {
        Instant started = Instant.now();
        KnowledgeSourceRunRow run = new KnowledgeSourceRunRow();
        run.workspaceId = workspaceId;
        run.sourceId = row.id;
        run.triggerType = trigger;
        run.status = "RUNNING";
        run.synced = 0;
        run.skipped = 0;
        run.archived = 0;
        run.startedAt = started;
        try {
            sourceRunMapper.insert(run);
        } catch (RuntimeException e) {
            log.debug("记录同步运行失败：{}", e.getMessage());
        }
        try {
            DocumentSourceConnector.Batch batch = sourceConnector.fetchBatch(row.connectorType, row.configJson,
                    readSourceSecrets(row.secretsEnc), row.cursorJson);
            int synced = 0;
            int skipped = 0;
            List<String> seen = new ArrayList<>();
            for (DocumentSourceConnector.FetchedDoc doc : batch.docs()) {
                String externalId = doc.externalId() == null || doc.externalId().isBlank()
                        ? doc.title() : doc.externalId().trim();
                if (seen.contains(externalId)) {
                    continue;
                }
                seen.add(externalId);
                String fileName = sanitizeFileName(doc.title()) + ".md";
                byte[] bytes = doc.content().getBytes(java.nio.charset.StandardCharsets.UTF_8);
                String checksum = Utils.sha256Hex(bytes);
                List<KnowledgeDocumentRow> existing = documentMapper.listBySource(workspaceId, base.id, row.id,
                        externalId);
                if (existing.isEmpty()) {
                    existing = documentMapper.listByName(workspaceId, base.id, fileName);
                }
                if (existing.size() == 1) {
                    KnowledgeDocumentRow only = existing.get(0);
                    boolean unchanged = checksum.equals(only.checksumSha256) && !"FAILED".equals(only.status)
                            && !"ARCHIVED".equals(only.status);
                    if (unchanged) {
                        if (only.sourceId == null) {
                            documentMapper.updateSourceMeta(only.id, workspaceId, row.id, externalId,
                                    doc.sourceUrl(), Instant.now());
                        }
                        synced++;
                        skipped++;
                        continue;
                    }
                }
                for (KnowledgeDocumentRow old : existing) {
                    removeDocumentRow(workspaceId, kbKey, old);
                }
                storeAndInsertDocument(workspaceId, actorId, base, fileName, "text/markdown", bytes, checksum,
                        row.id, externalId, doc.sourceUrl());
                synced++;
            }
            int archived = 0;
            if (batch.fullScan()) {
                archived = documentMapper.archiveMissing(workspaceId, base.id, row.id, seen, Instant.now());
            }
            Instant finished = Instant.now();
            sourceMapper.updateSyncResult(row.id, "SYNCED", null, finished, synced, finished);
            finishRun(run, "SYNCED", synced, skipped, archived, null, finished);
            return new SourceSyncResult(synced, "SYNCED", null);
        } catch (RuntimeException e) {
            String message = Utils.truncateOrNull(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(), 1000);
            Instant finished = Instant.now();
            sourceMapper.updateSyncResult(row.id, "ERROR", message, finished,
                    row.lastSyncedCount == null ? 0 : row.lastSyncedCount, finished);
            finishRun(run, "ERROR", 0, 0, 0, message, finished);
            return new SourceSyncResult(0, "ERROR", message);
        }
    }

    private void finishRun(KnowledgeSourceRunRow run, String status, int synced, int skipped, int archived,
            String error, Instant finishedAt) {
        try {
            run.status = status;
            run.synced = synced;
            run.skipped = skipped;
            run.archived = archived;
            run.error = error;
            run.finishedAt = finishedAt;
            if (run.id != null) {
                sourceRunMapper.finish(run);
                sourceRunMapper.prune(run.workspaceId, run.sourceId);
            }
        } catch (RuntimeException e) {
            log.debug("更新同步运行记录失败：{}", e.getMessage());
        }
    }

    @Override
    public List<SourceRunView> listSourceRuns(long workspaceId, String kbKey, long sourceId) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        sourceMapper.find(sourceId, workspaceId, base.id)
                .orElseThrow(() -> new NotFoundException("文档源不存在：" + sourceId));
        return sourceRunMapper.listBySource(workspaceId, sourceId, 20).stream()
                .map(row -> new SourceRunView(row.id, row.triggerType, row.status,
                        row.synced == null ? 0 : row.synced, row.skipped == null ? 0 : row.skipped,
                        row.archived == null ? 0 : row.archived, row.error, row.startedAt, row.finishedAt))
                .toList();
    }

    /** 定时 worker 调用：认领到期的定时文档源并同步。 */
    public void syncDueSources() {
        Instant now = Instant.now();
        for (KnowledgeSourceRow row : sourceMapper.listDue(now, 20)) {
            int interval = row.syncIntervalMinutes == null ? 0 : row.syncIntervalMinutes;
            if (interval <= 0) {
                continue;
            }
            Instant next = now.plusSeconds(interval * 60L);
            if (sourceMapper.claimDue(row.id, next, now) == 0) {
                continue;
            }
            try {
                KnowledgeBaseRow base = baseMapper.find(row.kbId, row.workspaceId).orElse(null);
                if (base == null) {
                    continue;
                }
                doSync(row.workspaceId, row.createdBy == null ? 0L : row.createdBy, base.kbKey, base, row, "SCHEDULE");
            } catch (RuntimeException e) {
                log.warn("定时同步知识文档源失败（source={}）：{}", row.id, e.getMessage());
            }
        }
    }

    /** 清理超过保留期的检索日志（30 天）。 */
    public void purgeOldRetrievalLogs() {
        try {
            retrievalLogMapper.deleteBefore(Instant.now().minus(Duration.ofDays(RETRIEVAL_LOG_RETENTION_DAYS)));
        } catch (RuntimeException e) {
            log.debug("清理知识检索日志失败：{}", e.getMessage());
        }
    }

    private static Map<String, String> cleanSourceSecrets(Map<String, String> secrets) {
        Map<String, String> out = new LinkedHashMap<>();
        if (secrets == null) {
            return out;
        }
        for (Map.Entry<String, String> entry : secrets.entrySet()) {
            String key = entry.getKey() == null ? "" : entry.getKey().trim();
            String value = entry.getValue() == null ? "" : entry.getValue().trim();
            if (key.isEmpty() || value.isEmpty()) {
                continue;
            }
            if (!key.matches("^[A-Za-z0-9_]{1,64}$") || out.size() >= 20) {
                throw new IllegalArgumentException("文档源凭据字段不合法或过多");
            }
            out.put(key, value);
        }
        return out;
    }

    private Map<String, String> readSourceSecrets(String secretsEnc) {
        if (secretsEnc == null || secretsEnc.isBlank()) {
            return Map.of();
        }
        Map<String, String> out = new LinkedHashMap<>();
        try {
            var node = Utils.jsonMapper().readTree(secretCipher.decrypt(secretsEnc));
            if (node != null && node.isObject()) {
                node.properties().forEach(entry -> out.put(entry.getKey(), entry.getValue().asText("")));
            }
        } catch (RuntimeException e) {
            throw new IllegalStateException("文档源凭据解密失败");
        }
        return out;
    }

    private KnowledgeSourceView toSourceView(KnowledgeSourceRow row) {
        List<String> secretNames = new ArrayList<>();
        if (row.secretsEnc != null && !row.secretsEnc.isBlank()) {
            try {
                var node = Utils.jsonMapper().readTree(secretCipher.decrypt(row.secretsEnc));
                if (node != null && node.isObject()) {
                    node.properties().forEach(entry -> secretNames.add(entry.getKey()));
                }
            } catch (RuntimeException ignored) {
                // 无法解密的凭据名称不回显
            }
            java.util.Collections.sort(secretNames);
        }
        return new KnowledgeSourceView(row.id, row.kbId == null ? 0L : row.kbId, row.name, row.connectorType,
                row.configJson, row.status, row.lastError, row.lastSyncAt,
                row.lastSyncedCount == null ? 0 : row.lastSyncedCount, row.createdAt, secretNames,
                row.syncIntervalMinutes == null ? 0 : row.syncIntervalMinutes, row.nextSyncAt);
    }

    // ---------- 成员可见知识库、按分块读取 ----------

    @Override
    public List<BaseBrief> listVisibleBases(long workspaceId, Long userId) {
        return baseMapper.listByWorkspace(workspaceId).stream()
                .filter(base -> base.enabled == null || base.enabled)
                .filter(base -> userId == null || aclAllowed(workspaceId, base.id, userId))
                .map(base -> new BaseBrief(base.kbKey, base.name, base.description == null ? "" : base.description))
                .toList();
    }

    private boolean aclAllowed(long workspaceId, long kbId, Long userId) {
        try {
            return aclApi == null || aclApi.isAllowed(workspaceId, "knowledge_base", kbId, userId, null, "USE");
        } catch (RuntimeException e) {
            return true;
        }
    }

    // ---------- 知识库 Wiki 知识编译（ADR-0065） ----------

    @Override
    public List<WikiPageView> listWikiPages(long workspaceId, String kbKey) {
        return wikiService.listPages(workspaceId, kbKey);
    }

    @Override
    public WikiPageView getWikiPage(long workspaceId, String kbKey, String slug) {
        return wikiService.getPage(workspaceId, kbKey, slug);
    }

    @Override
    public WikiCompileResult compileWiki(long workspaceId, long actorId, String kbKey) {
        return wikiService.compile(workspaceId, actorId, kbKey);
    }

    @Override
    public WikiPageView updateWikiPage(long workspaceId, long actorId, String kbKey, String slug, String title,
            String contentMd) {
        return wikiService.updatePage(workspaceId, actorId, kbKey, slug, title, contentMd);
    }

    @Override
    public List<WikiRevisionView> listWikiRevisions(long workspaceId, String kbKey, String slug) {
        return wikiService.listRevisions(workspaceId, kbKey, slug);
    }

    @Override
    public WikiPageView rollbackWikiPage(long workspaceId, long actorId, String kbKey, String slug, int versionNo) {
        return wikiService.rollbackPage(workspaceId, actorId, kbKey, slug, versionNo);
    }

    @Override
    public List<SearchSnippet> searchScoped(long workspaceId, String query, int topK, List<String> kbKeys) {
        return searchScoped(workspaceId, query, topK, kbKeys, List.of());
    }

    @Override
    public List<SearchSnippet> searchScoped(long workspaceId, String query, int topK, List<String> kbKeys,
            List<String> tags) {
        List<KnowledgeHit> hits = pipeline.retrieve(RetrievalPipeline.RetrieveRequest.of(workspaceId, query, topK,
                kbKeys, List.of(), null, "API", null, null, tags)).hits();
        return hits.stream().map(hit -> new SearchSnippet(hit.chunkId(), hit.documentId(), hit.documentName(),
                hit.anchor(), Utils.truncateOrNull(hit.injectText(), 900), hit.sourceUrl(), hit.score())).toList();
    }

    @Override
    public DocumentReadView readDocument(long workspaceId, long documentId, List<String> kbKeys, String section) {
        KnowledgeDocumentRow doc = documentMapper.find(documentId, workspaceId)
                .orElseThrow(() -> new NotFoundException("文档不存在：" + documentId));
        KnowledgeBaseRow base = baseMapper.find(doc.kbId, workspaceId)
                .orElseThrow(() -> new NotFoundException("文档不存在：" + documentId));
        if (kbKeys != null && !kbKeys.contains(base.kbKey)) {
            throw new NotFoundException("文档不存在：" + documentId);
        }
        String needle = section == null ? "" : section.trim().toLowerCase(Locale.ROOT);
        List<DocumentChunk> chunks = new ArrayList<>();
        for (KnowledgeChunkRow chunk : chunkMapper.listByDocument(workspaceId, doc.id)) {
            String anchor = chunk.anchor == null ? "" : chunk.anchor;
            String heading = chunk.headingPath == null ? "" : chunk.headingPath;
            if (!needle.isEmpty()
                    && !anchor.toLowerCase(Locale.ROOT).contains(needle)
                    && !heading.toLowerCase(Locale.ROOT).contains(needle)) {
                continue;
            }
            chunks.add(new DocumentChunk(chunk.id == null ? 0 : chunk.id,
                    chunk.ordinal == null ? 0 : chunk.ordinal, anchor, heading,
                    chunk.text == null ? "" : chunk.text, chunk.parentText == null ? "" : chunk.parentText));
        }
        if (!needle.isEmpty() && chunks.isEmpty()) {
            throw new NotFoundException("未找到匹配章节：" + section);
        }
        return new DocumentReadView(doc.id, base.kbKey, doc.name == null ? "" : doc.name,
                doc.summary == null ? "" : doc.summary, parseToc(doc.tocJson), chunks);
    }

    @Override
    public ChunkDetail fetchChunk(long workspaceId, long chunkId, List<String> kbKeys) {
        KnowledgeChunkRow chunk = chunkMapper.findAnyById(workspaceId, chunkId);
        if (chunk == null) {
            throw new NotFoundException("知识分块不存在：" + chunkId);
        }
        KnowledgeBaseRow base = baseMapper.find(chunk.kbId, workspaceId).orElse(null);
        if (base == null) {
            throw new NotFoundException("知识分块不存在：" + chunkId);
        }
        if (kbKeys != null && !kbKeys.contains(base.kbKey)) {
            throw new NotFoundException("知识分块不存在：" + chunkId);
        }
        return new ChunkDetail(chunk.id, chunk.documentId, base.kbKey, base.name,
                chunk.documentName == null ? "" : chunk.documentName, chunk.anchor == null ? "" : chunk.anchor,
                chunk.text == null ? "" : chunk.text, chunk.parentText == null ? "" : chunk.parentText,
                chunk.headingPath == null ? "" : chunk.headingPath, chunk.sourceUrl);
    }

    // ---------- 访问令牌（MCP / 开放查询） ----------

    @Override
    @Transactional
    public KnowledgeTokenCreated createToken(long workspaceId, long actorId, String name, List<String> kbKeys,
            Instant expiresAt) {
        return createToken(workspaceId, actorId, name, kbKeys, expiresAt, null, 0);
    }

    @Override
    @Transactional
    public KnowledgeTokenCreated createToken(long workspaceId, long actorId, String name, List<String> kbKeys,
            Instant expiresAt, List<String> tools, int rateLimitPerMinute) {
        String cleanName = requireText(name, "name", 100);
        List<String> cleanKeys = null;
        if (kbKeys != null) {
            cleanKeys = new ArrayList<>();
            for (String key : kbKeys) {
                String value = key == null ? "" : key.trim();
                if (!value.isEmpty() && !cleanKeys.contains(value) && cleanKeys.size() < 50) {
                    cleanKeys.add(value);
                }
            }
        }
        byte[] raw = new byte[24];
        random.nextBytes(raw);
        String token = "pkb_" + HexFormat.of().formatHex(raw);
        String prefix = token.substring(0, 12);
        Instant now = Instant.now();
        KnowledgeApiTokenRow row = new KnowledgeApiTokenRow();
        row.workspaceId = workspaceId;
        row.name = cleanName;
        row.tokenPrefix = prefix;
        row.tokenHash = Utils.sha256Hex(token);
        row.kbKeysJson = cleanKeys == null ? null : Utils.stringifyOrFallback(cleanKeys, "[]");
        List<String> cleanTools = normalizeTools(tools);
        row.toolsJson = cleanTools == null ? null : Utils.stringifyOrFallback(cleanTools, "[]");
        row.rateLimitPerMinute = Math.max(0, Math.min(600, rateLimitPerMinute));
        row.enabled = true;
        row.expiresAt = expiresAt;
        row.createdBy = actorId;
        row.createdAt = now;
        tokenMapper.insert(row);
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("id", row.id);
        after.put("name", cleanName);
        after.put("tokenPrefix", prefix);
        after.put("kbKeys", cleanKeys == null ? "全部" : cleanKeys);
        after.put("tools", cleanTools == null ? "全部" : cleanTools);
        after.put("rateLimitPerMinute", row.rateLimitPerMinute);
        AuditChanges.record(null, after);
        return new KnowledgeTokenCreated(row.id, row.name, prefix, token, cleanKeys, row.createdAt, expiresAt);
    }

    @Override
    public List<KnowledgeTokenView> listTokens(long workspaceId) {
        return tokenMapper.listByWorkspace(workspaceId).stream()
                .map(row -> new KnowledgeTokenView(row.id, row.name, row.tokenPrefix, parseKbKeys(row.kbKeysJson),
                        row.enabled == null || row.enabled, row.lastUsedAt, row.expiresAt, row.createdAt,
                        parseTools(row.toolsJson),
                        row.rateLimitPerMinute == null ? 0 : row.rateLimitPerMinute))
                .toList();
    }

    @Override
    @Transactional
    public void revokeToken(long workspaceId, long tokenId) {
        int deleted = tokenMapper.delete(tokenId, workspaceId);
        if (deleted == 0) {
            throw new NotFoundException("访问令牌不存在：" + tokenId);
        }
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("id", tokenId);
        AuditChanges.record(before, null);
    }

    @Override
    public TokenPrincipal authenticateToken(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        String clean = token.trim();
        KnowledgeApiTokenRow row = tokenMapper.findByHash(Utils.sha256Hex(clean)).orElse(null);
        if (row == null || row.enabled == null || !row.enabled) {
            return null;
        }
        Instant now = Instant.now();
        if (row.expiresAt != null && row.expiresAt.isBefore(now)) {
            return null;
        }
        try {
            tokenMapper.touch(row.id, now);
        } catch (RuntimeException ignored) {
            // 记录最近使用时间失败不影响鉴权
        }
        return new TokenPrincipal(row.id, row.workspaceId, parseKbKeys(row.kbKeysJson),
                parseTools(row.toolsJson), row.rateLimitPerMinute == null ? 0 : row.rateLimitPerMinute);
    }

    private static List<String> normalizeTools(List<String> tools) {
        if (tools == null) {
            return null;
        }
        List<String> out = new ArrayList<>();
        for (String tool : tools) {
            String value = tool == null ? "" : tool.trim();
            if (value.isEmpty() || value.length() > 64) {
                continue;
            }
            if (!out.contains(value) && out.size() < 20) {
                out.add(value);
            }
        }
        return out.isEmpty() ? null : out;
    }

    private static List<String> parseTools(String json) {
        return parseKbKeys(json);
    }

    private static List<String> parseKbKeys(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        List<String> out = new ArrayList<>();
        try {
            JsonNode node = Utils.jsonMapper().readTree(json);
            if (node != null && node.isArray()) {
                for (JsonNode item : node) {
                    String value = item.asText("").trim();
                    if (!value.isEmpty()) {
                        out.add(value);
                    }
                }
            }
        } catch (Exception e) {
            return List.of();
        }
        return out;
    }

    // ---------- helpers ----------

    private KnowledgeBaseView toBaseView(KnowledgeBaseRow row) {
        return new KnowledgeBaseView(row.id, row.kbKey, row.name, row.description == null ? "" : row.description,
                row.enabled == null || row.enabled, row.createdAt, row.updatedAt, row.embeddingProfileId);
    }

    private DocumentView toDocumentView(KnowledgeDocumentRow row, String kbKey, boolean duplicated) {
        return new DocumentView(row.id, kbKey, row.name, row.mimeType == null ? "" : row.mimeType,
                row.sizeBytes == null ? 0 : row.sizeBytes, row.status, row.errorMessage,
                row.chunkCount == null ? 0 : row.chunkCount, row.createdAt, row.indexedAt, duplicated,
                row.embeddingModel, row.sourceUrl, parseTags(row.tagsJson),
                row.summary == null ? "" : row.summary, parseToc(row.tocJson));
    }

    /** 上下文索引文本：文档标题 > 章节路径 + 分块正文（Contextual Retrieval 零成本版）。 */
    private static String composeIndexText(String documentName, String headingPath, String text) {
        StringBuilder out = new StringBuilder();
        String title = documentName == null ? "" : documentName.trim();
        String heading = headingPath == null ? "" : headingPath.trim();
        if (!title.isEmpty()) {
            out.append(title);
        }
        if (!heading.isEmpty()) {
            if (out.length() > 0 && !heading.equals(title)) {
                out.append(" > ");
            }
            if (!heading.equals(title)) {
                out.append(heading);
            }
        }
        if (out.length() > 0) {
            out.append('\n');
        }
        out.append(text == null ? "" : text);
        return out.toString();
    }

    private static List<TocEntry> buildToc(List<DocumentParser.Section> sections) {
        List<TocEntry> out = new ArrayList<>();
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        for (DocumentParser.Section section : sections) {
            String anchor = section.anchor() == null ? "" : section.anchor().trim();
            String heading = section.headingPath() == null ? "" : section.headingPath().trim();
            if (anchor.isEmpty() && heading.isEmpty()) {
                continue;
            }
            String key = heading + "|" + anchor;
            if (seen.add(key)) {
                out.add(new TocEntry(anchor, heading));
                if (out.size() >= 100) {
                    break;
                }
            }
        }
        return out;
    }

    private static String buildSummary(List<DocumentParser.Section> sections) {
        for (DocumentParser.Section section : sections) {
            String text = section.text() == null ? "" : section.text().replaceAll("\\s+", " ").trim();
            if (!text.isEmpty()) {
                return text.length() <= 300 ? text : text.substring(0, 300) + "…";
            }
        }
        return "";
    }

    private static List<TocEntry> parseToc(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        List<TocEntry> out = new ArrayList<>();
        try {
            JsonNode node = Utils.jsonMapper().readTree(json);
            if (node != null && node.isArray()) {
                for (JsonNode item : node) {
                    String anchor = item.path("anchor").asText("");
                    String heading = item.path("headingPath").asText("");
                    if (!anchor.isBlank() || !heading.isBlank()) {
                        out.add(new TocEntry(anchor, heading));
                    }
                }
            }
        } catch (Exception e) {
            return List.of();
        }
        return out;
    }

    private static List<String> parseTags(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        try {
            JsonNode node = Utils.jsonMapper().readTree(json);
            if (node != null && node.isArray()) {
                for (JsonNode item : node) {
                    String value = item.asText("").trim();
                    if (!value.isEmpty()) {
                        out.add(value);
                    }
                }
            }
        } catch (Exception e) {
            return List.of();
        }
        return out;
    }

    private static Map<String, Object> snapshot(KnowledgeBaseRow row) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("key", row.kbKey);
        out.put("name", row.name);
        out.put("description", row.description);
        out.put("enabled", row.enabled);
        out.put("embeddingProfileId", row.embeddingProfileId);
        return out;
    }

    private static Map<String, Object> embeddingSnapshot(EmbeddingProfileRow row) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", row.name);
        out.put("baseUrl", row.baseUrl);
        out.put("model", row.model);
        out.put("dimensions", row.dimensions);
        out.put("enabled", row.enabled);
        return out;
    }

    private void deleteStoredFile(String storedPath) {
        if (storedPath == null || storedPath.isBlank()) {
            return;
        }
        try {
            Path path = Path.of(storedPath).normalize();
            if (path.startsWith(storageRoot)) {
                Files.deleteIfExists(path);
            }
        } catch (Exception e) {
            log.warn("删除知识文档文件失败：{}", e.getMessage());
        }
    }

    private static String sanitizeFileName(String fileName) {
        String name = fileName == null || fileName.isBlank() ? "document.txt" : fileName;
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        name = slash >= 0 ? name.substring(slash + 1) : name;
        name = name.replaceAll("[\\r\\n\\t]", "_").trim();
        if (name.isEmpty() || name.equals(".") || name.equals("..")) {
            name = "document.txt";
        }
        return name.length() > 180 ? name.substring(name.length() - 180) : name;
    }

    private static String requireText(String value, String field, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " 不能为空");
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new IllegalArgumentException(field + " 长度不能超过 " + maxLength);
        }
        return trimmed;
    }

    private static String requireHttpUrl(String value, String field) {
        String trimmed = requireText(value, field, 500);
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
            throw new IllegalArgumentException(field + " 必须是 http(s) 地址");
        }
        return trimmed;
    }


    private static int clampInt(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static double round4(double value) {
        return Math.round(value * 10000.0) / 10000.0;
    }
}
