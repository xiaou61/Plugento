package io.github.xiaou61.plugento.knowledge.retrieve;

import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.acl.AclApi;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import io.github.xiaou61.plugento.knowledge.EmbeddingSupport;
import io.github.xiaou61.plugento.knowledge.KnowledgeEnhancer;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeBaseMapper;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeBaseRow;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeChunkMapper;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeChunkRow;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeRetrievalLogMapper;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeRetrievalLogRow;
import io.github.xiaou61.plugento.knowledge.vector.VectorIndex;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/**
 * 知识检索管线（知识库 v2）：
 * QueryPlan（多轮上下文 / 改写）→ Recall（关键词 + 向量，加权 RRF，候选池 40）→
 * EvidenceJudge（可选，独立判断模型或外部重排）→ 多跳扩展（深度模式，高分证据提词再召回）→
 * 选定 topK（每文档上限 + 父段 / 邻块上下文）→ 检索日志。
 */
@Service
public class RetrievalPipeline {

    private static final Logger log = LoggerFactory.getLogger(RetrievalPipeline.class);

    static final int RECALL_PER_VARIANT = 30;
    static final int RECALL_POOL = 40;
    static final int JUDGE_LIMIT = 16;
    static final int HOP_LIMIT = 20;
    static final int CONTEXT_MAX_CHARS = 1800;

    public static final String SOURCE_RUN = "RUN";
    public static final String SOURCE_TOOL = "TOOL";
    public static final String SOURCE_TEST = "TEST";
    public static final String SOURCE_ASK = "ASK";
    public static final String SOURCE_EVAL = "EVAL";

    public record RetrieveRequest(long workspaceId, String query, int topK, List<String> kbKeys,
            List<String> recentTurns, Long userId, String source, Long runId, Long sessionId,
            List<String> tags, Integer modeOverride, boolean debug) {

        public RetrieveRequest {
            tags = tags == null ? List.of() : List.copyOf(tags);
        }

        public static RetrieveRequest of(long workspaceId, String query, int topK, List<String> kbKeys,
                List<String> recentTurns, Long userId, String source, Long runId, Long sessionId) {
            return new RetrieveRequest(workspaceId, query, topK, kbKeys, recentTurns, userId, source, runId, sessionId,
                    List.of(), null, false);
        }

        public static RetrieveRequest of(long workspaceId, String query, int topK, List<String> kbKeys,
                List<String> recentTurns, Long userId, String source, Long runId, Long sessionId, List<String> tags) {
            return new RetrieveRequest(workspaceId, query, topK, kbKeys, recentTurns, userId, source, runId, sessionId,
                    tags, null, false);
        }
    }

    public record DebugCandidate(long chunkId, long documentId, String documentName, String anchor, String snippet,
            int lexicalRank, int vectorRank, double fusedScore, Double judgeScore, int finalRank, boolean injected) {}

    public record Debug(int mode, int rounds, int candidateCount, int judgedCount, long latencyMs,
            List<String> variants, List<String> hops, List<DebugCandidate> candidates) {}

    public record Outcome(List<KnowledgeHit> hits, int mode, int rounds, int candidateCount, int judgedCount,
            Debug debug) {}

    private static final class Acc {
        final KnowledgeChunkRow row;
        double rrf;
        int lexicalRank;
        int vectorRank;
        Double judgeScore;
        List<String> keywords = List.of();
        int hop;
        int finalRank;
        boolean injected;

        Acc(KnowledgeChunkRow row) {
            this.row = row;
        }
    }

    private static final Comparator<Acc> JUDGE_ORDER = Comparator
            .comparingDouble((Acc a) -> a.judgeScore == null ? -1 : a.judgeScore).reversed()
            .thenComparingInt(a -> a.hop)
            .thenComparing(Comparator.comparingDouble((Acc a) -> a.rrf).reversed());

    private record Variant(String text, double weight) {}

