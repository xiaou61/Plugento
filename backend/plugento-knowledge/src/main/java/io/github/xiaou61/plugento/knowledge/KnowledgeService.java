package io.github.xiaou61.plugento.knowledge;

import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.common.util.Digests;
import io.github.xiaou61.plugento.common.util.Json;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.common.util.Json;
import io.github.xiaou61.plugento.kernel.api.knowledge.KnowledgeApi;
import io.github.xiaou61.plugento.kernel.api.knowledge.KnowledgeApi.EvalCaseInput;
import io.github.xiaou61.plugento.kernel.api.knowledge.KnowledgeApi.EvalCaseResult;
import io.github.xiaou61.plugento.kernel.api.knowledge.KnowledgeApi.EvalResult;
import io.github.xiaou61.plugento.kernel.api.knowledge.KnowledgeApi.KnowledgeSourceView;
import io.github.xiaou61.plugento.kernel.api.knowledge.KnowledgeApi.SourceSyncResult;
import io.github.xiaou61.plugento.kernel.api.security.SecretCipher;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import io.github.xiaou61.plugento.knowledge.parse.DocumentParser;
import io.github.xiaou61.plugento.knowledge.parse.EmbeddingClient;
import io.github.xiaou61.plugento.knowledge.parse.TextChunker;
import io.github.xiaou61.plugento.knowledge.persistence.EmbeddingProfileMapper;
import io.github.xiaou61.plugento.knowledge.persistence.EmbeddingProfileRow;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeBaseMapper;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeBaseRow;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeChunkMapper;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeChunkRow;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeCitationMapper;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeCitationRow;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeDocumentMapper;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeDocumentRow;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeSourceMapper;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeSourceRow;
import io.github.xiaou61.plugento.knowledge.parse.OcrClient;
import io.github.xiaou61.plugento.knowledge.vector.VectorIndex;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 知识库核心服务：知识库/文档管理、解析分块、关键词+向量混合检索、引用落库。 */
@Service
public class KnowledgeService implements KnowledgeApi {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeService.class);
    private static final Pattern KB_KEY = Pattern.compile("^[a-z0-9][a-z0-9-]{1,63}$");
    private static final int MAX_VECTOR_CANDIDATES = 2000;

    public record Hit(long kbId, long documentId, long chunkId, String documentName, String anchor, String text,
            double score) {}

    private final KnowledgeBaseMapper baseMapper;
    private final KnowledgeDocumentMapper documentMapper;
    private final KnowledgeChunkMapper chunkMapper;
    private final KnowledgeCitationMapper citationMapper;
    private final EmbeddingProfileMapper embeddingMapper;
    private final SecretCipher secretCipher;
    private final PlatformSettingsApi settingsApi;
    private final KnowledgeEnhancer enhancer;
    private final VectorIndex vectorIndex;
    private final OcrClient ocrClient;
    private final KnowledgeSourceMapper sourceMapper;
    private final DocumentSourceConnector sourceConnector;
    private final Path storageRoot;

    // 外部 Embedding 单次调用约 150ms；查询/分块向量按内容做短期 LRU 缓存并对相同查询做单飞合并。
    private static final long EMBED_CACHE_TTL_MS = 5 * 60_000L;
    private static final int EMBED_CACHE_MAX = 1024;
    private static final long PROFILE_CACHE_TTL_MS = 30_000L;
    private static final int EMBED_CONCURRENCY = 4;
    private final Map<String, CachedEmbedding> embeddingCache = Collections.synchronizedMap(
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, CachedEmbedding> eldest) {
                    return size() > EMBED_CACHE_MAX;
                }
            });
    private final Map<String, CompletableFuture<float[]>> embeddingInFlight = new ConcurrentHashMap<>();
    private final Map<Long, CachedEmbeddingProfile> profileCache = new ConcurrentHashMap<>();

    private record CachedEmbedding(float[] vector, long expiresAt) {}

    private record CachedEmbeddingProfile(long id, String baseUrl, String model, Integer dimensions, String apiKey,
            long expiresAt) {}

    private record EmbeddingProfileView(long id, String baseUrl, String model, Integer dimensions, String apiKey) {}

    public KnowledgeService(KnowledgeBaseMapper baseMapper, KnowledgeDocumentMapper documentMapper,
            KnowledgeChunkMapper chunkMapper, KnowledgeCitationMapper citationMapper,
            EmbeddingProfileMapper embeddingMapper, SecretCipher secretCipher, PlatformSettingsApi settingsApi,
            KnowledgeEnhancer enhancer, VectorIndex vectorIndex, OcrClient ocrClient,
            KnowledgeSourceMapper sourceMapper, DocumentSourceConnector sourceConnector,
            @Value("${plugento.knowledge.dir:data/knowledge}") String storageDir) {
        this.baseMapper = baseMapper;
        this.documentMapper = documentMapper;
        this.chunkMapper = chunkMapper;
        this.citationMapper = citationMapper;
        this.embeddingMapper = embeddingMapper;
        this.secretCipher = secretCipher;
        this.settingsApi = settingsApi;
        this.enhancer = enhancer;
        this.vectorIndex = vectorIndex;
        this.ocrClient = ocrClient;
        this.sourceMapper = sourceMapper;
        this.sourceConnector = sourceConnector;
        this.storageRoot = Path.of(storageDir).toAbsolutePath().normalize();
    }

    // ---------- 知识库 ----------

    public PageResult<KnowledgeBaseView> listBases(long workspaceId, PageQuery query) {
        List<KnowledgeBaseView> items = baseMapper.listByWorkspace(workspaceId).stream().map(this::toBaseView).toList();
        return PageResult.slice(items, query);
    }

    @Transactional
    public KnowledgeBaseView createBase(long workspaceId, long actorId, String key, String name, String description,
            Boolean enabled) {
        String kbKey = key == null ? "" : key.trim();
        if (!KB_KEY.matcher(kbKey).matches()) {
            throw new IllegalArgumentException("知识库 key 必须为小写字母、数字与连字符（2~64 位）");
        }
        if (baseMapper.findByKey(workspaceId, kbKey).isPresent()) {
            throw new IllegalArgumentException("知识库 key 已存在：" + kbKey);
        }
        String cleanName = requireText(name, "name", 100);
        Instant now = Instant.now();
        KnowledgeBaseRow row = new KnowledgeBaseRow();
        row.workspaceId = workspaceId;
        row.kbKey = kbKey;
        row.name = cleanName;
        row.description = truncate(description, 500);
        row.enabled = enabled == null || enabled;
        row.createdBy = actorId;
        row.createdAt = now;
        row.updatedAt = now;
        baseMapper.insert(row);
        Map<String, Object> after = snapshot(row);
        after.put("id", row.id);
        AuditChanges.record(null, after);
        return toBaseView(row);
    }

    @Transactional
    public KnowledgeBaseView updateBase(long workspaceId, String kbKey, String name, String description, Boolean enabled) {
        KnowledgeBaseRow row = requireBase(workspaceId, kbKey);
        Map<String, Object> before = snapshot(row);
        if (name != null) {
            row.name = requireText(name, "name", 100);
        }
        if (description != null) {
            row.description = truncate(description, 500);
        }
        if (enabled != null) {
            row.enabled = enabled;
        }
        row.updatedAt = Instant.now();
        baseMapper.update(row);
        AuditChanges.record(before, snapshot(row));
        return toBaseView(row);
    }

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
            }
            if (docs.size() < 1000) {
                break;
            }
            offset += docs.size();
        }
        chunkMapper.deleteByKb(row.id, workspaceId);
        documentMapper.deleteByKb(row.id, workspaceId);
        baseMapper.delete(row.id, workspaceId);
        AuditChanges.record(before, null);
    }

    private KnowledgeBaseRow requireBase(long workspaceId, String kbKey) {
        return baseMapper.findByKey(workspaceId, kbKey)
                .orElseThrow(() -> new NotFoundException("知识库不存在：" + kbKey));
    }

    // ---------- 文档 ----------

    public PageResult<DocumentView> listDocuments(long workspaceId, String kbKey, PageQuery query) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        List<DocumentView> items = documentMapper.listPage(workspaceId, base.id, query.size(),
                (long) (query.page() - 1) * query.size()).stream().map(doc -> toDocumentView(doc, base.kbKey)).toList();
        return new PageResult<>(items, documentMapper.countByKb(workspaceId, base.id), query.page(), query.size());
    }

    public DocumentView uploadDocument(long workspaceId, long actorId, String kbKey, String fileName, String mimeType,
            byte[] bytes) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        if (bytes == null || bytes.length == 0) {
            throw new IllegalArgumentException("文件内容为空");
        }
        int maxDocMb = settingsApi.getInt(workspaceId, "knowledge.maxDocMB");
        if (bytes.length > maxDocMb * 1024L * 1024L) {
            throw new IllegalArgumentException("文档不能超过 " + maxDocMb + "MB");
        }
        String name = sanitizeFileName(fileName);
        String checksum = Digests.sha256Hex(bytes);
        Instant now = Instant.now();
        Path stored = storageRoot.resolve(String.valueOf(workspaceId)).resolve(String.valueOf(base.id))
                .resolve(UUID.randomUUID().toString().replace("-", "") + "-" + name).normalize();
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
        row.mimeType = truncate(mimeType, 100);
        row.sizeBytes = (long) bytes.length;
        row.checksumSha256 = checksum;
        row.storedPath = stored.toString();
        row.status = "PENDING";
        row.chunkCount = 0;
        row.createdBy = actorId;
        row.createdAt = now;
        row.updatedAt = now;
        documentMapper.insert(row);
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("id", row.id);
        after.put("kbKey", kbKey);
        after.put("name", name);
        after.put("sizeBytes", row.sizeBytes);
        after.put("status", row.status);
        AuditChanges.record(null, after);
        long documentId = row.id;
        Thread.ofVirtual().name("knowledge-index-" + documentId).start(() -> {
            try {
                KnowledgeDocumentRow pending = documentMapper.find(documentId, workspaceId).orElse(null);
                if (pending != null) {
                    indexDocument(pending);
                }
            } catch (RuntimeException e) {
                log.warn("后台索引知识文档失败（doc={}）：{}", documentId, e.getMessage());
            }
        });
        return toDocumentView(row, base.kbKey);
    }

    public DocumentView reindexDocument(long workspaceId, String kbKey, long documentId) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        KnowledgeDocumentRow row = documentMapper.find(documentId, workspaceId)
                .orElseThrow(() -> new NotFoundException("文档不存在：" + documentId));
        if (!row.kbId.equals(base.id)) {
            throw new NotFoundException("文档不存在：" + documentId);
        }
        chunkMapper.deleteByDocument(row.id, workspaceId);
        row.chunkCount = 0;
        indexDocument(row);
        return toDocumentView(row, base.kbKey);
    }

    public int reindexBase(long workspaceId, String kbKey) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        List<KnowledgeDocumentRow> docs = documentMapper.listPage(workspaceId, base.id, 1000, 0);
        for (KnowledgeDocumentRow doc : docs) {
            chunkMapper.deleteByDocument(doc.id, workspaceId);
            doc.chunkCount = 0;
            indexDocument(doc);
        }
        return docs.size();
    }

    public List<ChunkView> listChunks(long workspaceId, String kbKey, long documentId) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        KnowledgeDocumentRow row = documentMapper.find(documentId, workspaceId)
                .orElseThrow(() -> new NotFoundException("文档不存在：" + documentId));
        if (!row.kbId.equals(base.id)) {
            throw new NotFoundException("文档不存在：" + documentId);
        }
        return chunkMapper.listByDocument(workspaceId, documentId).stream()
                .map(chunk -> new ChunkView(
                        chunk.id == null ? 0 : chunk.id,
                        chunk.ordinal == null ? 0 : chunk.ordinal,
                        chunk.anchor == null ? "" : chunk.anchor,
                        chunk.text == null ? "" : chunk.text,
                        chunk.tokenCount == null ? 0 : chunk.tokenCount,
                        Boolean.TRUE.equals(chunk.hasEmbedding)))
                .toList();
    }

    @Transactional
    public void deleteDocument(long workspaceId, String kbKey, long documentId) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        KnowledgeDocumentRow row = documentMapper.find(documentId, workspaceId)
                .orElseThrow(() -> new NotFoundException("文档不存在：" + documentId));
        if (!row.kbId.equals(base.id)) {
            throw new NotFoundException("文档不存在：" + documentId);
        }
        chunkMapper.deleteByDocument(row.id, workspaceId);
        documentMapper.delete(row.id, workspaceId);
        vectorIndex.deleteDocument(workspaceId, documentId);
        deleteStoredFile(row.storedPath);
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("id", row.id);
        before.put("kbKey", kbKey);
        before.put("name", row.name);
        AuditChanges.record(before, null);
    }

    /** 启动恢复：把上次进程退出前未完成解析/向量化的文档重新入索引（幂等重建）。 */
    public void recoverUnfinishedIndexes() {
        for (KnowledgeDocumentRow row : documentMapper.listUnfinished()) {
            chunkMapper.deleteByDocument(row.id, row.workspaceId);
            log.info("恢复未完成的知识文档索引（doc={}，status={}）", row.id, row.status);
            indexDocument(row);
        }
    }

    private void indexDocument(KnowledgeDocumentRow row) {
        Instant now = Instant.now();
        try {
            row.status = "PARSING";
            row.errorMessage = null;
            row.chunkCount = 0;
            row.updatedAt = Instant.now();
            documentMapper.updateStatus(row);
            Path file = Path.of(row.storedPath);
            List<DocumentParser.Section> sections;
            String lowerName = row.name == null ? "" : row.name.toLowerCase(java.util.Locale.ROOT);
            boolean image = lowerName.endsWith(".png") || lowerName.endsWith(".jpg") || lowerName.endsWith(".jpeg");
            if (image) {
                String ocrText = ocrClient.recognize(row.name, row.mimeType, Files.readAllBytes(file));
                if (ocrText == null || ocrText.isBlank()) {
                    throw new IllegalArgumentException("OCR 未配置或未识别到文本，无法解析图片文档");
                }
                sections = List.of(new DocumentParser.Section("OCR", ocrText));
            } else {
                sections = DocumentParser.parse(file, row.name);
                long parsedChars = sections.stream().mapToLong(sec -> sec.text() == null ? 0 : sec.text().strip().length()).sum();
                if (lowerName.endsWith(".pdf") && parsedChars < 20 && ocrClient.configured()) {
                    String ocrText = ocrClient.recognize(row.name, row.mimeType, Files.readAllBytes(file));
                    if (ocrText != null && !ocrText.isBlank()) {
                        sections = List.of(new DocumentParser.Section("OCR", ocrText));
                    }
                }
            }
            int chunkMaxChars = settingsApi.getInt(row.workspaceId, "knowledge.chunkMaxChars");
            int chunkOverlap = settingsApi.getInt(row.workspaceId, "knowledge.chunkOverlap");
            List<TextChunker.Chunk> chunks = TextChunker.chunk(sections, chunkMaxChars, chunkOverlap);
            if (chunks.isEmpty()) {
                throw new IllegalArgumentException("未解析到可用文本内容");
            }
            EmbeddingProfileView embedding = embeddingProfile(row.workspaceId);
            String embeddingModel = null;
            List<byte[]> vectors = null;
            boolean lexicalOnly = true;
            if (embedding != null) {
                try {
                    row.status = "EMBEDDING";
                    row.updatedAt = Instant.now();
                    documentMapper.updateStatus(row);
                    vectors = embedChunks(embedding, chunks);
                    embeddingModel = embedding.model();
                    lexicalOnly = false;
                } catch (Exception e) {
                    log.warn("知识文档向量化失败，降级为关键词索引（doc={}）：{}", row.id, e.getMessage());
                    vectors = null;
                    embeddingModel = null;
                }
            }
            List<KnowledgeChunkRow> insertedChunks = new ArrayList<>();
            for (int i = 0; i < chunks.size(); i++) {
                TextChunker.Chunk chunk = chunks.get(i);
                KnowledgeChunkRow chunkRow = new KnowledgeChunkRow();
                chunkRow.workspaceId = row.workspaceId;
                chunkRow.kbId = row.kbId;
                chunkRow.documentId = row.id;
                chunkRow.ordinal = i;
                chunkRow.text = chunk.text();
                chunkRow.tokenCount = chunk.tokenCount();
                chunkRow.anchor = truncate(chunk.anchor(), 255);
                chunkRow.contentHash = Digests.sha256Hex(chunk.text());
                chunkRow.embedding = vectors == null ? null : vectors.get(i);
                chunkRow.embeddingModel = embeddingModel;
                chunkRow.createdAt = now;
                chunkMapper.insert(chunkRow);
                insertedChunks.add(chunkRow);
            }
            if (vectors != null) {
                List<VectorIndex.Entry> entries = new ArrayList<>();
                for (int i = 0; i < insertedChunks.size(); i++) {
                    entries.add(new VectorIndex.Entry(insertedChunks.get(i).id, EmbeddingClient.fromBytes(vectors.get(i))));
                }
                vectorIndex.upsert(row.workspaceId, row.kbId, row.id, entries);
            }
            row.status = lexicalOnly ? "READY_LEXICAL" : "READY";
            row.errorMessage = null;
            row.chunkCount = chunks.size();
            row.indexedAt = Instant.now();
            row.updatedAt = Instant.now();
            documentMapper.updateStatus(row);
        } catch (Exception e) {
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            row.status = "FAILED";
            row.errorMessage = truncate(message, 1000);
            row.chunkCount = 0;
            row.updatedAt = Instant.now();
            documentMapper.updateStatus(row);
        }
    }

    // ---------- 检索 ----------

    public List<Hit> retrieve(long workspaceId, String query, int topK) {
        return retrieve(workspaceId, query, topK, null);
    }

    /** kbKeys 为 null 表示使用全部启用知识库；空列表表示不使用任何知识库；否则仅匹配指定 kbKey。 */
    public List<Hit> retrieve(long workspaceId, String query, int topK, List<String> kbKeys) {
        List<Long> kbIds = baseMapper.listByWorkspace(workspaceId).stream()
                .filter(base -> base.enabled == null || base.enabled)
                .filter(base -> kbKeys == null || kbKeys.contains(base.kbKey))
                .map(base -> base.id)
                .toList();
        return search(workspaceId, kbIds, query, topK);
    }

    public List<SearchHit> search(long workspaceId, String kbKey, String query, int topK) {
        List<Long> kbIds = new ArrayList<>();
        if (kbKey != null && !kbKey.isBlank()) {
            kbIds.add(requireBase(workspaceId, kbKey).id);
        } else {
            baseMapper.listByWorkspace(workspaceId).stream()
                    .filter(base -> base.enabled == null || base.enabled)
                    .forEach(base -> kbIds.add(base.id));
        }
        return search(workspaceId, kbIds, query, topK).stream()
                .map(hit -> new SearchHit(hit.chunkId(), hit.documentId(), hit.documentName(), hit.anchor(),
                        truncate(hit.text(), 500), hit.score()))
                .toList();
    }

    public List<Hit> search(long workspaceId, List<Long> kbIds, String query, int topK) {
        return search(workspaceId, kbIds, query, topK, settingsApi.effectiveValues(workspaceId));
    }

    private List<Hit> search(long workspaceId, List<Long> kbIds, String query, int topK,
            Map<String, Object> settings) {
        String cleaned = query == null ? "" : query.trim();
        if (cleaned.isEmpty() || kbIds == null || kbIds.isEmpty()) {
            return List.of();
        }
        int limit = Math.max(1, Math.min(topK <= 0 ? 5 : topK, 20));
        Map<Long, Hit> merged = new LinkedHashMap<>();
        for (String variant : enhancer.rewriteQueries(workspaceId, cleaned, settings)) {
            for (Hit hit : searchCore(workspaceId, kbIds, variant, limit)) {
                merged.putIfAbsent(hit.chunkId(), hit);
            }
        }
        List<Hit> hits = new ArrayList<>(merged.values());
        if (hits.size() > limit) {
            hits = new ArrayList<>(hits.subList(0, limit));
        }
        return enhancer.rerank(workspaceId, cleaned, hits, settings);
    }

    private List<Hit> searchCore(long workspaceId, List<Long> kbIds, String cleanedQuery, int limit) {
        Map<Long, ChunkScore> fused = new LinkedHashMap<>();

        List<KnowledgeChunkRow> lexical = new ArrayList<>();
        try {
            lexical = chunkMapper.searchLexical(workspaceId, kbIds, cleanedQuery, 30);
        } catch (RuntimeException e) {
            log.debug("全文检索不可用，降级为 LIKE：{}", e.getMessage());
        }
        if (lexical.isEmpty() && cleanedQuery.length() <= 80) {
            try {
                lexical = chunkMapper.searchLike(workspaceId, kbIds, cleanedQuery, 10);
            } catch (RuntimeException e) {
                log.debug("LIKE 检索失败：{}", e.getMessage());
            }
        }
        for (int i = 0; i < lexical.size(); i++) {
            KnowledgeChunkRow row = lexical.get(i);
            fused.computeIfAbsent(row.id, id -> new ChunkScore(row))
                    .lexicalRank = i + 1;
        }

        EmbeddingProfileView embedding = embeddingProfile(workspaceId);
        if (embedding != null) {
            try {
                float[] queryVector = embedCached(embedding, cleanedQuery);
                List<VectorIndex.Match> matches = vectorIndex.search(workspaceId, kbIds, queryVector, 30);
                if (!matches.isEmpty()) {
                    List<Long> ids = matches.stream().map(VectorIndex.Match::chunkId).toList();
                    Map<Long, KnowledgeChunkRow> rowsById = new LinkedHashMap<>();
                    for (KnowledgeChunkRow chunkRow : chunkMapper.findByIds(workspaceId, ids)) {
                        rowsById.put(chunkRow.id, chunkRow);
                    }
                    int rank = 0;
                    for (VectorIndex.Match match : matches) {
                        KnowledgeChunkRow chunkRow = rowsById.get(match.chunkId());
                        if (chunkRow == null) {
                            continue;
                        }
                        rank++;
                        fused.computeIfAbsent(chunkRow.id, id -> new ChunkScore(chunkRow)).vectorRank = rank;
                    }
                }
            } catch (RuntimeException e) {
                log.warn("向量检索失败，仅使用关键词检索：{}", e.getMessage());
            }
        }

        List<ChunkScore> ordered = new ArrayList<>(fused.values());
        for (ChunkScore score : ordered) {
            if (score.lexicalRank > 0) {
                score.rrf += 1.0 / (60 + score.lexicalRank);
            }
            if (score.vectorRank > 0) {
                score.rrf += 1.0 / (60 + score.vectorRank);
            }
        }
        ordered.sort(Comparator.comparingDouble((ChunkScore s) -> s.rrf).reversed());
        List<Hit> hits = new ArrayList<>();
        for (ChunkScore score : ordered) {
            if (hits.size() >= limit) {
                break;
            }
            KnowledgeChunkRow row = score.row;
            hits.add(new Hit(row.kbId, row.documentId, row.id,
                    row.documentName == null ? "" : row.documentName,
                    row.anchor == null ? "" : row.anchor, row.text, score.rrf));
        }
        return hits;
    }

    private static final class ChunkScore {
        final KnowledgeChunkRow row;
        int lexicalRank;
        int vectorRank;
        double rrf;

        ChunkScore(KnowledgeChunkRow row) {
            this.row = row;
        }
    }

    private record VectorHit(KnowledgeChunkRow row, double score) {}

    /** 下一个可用引用序号（1 起）；同一 Run 的上下文增强与知识检索工具引用顺序追加，不互相覆盖。 */
    public int nextCitationRank(long workspaceId, long runId) {
        return citationMapper.maxRank(workspaceId, runId) + 1;
    }

    public void recordCitations(long workspaceId, long sessionId, long runId, List<Hit> hits) {
        Instant now = Instant.now();
        int rank = nextCitationRank(workspaceId, runId) - 1;
        for (Hit hit : hits) {
            rank++;
            KnowledgeCitationRow row = new KnowledgeCitationRow();
            row.workspaceId = workspaceId;
            row.runId = runId;
            row.sessionId = sessionId;
            row.kbId = hit.kbId();
            row.documentId = hit.documentId();
            row.chunkId = hit.chunkId();
            row.rankNo = rank;
            row.score = hit.score();
            row.documentNameSnapshot = truncate(hit.documentName(), 255);
            row.anchorSnapshot = truncate(hit.anchor(), 255);
            row.snippetSnapshot = truncate(hit.text(), 2000);
            row.createdAt = now;
            citationMapper.insert(row);
        }
    }

    public List<CitationView> listCitations(long workspaceId, long runId) {
        return citationMapper.listByRun(workspaceId, runId).stream()
                .map(row -> new CitationView(row.id, row.kbId, row.documentId, row.chunkId, row.rankNo, row.score,
                        row.documentNameSnapshot, row.anchorSnapshot, row.snippetSnapshot))
                .toList();
    }

    // ---------- Embedding 配置 ----------

    public EmbeddingView getEmbedding(long workspaceId) {
        EmbeddingProfileRow row = embeddingMapper.findAny(workspaceId).orElse(null);
        if (row == null) {
            return null;
        }
        return new EmbeddingView(row.id, row.name, row.baseUrl, row.model, row.dimensions,
                row.apiKeyEnc != null && !row.apiKeyEnc.isBlank(), row.enabled == null || row.enabled);
    }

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
        row.name = truncate(name, 100);
        row.providerKind = row.providerKind == null ? "openai" : row.providerKind;
        row.baseUrl = truncate(baseUrl, 500);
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
            embeddingMapper.update(row);
        }
        AuditChanges.record(before, embeddingSnapshot(row));
        profileCache.remove(workspaceId);
        embeddingCache.clear();
        return new EmbeddingView(row.id, row.name, row.baseUrl, row.model, row.dimensions,
                row.apiKeyEnc != null && !row.apiKeyEnc.isBlank(), row.enabled == null || row.enabled);
    }

    private EmbeddingProfileView embeddingProfile(long workspaceId) {
        long now = System.currentTimeMillis();
        CachedEmbeddingProfile cached = profileCache.get(workspaceId);
        if (cached != null && cached.expiresAt() > now) {
            return new EmbeddingProfileView(cached.id(), cached.baseUrl(), cached.model(), cached.dimensions(),
                    cached.apiKey());
        }
        EmbeddingProfileRow row = embeddingMapper.findDefault(workspaceId).orElse(null);
        if (row == null) {
            profileCache.remove(workspaceId);
            return null;
        }
        CachedEmbeddingProfile fresh = new CachedEmbeddingProfile(row.id, row.baseUrl, row.model, row.dimensions,
                decryptApiKey(row), now + PROFILE_CACHE_TTL_MS);
        profileCache.put(workspaceId, fresh);
        return new EmbeddingProfileView(fresh.id(), fresh.baseUrl(), fresh.model(), fresh.dimensions(),
                fresh.apiKey());
    }

    /** 带 LRU/TTL 缓存与单飞合并的 Embedding 调用：相同文本只请求外部服务一次。 */
    private float[] embedCached(EmbeddingProfileView profile, String text) {
        String key = profile.id() + "|" + profile.model() + "|" + text;
        long now = System.currentTimeMillis();
        CachedEmbedding cached = embeddingCache.get(key);
        if (cached != null && cached.expiresAt() > now) {
            return cached.vector();
        }
        CompletableFuture<float[]> mine = new CompletableFuture<>();
        CompletableFuture<float[]> existing = embeddingInFlight.putIfAbsent(key, mine);
        if (existing != null) {
            try {
                return existing.join();
            } catch (RuntimeException ignored) {
                // 并发请求失败时回退为自行重试一次
            }
        } else {
            try {
                float[] vector = EmbeddingClient.embed(profile.baseUrl(), profile.model(), profile.apiKey(), text,
                        profile.dimensions());
                embeddingCache.put(key, new CachedEmbedding(vector, now + EMBED_CACHE_TTL_MS));
                mine.complete(vector);
                return vector;
            } catch (RuntimeException e) {
                mine.completeExceptionally(e);
                throw e;
            } finally {
                embeddingInFlight.remove(key, mine);
            }
        }
        float[] vector = EmbeddingClient.embed(profile.baseUrl(), profile.model(), profile.apiKey(), text,
                profile.dimensions());
        embeddingCache.put(key, new CachedEmbedding(vector, now + EMBED_CACHE_TTL_MS));
        return vector;
    }

    private List<byte[]> embedChunks(EmbeddingProfileView profile, List<TextChunker.Chunk> chunks) throws Exception {
        Semaphore permits = new Semaphore(EMBED_CONCURRENCY);
        List<Future<byte[]>> futures = new ArrayList<>();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (TextChunker.Chunk chunk : chunks) {
                futures.add(executor.submit(() -> {
                    permits.acquire();
                    try {
                        return EmbeddingClient.toBytes(embedCached(profile, chunk.text()));
                    } finally {
                        permits.release();
                    }
                }));
            }
            List<byte[]> out = new ArrayList<>();
            for (Future<byte[]> future : futures) {
                try {
                    out.add(future.get());
                } catch (ExecutionException e) {
                    for (Future<byte[]> pending : futures) {
                        pending.cancel(true);
                    }
                    if (e.getCause() instanceof RuntimeException runtime) {
                        throw runtime;
                    }
                    throw new IllegalStateException(e.getCause() == null ? e : e.getCause());
                }
            }
            return out;
        }
    }

    private EmbeddingView toEmbeddingView(EmbeddingProfileRow row) {
        return new EmbeddingView(row.id, row.name, row.baseUrl, row.model, row.dimensions,
                row.apiKeyEnc != null && !row.apiKeyEnc.isBlank(), row.enabled == null || row.enabled);
    }

    private String decryptApiKey(EmbeddingProfileRow row) {
        if (row.apiKeyEnc == null || row.apiKeyEnc.isBlank()) {
            return "";
        }
        return secretCipher.decrypt(row.apiKeyEnc);
    }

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
                : saved == null ? "" : decryptApiKey(saved);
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
            return new EmbeddingTestResult(false, truncate(message, 300), elapsed);
        }
    }

    @Override
    public float[] embedText(long workspaceId, String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        EmbeddingProfileView embedding = embeddingProfile(workspaceId);
        if (embedding == null) {
            return null;
        }
        try {
            return embedCached(embedding, text);
        } catch (RuntimeException e) {
            log.debug("Embedding 调用失败，降级为无提示：{}", e.getMessage());
            return null;
        }
    }

    // ---------- helpers ----------

    private KnowledgeBaseView toBaseView(KnowledgeBaseRow row) {
        return new KnowledgeBaseView(row.id, row.kbKey, row.name, row.description == null ? "" : row.description,
                row.enabled == null || row.enabled, row.createdAt, row.updatedAt);
    }

    private DocumentView toDocumentView(KnowledgeDocumentRow row, String kbKey) {
        return new DocumentView(row.id, kbKey, row.name, row.mimeType == null ? "" : row.mimeType,
                row.sizeBytes == null ? 0 : row.sizeBytes, row.status, row.errorMessage,
                row.chunkCount == null ? 0 : row.chunkCount, row.createdAt, row.indexedAt);
    }

    private static Map<String, Object> snapshot(KnowledgeBaseRow row) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("key", row.kbKey);
        out.put("name", row.name);
        out.put("description", row.description);
        out.put("enabled", row.enabled);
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

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    // ---------- rc.3 Phase 3：召回质量评测与文档源同步 ----------

    @Override
    public EvalResult evaluate(long workspaceId, String kbKey, List<EvalCaseInput> cases, int topK) {
        int k = Math.max(1, Math.min(topK <= 0 ? 5 : topK, 20));
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        List<Long> kbIds = List.of(base.id);
        Map<String, Object> settings = settingsApi.effectiveValues(workspaceId);
        List<EvalCaseResult> results = new ArrayList<>();
        int top1 = 0;
        int recall = 0;
        double mrr = 0;
        if (cases != null) {
            for (EvalCaseInput item : cases) {
                if (item == null || item.query() == null || item.query().isBlank()) {
                    continue;
                }
                List<SearchHit> hits = search(workspaceId, kbIds, item.query(), k, settings).stream()
                        .map(hit -> new SearchHit(hit.chunkId(), hit.documentId(), hit.documentName(), hit.anchor(),
                                truncate(hit.text(), 500), hit.score()))
                        .toList();
                String expected = item.expectedDocumentName() == null ? "" : item.expectedDocumentName().trim();
                int rank = 0;
                if (!expected.isEmpty()) {
                    for (int i = 0; i < hits.size(); i++) {
                        String docName = hits.get(i).documentName() == null ? "" : hits.get(i).documentName();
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
                results.add(new EvalCaseResult(item.query(), expected, top1Hit, recallHit, rank, hits));
            }
        }
        int total = results.size();
        double denom = total == 0 ? 1.0 : total;
        return new EvalResult(total, round4(top1 / denom), round4(recall / denom), round4(mrr / denom), results);
    }

    private static double round4(double value) {
        return Math.round(value * 10000.0) / 10000.0;
    }

    @Override
    public List<KnowledgeSourceView> listSources(long workspaceId, String kbKey) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        return sourceMapper.listByBase(workspaceId, base.id).stream().map(this::toSourceView).toList();
    }

    @Override
    @Transactional
    public KnowledgeSourceView createSource(long workspaceId, long actorId, String kbKey, String name,
            String connectorType, String config, Map<String, String> secrets) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        String cleanName = requireText(name, "name", 100);
        String type = DocumentSourceConnector.normalizeType(connectorType);
        String cleanConfig = config == null || config.isBlank() ? "{}" : config.trim();
        Map<String, String> cleanSecrets = cleanSourceSecrets(secrets);
        DocumentSourceConnector.validate(type, cleanConfig, cleanSecrets);
        Instant now = Instant.now();
        KnowledgeSourceRow row = new KnowledgeSourceRow();
        row.workspaceId = workspaceId;
        row.kbId = base.id;
        row.name = cleanName;
        row.connectorType = type;
        row.configJson = cleanConfig;
        row.secretsEnc = cleanSecrets.isEmpty() ? null : secretCipher.encrypt(Json.stringify(cleanSecrets));
        row.status = "IDLE";
        row.lastSyncedCount = 0;
        row.createdBy = actorId;
        row.createdAt = now;
        row.updatedAt = now;
        sourceMapper.insert(row);
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("id", row.id);
        after.put("kbKey", kbKey);
        after.put("name", cleanName);
        after.put("connectorType", row.connectorType);
        AuditChanges.record(null, after);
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
        Instant now = Instant.now();
        try {
            List<DocumentSourceConnector.SourceDoc> docs = sourceConnector.fetch(row.connectorType, row.configJson,
                    readSourceSecrets(row.secretsEnc));
            int synced = 0;
            for (DocumentSourceConnector.SourceDoc doc : docs) {
                String fileName = sanitizeFileName(doc.title()) + ".md";
                byte[] bytes = doc.content().getBytes(java.nio.charset.StandardCharsets.UTF_8);
                // 同名文档按内容校验去重：内容未变跳过，变更或存在重复则替换（BUG-02）
                java.util.List<KnowledgeDocumentRow> existing = documentMapper.listByName(workspaceId, base.id, fileName);
                if (existing.size() == 1 && Digests.sha256Hex(bytes).equals(existing.get(0).checksumSha256)
                        && !"FAILED".equals(existing.get(0).status)) {
                    synced++;
                    continue;
                }
                for (KnowledgeDocumentRow old : existing) {
                    deleteDocument(workspaceId, kbKey, old.id);
                }
                uploadDocument(workspaceId, actorId, kbKey, fileName, "text/markdown", bytes);
                synced++;
            }
            sourceMapper.updateSyncResult(row.id, "SYNCED", null, now, synced, now);
            return new SourceSyncResult(synced, "SYNCED", null);
        } catch (RuntimeException e) {
            String message = truncate(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(), 1000);
            sourceMapper.updateSyncResult(row.id, "ERROR", message, now,
                    row.lastSyncedCount == null ? 0 : row.lastSyncedCount, now);
            return new SourceSyncResult(0, "ERROR", message);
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
            var node = Json.mapper().readTree(secretCipher.decrypt(secretsEnc));
            if (node != null && node.isObject()) {
                node.properties().forEach(entry -> out.put(entry.getKey(), entry.getValue().asText("")));
            }
        } catch (RuntimeException e) {
            throw new IllegalStateException("文档源凭据解密失败");
        }
        return out;
    }

    private KnowledgeSourceView toSourceView(KnowledgeSourceRow row) {
        java.util.List<String> secretNames = new java.util.ArrayList<>();
        if (row.secretsEnc != null && !row.secretsEnc.isBlank()) {
            try {
                var node = Json.mapper().readTree(secretCipher.decrypt(row.secretsEnc));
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
                row.lastSyncedCount == null ? 0 : row.lastSyncedCount, row.createdAt, secretNames);
    }
}
