package io.github.xiaou61.plugento.knowledge.retrieve;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RetrievalCacheTest {

    private static RetrievalPipeline.Outcome outcome(String marker) {
        return new RetrievalPipeline.Outcome(List.of(), marker.length(), 0, 0, 0, null);
    }

    private static RetrievalPipeline.RetrieveRequest request(long workspaceId, String query, int topK,
            List<String> kbKeys, List<String> recentTurns, Long userId, List<String> tags, Integer mode) {
        return new RetrievalPipeline.RetrieveRequest(workspaceId, query, topK, kbKeys, recentTurns, userId,
                RetrievalPipeline.SOURCE_RUN, null, null, tags, mode, false);
    }

    @Test
    @DisplayName("缓存键规范化：空白归一、知识库/标签排序去重；工作区/用户/模式/最近轮次不同则隔离")
    void keyNormalization() {
        RetrievalCache.Key a = RetrievalCache.key(request(1, "  合同  条款 ", 5,
                List.of("kb_b", "kb_a", "kb_b"), List.of("第一轮", "第二轮"), 7L, List.of("t2", "t1"), 1));
        RetrievalCache.Key b = RetrievalCache.key(request(1, "合同 条款", 5,
                List.of("kb_a", "kb_b"), List.of("第一轮", "第二轮"), 7L, List.of("t1", "t2"), 1));
        assertThat(a).isEqualTo(b);

        assertThat(a).isNotEqualTo(RetrievalCache.key(request(2, "合同 条款", 5,
                List.of("kb_a", "kb_b"), List.of("第一轮", "第二轮"), 7L, List.of("t1", "t2"), 1)));
        assertThat(a).isNotEqualTo(RetrievalCache.key(request(1, "合同 条款", 5,
                List.of("kb_a", "kb_b"), List.of("第一轮", "第二轮"), 8L, List.of("t1", "t2"), 1)));
        assertThat(a).isNotEqualTo(RetrievalCache.key(request(1, "合同 条款", 5,
                List.of("kb_a", "kb_b"), List.of("第一轮", "第二轮"), 7L, List.of("t1", "t2"), 2)));
        assertThat(a).isNotEqualTo(RetrievalCache.key(request(1, "合同 条款", 5,
                List.of("kb_a", "kb_b"), List.of("第二轮", "第一轮"), 7L, List.of("t1", "t2"), 1)));
        RetrievalCache.Key alpha = RetrievalCache.key(request(1, "Q", 3, List.of("kb"), List.of(), null,
                List.of(), null));
        RetrievalCache.Key beta = RetrievalCache.key(request(1, "q", 3, List.of("kb"), List.of(), null,
                List.of(), null));
        assertThat(alpha).isNotEqualTo(beta);
    }

    @Test
    @DisplayName("TTL 内命中并统计 hits，过期后失效；ttl=0 完全不缓存")
    void ttlAndStats() throws Exception {
        RetrievalCache cache = new RetrievalCache(50, 10);
        RetrievalCache.Key key = RetrievalCache.key(request(1, "q", 3, null, null, null, null, null));
        assertThat(cache.get(key)).isNull();
        RetrievalPipeline.Outcome value = outcome("abc");
        cache.put(key, value);
        assertThat(cache.get(key)).isSameAs(value);
        RetrievalCache.Stats stats = cache.stats();
        assertThat(stats.hits()).isEqualTo(1);
        assertThat(stats.misses()).isEqualTo(1);
        assertThat(stats.entries()).isEqualTo(1);

        Thread.sleep(70);
        assertThat(cache.get(key)).isNull();
        assertThat(cache.stats().entries()).isZero();

        RetrievalCache disabled = new RetrievalCache(0, 10);
        disabled.put(key, value);
        assertThat(disabled.get(key)).isNull();
        assertThat(disabled.stats().entries()).isZero();
    }

    @Test
    @DisplayName("按工作区失效只清该工作区；超出容量按 LRU 淘汰最久未访问条目")
    void invalidateAndLru() {
        RetrievalCache cache = new RetrievalCache(60_000, 2);
        RetrievalCache.Key k1 = RetrievalCache.key(request(1, "one", 3, null, null, null, null, null));
        RetrievalCache.Key k2 = RetrievalCache.key(request(1, "two", 3, null, null, null, null, null));
        RetrievalCache.Key k3 = RetrievalCache.key(request(2, "three", 3, null, null, null, null, null));
        cache.put(k1, outcome("1"));
        cache.put(k2, outcome("2"));
        assertThat(cache.get(k1)).isNotNull(); // k1 变为最近访问，k2 最旧
        cache.put(k3, outcome("3"));
        assertThat(cache.get(k2)).isNull();
        assertThat(cache.get(k1)).isNotNull();
        assertThat(cache.get(k3)).isNotNull();

        cache.invalidate(1);
        assertThat(cache.get(k1)).isNull();
        assertThat(cache.get(k3)).isNotNull();
        assertThat(cache.stats().invalidations()).isEqualTo(1);
        cache.invalidateAll();
        assertThat(cache.get(k3)).isNull();
        assertThat(cache.stats().entries()).isZero();
    }
}