    private record KbEntry(long kbId, EmbeddingSupport.Profile profile) {}

    private final KnowledgeBaseMapper baseMapper;
    private final KnowledgeChunkMapper chunkMapper;
    private final EmbeddingSupport embeddingSupport;
    private final VectorIndex vectorIndex;
    private final KnowledgeEnhancer enhancer;
    private final EvidenceJudge evidenceJudge;
    private final PlatformSettingsApi settingsApi;
    private final KnowledgeRetrievalLogMapper logMapper;
    private final AclApi aclApi;
    private final RetrievalCache cache;

    public RetrievalPipeline(KnowledgeBaseMapper baseMapper, KnowledgeChunkMapper chunkMapper,
            EmbeddingSupport embeddingSupport, VectorIndex vectorIndex, KnowledgeEnhancer enhancer,
            EvidenceJudge evidenceJudge, PlatformSettingsApi settingsApi, KnowledgeRetrievalLogMapper logMapper,
            AclApi aclApi, RetrievalCache cache) {
        this.baseMapper = baseMapper;
        this.chunkMapper = chunkMapper;
        this.embeddingSupport = embeddingSupport;
        this.vectorIndex = vectorIndex;
        this.enhancer = enhancer;
        this.evidenceJudge = evidenceJudge;
        this.settingsApi = settingsApi;
        this.logMapper = logMapper;
        this.aclApi = aclApi;
        this.cache = cache;
    }

    /** 检索入口（ADR-0097）：普通请求走短 TTL 结果缓存；debug / 测试 / 评测请求直通不缓存。 */
    public Outcome retrieve(RetrieveRequest req) {
        if (cache == null || req == null || req.debug()
                || SOURCE_TEST.equals(req.source()) || SOURCE_EVAL.equals(req.source())) {
            return retrieveUncached(req);
        }
        long aclVersion = aclApi == null ? 0L : aclApi.aclVersion(req.workspaceId());
        RetrievalCache.Key key = RetrievalCache.key(req, aclVersion);
        Outcome cached = cache.get(key);
        if (cached != null) {
            return cached;
        }
        Outcome fresh = retrieveUncached(req);
        cache.put(key, fresh);
        return fresh;
    }

    /** 文档分块/配置变化时按工作区失效检索缓存（由 KnowledgeService / KnowledgeChunkStore 调用）。 */
    public void invalidateWorkspace(long workspaceId) {
        if (cache != null) {
            cache.invalidate(workspaceId);
        }
    }

