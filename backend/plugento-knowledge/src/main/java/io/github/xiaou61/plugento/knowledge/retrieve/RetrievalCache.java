package io.github.xiaou61.plugento.knowledge.retrieve;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 检索结果短 TTL 缓存（ADR-0097）：同一工作区、同一检索请求（查询/知识库范围/用户/标签/改写上下文）
 * 在 TTL 内复用上一次 RetrievalPipeline.Outcome，减少关键词/向量召回与 EvidenceJudge 模型调用。
 * 文档分块替换、文档删除、Embedding 配置变更与知识库删除会按工作区失效；TTL 上限兜底设置变更等弱一致场景。
 */
@Component
public class RetrievalCache {

    public record Key(long workspaceId, long aclVersion, String query, int topK, List<String> kbKeys,
            List<String> recentTurns, Long userId, List<String> tags, Integer modeOverride) {}

    public record Stats(long hits, long misses, long invalidations, int entries, long ttlMs, int maxEntries) {}

    private record CacheEntry(RetrievalPipeline.Outcome value, long expiresAt) {}

    private final long ttlMs;
    private final int maxEntries;
    private final Map<Key, CacheEntry> entries;
    private final AtomicLong hits = new AtomicLong();
    private final AtomicLong misses = new AtomicLong();
    private final AtomicLong invalidations = new AtomicLong();

    @Autowired
    public RetrievalCache(
            @Value("${plugento.knowledge.retrieval-cache-ttl-seconds:30}") long ttlSeconds) {
        this(Math.max(0, ttlSeconds) * 1000L, 500);
    }

    RetrievalCache(long ttlMs, int maxEntries) {
        this.ttlMs = Math.max(0, ttlMs);
        this.maxEntries = Math.max(1, maxEntries);
        this.entries = Collections.synchronizedMap(new LinkedHashMap<>(64, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Key, CacheEntry> eldest) {
                return size() > RetrievalCache.this.maxEntries;
            }
        });
    }

    public static Key key(RetrievalPipeline.RetrieveRequest req) {
        return key(req, 0L);
    }

    /**
     * 构造规范化缓存键：空白归一、知识库/标签排序去重，避免参数顺序不同导致的缓存未命中；
     * aclVersion 携带 AclApi.aclVersion，ACL 授权变化后旧条目自然不再命中（ADR-0097/0098）。
     */
    public static Key key(RetrievalPipeline.RetrieveRequest req, long aclVersion) {
        String query = normalizeQuery(req.query());
        List<String> kbKeys = normalizeList(req.kbKeys(), false);
        List<String> recentTurns = normalizeList(req.recentTurns(), true);
        List<String> tags = normalizeList(req.tags(), false);
        return new Key(req.workspaceId(), aclVersion, query, Math.max(0, req.topK()), kbKeys, recentTurns,
                req.userId(), tags, req.modeOverride());
    }

    public RetrievalPipeline.Outcome get(Key key) {
        if (ttlMs <= 0 || key == null) {
            return null;
        }
        CacheEntry entry = entries.get(key);
        if (entry == null) {
            misses.incrementAndGet();
            return null;
        }
        if (entry.expiresAt() <= System.currentTimeMillis()) {
            entries.remove(key);
            misses.incrementAndGet();
            return null;
        }
        hits.incrementAndGet();
        return entry.value();
    }

    public void put(Key key, RetrievalPipeline.Outcome value) {
        if (ttlMs <= 0 || key == null || value == null) {
            return;
        }
        entries.put(key, new CacheEntry(value, System.currentTimeMillis() + ttlMs));
    }

    public void invalidate(long workspaceId) {
        synchronized (entries) {
            boolean removed = entries.keySet().removeIf(key -> key.workspaceId() == workspaceId);
            if (removed) {
                invalidations.incrementAndGet();
            }
        }
    }

    public void invalidateAll() {
        synchronized (entries) {
            if (!entries.isEmpty()) {
                invalidations.incrementAndGet();
            }
            entries.clear();
        }
    }

    public Stats stats() {
        synchronized (entries) {
            return new Stats(hits.get(), misses.get(), invalidations.get(), entries.size(), ttlMs, maxEntries);
        }
    }

    private static String normalizeQuery(String query) {
        if (query == null) {
            return "";
        }
        return query.trim().replaceAll("\\s+", " ");
    }

    private static List<String> normalizeList(List<String> values, boolean preserveOrder) {
        if (values == null || values.isEmpty()) {
            return List.of();
        }
        if (preserveOrder) {
            List<String> out = new ArrayList<>(values.size());
            for (String value : values) {
                if (value != null && !value.isBlank()) {
                    out.add(normalizeQuery(value));
                }
            }
            return List.copyOf(out);
        }
        LinkedHashSet<String> set = new LinkedHashSet<>();
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                set.add(value.trim());
            }
        }
        List<String> out = new ArrayList<>(set);
        Collections.sort(out);
        return List.copyOf(out);
    }
}
