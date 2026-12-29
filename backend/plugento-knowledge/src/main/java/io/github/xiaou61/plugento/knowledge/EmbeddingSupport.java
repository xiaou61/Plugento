package io.github.xiaou61.plugento.knowledge;

import io.github.xiaou61.plugento.kernel.api.security.SecretCipher;
import io.github.xiaou61.plugento.knowledge.parse.EmbeddingClient;
import io.github.xiaou61.plugento.knowledge.persistence.EmbeddingProfileMapper;
import io.github.xiaou61.plugento.knowledge.persistence.EmbeddingProfileRow;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Embedding 配置解析与调用（知识库 v2）：支持按知识库绑定 Profile（未绑定用工作区默认），
 * 检索 / 建库都按 Profile id 与模型过滤向量；缓存 + 单飞合并避免重复请求。
 */
@Component
public class EmbeddingSupport {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingSupport.class);

    public record Profile(long id, String name, String baseUrl, String model, Integer dimensions, String apiKey) {}

    private static final long EMBED_CACHE_TTL_MS = 5 * 60_000L;
    private static final int EMBED_CACHE_MAX = 1024;
    private static final long PROFILE_CACHE_TTL_MS = 30_000L;
    private static final int EMBED_CONCURRENCY = 4;

    private record CachedEmbedding(float[] vector, long expiresAt) {}

    private record CachedProfile(Profile profile, long expiresAt) {}

    private final EmbeddingProfileMapper embeddingMapper;
    private final SecretCipher secretCipher;
    private final Map<String, CachedEmbedding> embeddingCache = Collections.synchronizedMap(
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, CachedEmbedding> eldest) {
                    return size() > EMBED_CACHE_MAX;
                }
            });
    private final Map<String, CompletableFuture<float[]>> embeddingInFlight = new ConcurrentHashMap<>();
    private final Map<String, CachedProfile> profileCache = new ConcurrentHashMap<>();

    public EmbeddingSupport(EmbeddingProfileMapper embeddingMapper, SecretCipher secretCipher) {
        this.embeddingMapper = embeddingMapper;
        this.secretCipher = secretCipher;
    }

    /** 解析知识库使用的 Profile：boundProfileId 为空或不可用时回退工作区默认 Profile；都没有返回 null。 */
    public Profile resolve(long workspaceId, Long boundProfileId) {
        if (boundProfileId != null) {
            Profile bound = byId(workspaceId, boundProfileId);
            if (bound != null) {
                return bound;
            }
        }
        return defaultProfile(workspaceId);
    }

    public Profile defaultProfile(long workspaceId) {
        String key = workspaceId + ":default";
        long now = System.currentTimeMillis();
        CachedProfile cached = profileCache.get(key);
        if (cached != null && cached.expiresAt() > now) {
            return cached.profile();
        }
        EmbeddingProfileRow row = embeddingMapper.findDefault(workspaceId).orElse(null);
        if (row == null) {
            profileCache.remove(key);
            return null;
        }
        Profile profile = toProfile(row);
        profileCache.put(key, new CachedProfile(profile, now + PROFILE_CACHE_TTL_MS));
        return profile;
    }

    public Profile byId(long workspaceId, long profileId) {
        String key = workspaceId + ":" + profileId;
        long now = System.currentTimeMillis();
        CachedProfile cached = profileCache.get(key);
        if (cached != null && cached.expiresAt() > now) {
            return cached.profile();
        }
        EmbeddingProfileRow row = embeddingMapper.findById(profileId, workspaceId).orElse(null);
        if (row == null || row.enabled != null && !row.enabled) {
            profileCache.remove(key);
            return null;
        }
        Profile profile = toProfile(row);
        profileCache.put(key, new CachedProfile(profile, now + PROFILE_CACHE_TTL_MS));
        return profile;
    }

    private Profile toProfile(EmbeddingProfileRow row) {
        return new Profile(row.id, row.name, row.baseUrl, row.model, row.dimensions, decryptApiKey(row));
    }

    public String decryptApiKey(EmbeddingProfileRow row) {
        if (row.apiKeyEnc == null || row.apiKeyEnc.isBlank()) {
            return "";
        }
        return secretCipher.decrypt(row.apiKeyEnc);
    }

    /** 配置变更后清空该工作区的 Profile 与向量查询缓存。 */
    public void invalidate(long workspaceId) {
        profileCache.keySet().removeIf(key -> key.startsWith(workspaceId + ":"));
        embeddingCache.keySet().removeIf(key -> key.startsWith(workspaceId + ":"));
    }

    /** 带 LRU/TTL 缓存与单飞合并的 Embedding 调用：相同文本只请求外部服务一次。 */
    public float[] embedCached(Profile profile, String text) {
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

    /** 批量向量化分块：并发受信号量限制，任一失败取消其余并抛出。 */
    public List<byte[]> embedTexts(Profile profile, List<String> texts) throws Exception {
        Semaphore permits = new Semaphore(EMBED_CONCURRENCY);
        List<Future<byte[]>> futures = new ArrayList<>();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (String text : texts) {
                futures.add(executor.submit(() -> {
                    permits.acquire();
                    try {
                        return EmbeddingClient.toBytes(embedCached(profile, text));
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

    /** 供轻量路由等复用：用工作区默认 Profile 向量化文本；未配置或失败返回 null。 */
    public float[] embedText(long workspaceId, String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        Profile profile = defaultProfile(workspaceId);
        if (profile == null) {
            return null;
        }
        try {
            return embedCached(profile, text);
        } catch (RuntimeException e) {
            log.debug("Embedding 调用失败，降级为无提示：{}", e.getMessage());
            return null;
        }
    }
}