    private Outcome retrieveUncached(RetrieveRequest req) {
        long started = System.currentTimeMillis();
        String query = req.query() == null ? "" : req.query().trim();
        if (query.isEmpty()) {
            return new Outcome(List.of(), 0, 0, 0, 0, null);
        }
        Map<String, Object> settings = settingsApi.effectiveValues(req.workspaceId());
        List<KnowledgeBaseRow> bases = baseMapper.listByWorkspace(req.workspaceId()).stream()
                .filter(base -> base.enabled == null || base.enabled)
                .filter(base -> req.kbKeys() == null || req.kbKeys().contains(base.kbKey))
                .filter(base -> req.userId() == null || aclAllowed(req.workspaceId(), base.id, req.userId()))
                .toList();
        if (bases.isEmpty()) {
            return new Outcome(List.of(), 0, 0, 0, 0, null);
        }
        int configuredMode = clamp(intSetting(settings, "knowledge.retrievalMode", 0), 0, 2);
        int mode = req.modeOverride() == null ? configuredMode : clamp(req.modeOverride(), 0, 2);
        boolean legacyRerank = Boolean.TRUE.equals(settings.get("knowledge.rerank"));
        boolean judgeEnabled = mode >= 1 || legacyRerank;
        boolean multiHop = mode >= 2;
        int topK = clamp(req.topK() > 0 ? req.topK() : intSetting(settings, "knowledge.topK", 5), 1, 20);
        int judgeProvider = clamp(intSetting(settings, "knowledge.judgeProvider", 0), 0, 2);
        int judgeProfileId = intSetting(settings, "knowledge.judgeProfileId", 0);
        int minJudgeScore = clamp(intSetting(settings, "knowledge.minJudgeScore", 4), 0, 10);
        int maxHops = clamp(intSetting(settings, "knowledge.maxHops", 1), 1, 2);
        int maxPerDoc = clamp(intSetting(settings, "knowledge.maxPerDocument", 2), 1, 5);
        boolean rewrite = Boolean.TRUE.equals(settings.get("knowledge.queryRewrite"));

        List<KbEntry> kbEntries = new ArrayList<>();
        for (KnowledgeBaseRow base : bases) {
            kbEntries.add(new KbEntry(base.id, embeddingSupport.resolve(req.workspaceId(), base.embeddingProfileId)));
        }

        List<Variant> variants = buildVariants(req.workspaceId(), query, req.recentTurns(), rewrite, settings);
        Map<Long, Acc> allPool = new LinkedHashMap<>();
        Map<Long, Acc> pool = new LinkedHashMap<>();
        Map<Long, Boolean> docAclCache = new HashMap<>();
        for (Variant variant : variants) {
            recallInto(pool, allPool, null, req.workspaceId(), kbEntries, variant.text(), variant.weight(),
                    RECALL_PER_VARIANT, req.tags(), req.userId(), docAclCache);
        }
        List<Acc> ranked = topByRrf(pool, RECALL_POOL);

        List<Acc> accepted;
        int rounds = 0;
        int judgedCount = 0;
        boolean judgeUsable = false;
        if (judgeEnabled) {
            List<Acc> judgedPool = ranked.subList(0, Math.min(JUDGE_LIMIT, ranked.size()));
            Map<Long, EvidenceJudge.Verdict> verdicts = runJudge(req.workspaceId(), query, judgedPool, List.of(),
                    judgeProvider, judgeProfileId);
            if (verdicts == null) {
                accepted = new ArrayList<>(ranked);
            } else {
                judgeUsable = true;
                judgedCount += judgedPool.size();
                accepted = new ArrayList<>();
                for (Acc acc : judgedPool) {
                    EvidenceJudge.Verdict verdict = verdicts.get(acc.row.id);
                    if (verdict == null) {
                        continue;
                    }
                    acc.judgeScore = (double) verdict.score();
                    acc.keywords = verdict.keywords() == null ? List.of() : verdict.keywords();
                    if (verdict.score() >= minJudgeScore) {
                        accepted.add(acc);
                    }
                }
                accepted.sort(JUDGE_ORDER);
            }
        } else {
            accepted = new ArrayList<>(ranked);
        }

        List<String> hopQueries = new ArrayList<>();
        if (judgeEnabled && judgeUsable && multiHop) {
            Set<Long> seen = new LinkedHashSet<>(allPool.keySet());
            for (int hop = 1; hop <= maxHops; hop++) {
                List<Acc> evidence = accepted.subList(0, Math.min(3, accepted.size()));
                if (evidence.isEmpty()) {
                    break;
                }
                List<String> keywords = extractKeywords(evidence, query);
                if (keywords.isEmpty()) {
                    break;
                }
                String hopQuery = String.join(" ", keywords);
                hopQueries.add(hopQuery);
                Map<Long, Acc> hopPool = new LinkedHashMap<>();
                recallInto(hopPool, allPool, seen, req.workspaceId(), kbEntries, hopQuery, 1.0, HOP_LIMIT,
                        req.tags(), req.userId(), docAclCache);
                List<Acc> hopRanked = topByRrf(hopPool, HOP_LIMIT);
                if (hopRanked.isEmpty()) {
                    break;
                }
                seen.addAll(hopPool.keySet());
                rounds = hop;
                List<String> evidenceSoFar = new ArrayList<>();
                for (Acc acc : evidence) {
                    evidenceSoFar.add(Utils.truncate(acc.row.text, 200));
                }
                List<Acc> toJudge = hopRanked.subList(0, Math.min(JUDGE_LIMIT, hopRanked.size()));
                Map<Long, EvidenceJudge.Verdict> verdicts = runJudge(req.workspaceId(), query, toJudge, evidenceSoFar,
                        judgeProvider, judgeProfileId);
                if (verdicts == null) {
                    break;
                }
                judgedCount += toJudge.size();
                List<Acc> newAccepted = new ArrayList<>();
                for (Acc acc : toJudge) {
                    EvidenceJudge.Verdict verdict = verdicts.get(acc.row.id);
                    if (verdict == null) {
                        continue;
                    }
                    acc.hop = hop;
                    acc.judgeScore = (double) verdict.score();
                    acc.keywords = verdict.keywords() == null ? List.of() : verdict.keywords();
                    if (verdict.score() >= minJudgeScore) {
                        newAccepted.add(acc);
                    }
                }
                if (newAccepted.isEmpty()) {
                    break;
                }
                accepted.addAll(newAccepted);
                accepted.sort(JUDGE_ORDER);
            }
        }

        // 选定 topK：每文档上限 + 上下文（父段 / 邻块）
        List<KnowledgeHit> hits = new ArrayList<>();
        Map<Long, Integer> perDoc = new HashMap<>();
        int rank = 0;
        for (Acc acc : accepted) {
            if (hits.size() >= topK) {
                break;
            }
            int docCount = perDoc.getOrDefault(acc.row.documentId, 0);
            if (docCount >= maxPerDoc) {
                continue;
            }
            perDoc.put(acc.row.documentId, docCount + 1);
            rank++;
            acc.finalRank = rank;
            acc.injected = true;
            hits.add(toHit(req.workspaceId(), acc));
        }

        long latency = System.currentTimeMillis() - started;
        logRetrieval(req, settings, mode, kbEntries, allPool.size(), judgedCount, hits, rounds, latency);
        Debug debug = null;
        if (req.debug()) {
            List<DebugCandidate> candidates = new ArrayList<>();
            List<Acc> debugAccs = new ArrayList<>(allPool.values());
            debugAccs.sort((a, b) -> {
                int rankA = a.finalRank > 0 ? a.finalRank : Integer.MAX_VALUE;
                int rankB = b.finalRank > 0 ? b.finalRank : Integer.MAX_VALUE;
                if (rankA != rankB) {
                    return Integer.compare(rankA, rankB);
                }
                return Double.compare(b.rrf, a.rrf);
            });
            for (Acc acc : debugAccs) {
                if (candidates.size() >= 50) {
                    break;
                }
                candidates.add(new DebugCandidate(acc.row.id, acc.row.documentId,
                        acc.row.documentName == null ? "" : acc.row.documentName,
                        acc.row.anchor == null ? "" : acc.row.anchor, Utils.truncate(acc.row.text, 160),
                        acc.lexicalRank, acc.vectorRank, round4(acc.rrf), acc.judgeScore, acc.finalRank,
                        acc.injected));
            }
            debug = new Debug(mode, rounds, allPool.size(), judgedCount, latency,
                    variants.stream().map(Variant::text).toList(), hopQueries, candidates);
        }
        return new Outcome(hits, mode, rounds, allPool.size(), judgedCount, debug);
    }

    private boolean aclAllowed(long workspaceId, long kbId, Long userId) {
        try {
            return aclApi == null || aclApi.isAllowed(workspaceId, "knowledge_base", kbId, userId, null, "USE");
        } catch (RuntimeException e) {
            log.debug("知识库 ACL 判定失败，按默认放行：{}", e.getMessage());
            return true;
        }
    }

    /** 文档级 ACL（resourceType=knowledge_document，无条目默认放行）；同一次检索内按文档缓存判定结果。 */
    private boolean docAllowed(long workspaceId, long documentId, Long userId, Map<Long, Boolean> cache) {
        if (userId == null) {
            return true;
        }
        return cache.computeIfAbsent(documentId, id -> {
            try {
                return aclApi == null
                        || aclApi.isAllowed(workspaceId, "knowledge_document", id, userId, null, "USE");
            } catch (RuntimeException e) {
                log.debug("文档 ACL 判定失败，按默认放行：{}", e.getMessage());
                return true;
            }
        });
    }

    private List<Variant> buildVariants(long workspaceId, String query, List<String> recentTurns, boolean rewrite,
            Map<String, Object> settings) {
        List<Variant> variants = new ArrayList<>();
        variants.add(new Variant(query, 1.0));
        if (rewrite) {
            for (String rewritten : enhancer.rewriteQueries(workspaceId, query, settings)) {
                String text = rewritten == null ? "" : rewritten.trim();
                if (!text.isEmpty() && text.length() <= 300 && variants.stream().noneMatch(v -> v.text.equals(text))) {
                    variants.add(new Variant(text, 0.5));
                }
            }
        }
        if (recentTurns != null && !recentTurns.isEmpty()) {
            String last = null;
            for (int i = recentTurns.size() - 1; i >= 0; i--) {
                String turn = recentTurns.get(i);
                if (turn != null && !turn.isBlank()) {
                    last = turn.trim();
                    break;
                }
            }
            if (last != null) {
                String contextual = Utils.truncate(last, 200) + "\n" + query;
                if (variants.stream().noneMatch(v -> v.text.equals(contextual))) {
                    variants.add(new Variant(contextual, 0.6));
                }
            }
        }
        return variants;
    }

    private void recallInto(Map<Long, Acc> pool, Map<Long, Acc> allPool, Set<Long> exclude, long workspaceId,
            List<KbEntry> kbEntries, String text, double weight, int limit, List<String> tags, Long userId,
            Map<Long, Boolean> docAclCache) {
        if (text == null || text.isBlank() || kbEntries.isEmpty()) {
            return;
        }
        List<Long> kbIds = kbEntries.stream().map(KbEntry::kbId).toList();
        List<KnowledgeChunkRow> lexical = new ArrayList<>();
        try {
            lexical = chunkMapper.searchLexical(workspaceId, kbIds, text, limit, tags);
        } catch (RuntimeException e) {
            log.debug("全文检索不可用，降级为 LIKE：{}", e.getMessage());
        }
        if (lexical.isEmpty() && text.length() <= 80) {
            try {
                lexical = chunkMapper.searchLike(workspaceId, kbIds, text, Math.min(10, limit), tags);
            } catch (RuntimeException e) {
                log.debug("LIKE 检索失败：{}", e.getMessage());
            }
        }
        int rank = 0;
        for (KnowledgeChunkRow row : lexical) {
            if (exclude != null && exclude.contains(row.id)) {
                continue;
            }
            if (!docAllowed(workspaceId, row.documentId, userId, docAclCache)) {
                continue;
            }
            rank++;
            Acc acc = pool.computeIfAbsent(row.id, id -> new Acc(row));
            if (acc.lexicalRank == 0 || rank < acc.lexicalRank) {
                acc.lexicalRank = rank;
            }
            acc.rrf += weight * (1.0 / (60.0 + rank));
            allPool.putIfAbsent(row.id, acc);
        }

        Map<Long, List<Long>> groups = new LinkedHashMap<>();
        Map<Long, EmbeddingSupport.Profile> profiles = new LinkedHashMap<>();
        for (KbEntry entry : kbEntries) {
            if (entry.profile() == null) {
                continue;
            }
            groups.computeIfAbsent(entry.profile().id(), id -> new ArrayList<>()).add(entry.kbId());
            profiles.put(entry.profile().id(), entry.profile());
        }
        for (Map.Entry<Long, List<Long>> group : groups.entrySet()) {
            EmbeddingSupport.Profile profile = profiles.get(group.getKey());
            try {
                float[] queryVector = embeddingSupport.embedCached(profile, text);
                List<VectorIndex.Match> matches = vectorIndex.search(workspaceId, group.getValue(), queryVector,
                        limit, profile.id(), profile.model());
                if (matches.isEmpty()) {
                    continue;
                }
                List<Long> ids = matches.stream().map(VectorIndex.Match::chunkId).toList();
                Map<Long, KnowledgeChunkRow> rowsById = new LinkedHashMap<>();
                for (KnowledgeChunkRow row : chunkMapper.findByIds(workspaceId, ids)) {
                    rowsById.put(row.id, row);
                }
                int position = 0;
                for (VectorIndex.Match match : matches) {
                    position++;
                    if (exclude != null && exclude.contains(match.chunkId())) {
                        continue;
                    }
                    KnowledgeChunkRow row = rowsById.get(match.chunkId());
                    if (row == null || !docAllowed(workspaceId, row.documentId, userId, docAclCache)
                            || !matchesTags(row.tagsJson, tags)) {
                        continue;
                    }
                    Acc acc = pool.computeIfAbsent(row.id, id -> new Acc(row));
                    if (acc.vectorRank == 0 || position < acc.vectorRank) {
                        acc.vectorRank = position;
                    }
                    acc.rrf += weight * (1.0 / (60.0 + position));
                    allPool.putIfAbsent(row.id, acc);
                }
            } catch (RuntimeException e) {
                log.debug("向量检索失败，仅使用关键词检索：{}", e.getMessage());
            }
        }
    }

    private static boolean matchesTags(String tagsJson, List<String> required) {
        if (required == null || required.isEmpty()) {
            return true;
        }
        if (tagsJson == null || tagsJson.isBlank()) {
            return false;
        }
        try {
            Set<String> actual = new LinkedHashSet<>();
            JsonNode node = Utils.jsonMapper().readTree(tagsJson);
            if (node != null && node.isArray()) {
                for (JsonNode item : node) {
                    String value = item.asText("").trim();
                    if (!value.isEmpty()) {
                        actual.add(value);
                    }
                }
            }
            return actual.containsAll(required);
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static List<Acc> topByRrf(Map<Long, Acc> pool, int limit) {
        List<Acc> list = new ArrayList<>(pool.values());
        list.sort(Comparator.comparingDouble((Acc a) -> a.rrf).reversed());
        return list.size() > limit ? new ArrayList<>(list.subList(0, limit)) : list;
    }

    private Map<Long, EvidenceJudge.Verdict> runJudge(long workspaceId, String question, List<Acc> candidates,
            List<String> evidenceSoFar, int provider, int profileId) {
        if (candidates.isEmpty()) {
            return Map.of();
        }
        List<EvidenceJudge.Candidate> inputs = new ArrayList<>();
        for (Acc acc : candidates) {
            inputs.add(new EvidenceJudge.Candidate(acc.row.id,
                    acc.row.documentName == null ? "" : acc.row.documentName, Utils.truncate(acc.row.text, 300)));
        }
        try {
            return evidenceJudge.judge(workspaceId, question, inputs, evidenceSoFar, provider, profileId);
        } catch (RuntimeException e) {
            log.debug("证据判断失败，回退检索顺序：{}", e.getMessage());
            return null;
        }
    }

    private static List<String> extractKeywords(List<Acc> evidence, String query) {
        Set<String> keywords = new LinkedHashSet<>();
        for (Acc acc : evidence) {
            for (String keyword : acc.keywords == null ? List.<String>of() : acc.keywords) {
                String value = keyword == null ? "" : keyword.trim();
                if (value.isEmpty() || value.length() > 40 || keywords.size() >= 8) {
                    continue;
                }
                if (query.contains(value)) {
                    continue;
                }
                keywords.add(value);
            }
        }
        return new ArrayList<>(keywords);
    }

    private KnowledgeHit toHit(long workspaceId, Acc acc) {
        KnowledgeChunkRow row = acc.row;
        double score = acc.judgeScore != null ? acc.judgeScore : round4(acc.rrf);
        return new KnowledgeHit(row.kbId, row.documentId, row.id,
                row.documentName == null ? "" : row.documentName,
                row.anchor == null ? "" : row.anchor, row.text == null ? "" : row.text, score,
                row.headingPath == null ? "" : row.headingPath, buildContextText(workspaceId, row),
                row.sourceUrl, row.ordinal == null ? 0 : row.ordinal,
                row.contentHash == null ? "" : row.contentHash);
    }

    /** 注入上下文：有父段用父段；旧文档（无父段）退化为邻块（ordinal ±1）合并。 */
    private String buildContextText(long workspaceId, KnowledgeChunkRow row) {
        if (row.parentText != null && !row.parentText.isBlank()) {
            return Utils.truncate(row.parentText, CONTEXT_MAX_CHARS);
        }
        try {
            int ordinal = row.ordinal == null ? 0 : row.ordinal;
            List<Integer> ordinals = new ArrayList<>();
            if (ordinal > 0) {
                ordinals.add(ordinal - 1);
            }
            ordinals.add(ordinal + 1);
            Map<Integer, String> neighbors = new HashMap<>();
            for (KnowledgeChunkRow neighbor : chunkMapper.listByOrdinals(workspaceId, row.documentId, ordinals)) {
                if (neighbor.ordinal != null && neighbor.text != null) {
                    neighbors.put(neighbor.ordinal, neighbor.text);
                }
            }
            String before = neighbors.get(ordinal - 1);
            String after = neighbors.get(ordinal + 1);
            StringBuilder text = new StringBuilder();
            if (before != null && !before.isBlank()) {
                text.append(before).append("\n\n");
            }
            text.append(row.text == null ? "" : row.text);
            if (after != null && !after.isBlank()) {
                text.append("\n\n").append(after);
            }
            return Utils.truncate(text.toString(), CONTEXT_MAX_CHARS);
        } catch (RuntimeException e) {
            return Utils.truncate(row.text == null ? "" : row.text, CONTEXT_MAX_CHARS);
        }
    }

    private void logRetrieval(RetrieveRequest req, Map<String, Object> settings, int mode, List<KbEntry> kbEntries,
            int candidates, int judged, List<KnowledgeHit> hits, int rounds, long latency) {
        try {
            KnowledgeRetrievalLogRow row = new KnowledgeRetrievalLogRow();
            row.workspaceId = req.workspaceId();
            row.kbIdsJson = Utils.stringifyOrFallback(kbEntries.stream().map(KbEntry::kbId).toList(), "[]");
            row.source = req.source() == null || req.source().isBlank() ? SOURCE_RUN : req.source();
            row.runId = req.runId();
            row.sessionId = req.sessionId();
            row.query = Utils.truncate(req.query() == null ? "" : req.query().trim(), 500);
            row.mode = mode;
            row.candidates = candidates;
            row.judged = judged;
            row.hits = hits.size();
            row.topScore = hits.isEmpty() ? 0.0 : hits.get(0).score();
            row.rounds = rounds;
            row.latencyMs = (int) Math.min(Integer.MAX_VALUE, latency);
            row.noHit = hits.isEmpty() ? 1 : 0;
            row.createdAt = Instant.now();
            logMapper.insert(row);
        } catch (RuntimeException e) {
            log.debug("记录知识检索日志失败：{}", e.getMessage());
        }
    }

    private static int intSetting(Map<String, Object> settings, String key, int defaultValue) {
        Object value = settings == null ? null : settings.get(key);
        return value instanceof Number number ? number.intValue() : defaultValue;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static double round4(double value) {
        return Math.round(value * 10000.0) / 10000.0;
    }

}
