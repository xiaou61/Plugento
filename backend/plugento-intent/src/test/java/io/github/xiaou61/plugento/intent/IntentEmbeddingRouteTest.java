package io.github.xiaou61.plugento.intent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class IntentEmbeddingRouteTest {

    private static IntentEmbeddingProvider seeded(float[] ambiguous, float[] clear, float[] query,
            AtomicInteger queryCalls) {
        return (workspaceId, text) -> {
            if (IntentEmbeddingRoute.AMBIGUOUS_SEEDS.contains(text)) {
                return ambiguous;
            }
            if (IntentEmbeddingRoute.CLEAR_SEEDS.contains(text)) {
                return clear;
            }
            queryCalls.incrementAndGet();
            return query;
        };
    }

    @Test
    @DisplayName("更像含糊原型时给出提示，原型质心按工作区缓存")
    void hintsWhenCloserToAmbiguousSeeds() {
        AtomicInteger queryCalls = new AtomicInteger();
        IntentEmbeddingRoute route = new IntentEmbeddingRoute(
                seeded(new float[] {1, 0}, new float[] {0, 1}, new float[] {1, 0}, queryCalls));
        assertThat(route.hint(1L, "帮我核对一下上个月的对账差异")).isEqualTo(IntentEmbeddingRoute.HINT);
        assertThat(route.hint(1L, "帮我核对一下上个月的对账差异")).isEqualTo(IntentEmbeddingRoute.HINT);
        assertThat(queryCalls.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("更像明确原型或向量不可用时返回空串，不抛异常")
    void returnsEmptyWhenClearOrNoVector() {
        IntentEmbeddingRoute clearRoute = new IntentEmbeddingRoute(
                seeded(new float[] {1, 0}, new float[] {0, 1}, new float[] {0, 1}, new AtomicInteger()));
        assertThat(clearRoute.hint(1L, "把上月供应商对账差异导出为 Excel")).isEmpty();

        IntentEmbeddingRoute unavailable = new IntentEmbeddingRoute((workspaceId, text) -> null);
        assertThat(unavailable.hint(1L, "帮我核对一下上个月的对账差异")).isEmpty();
        assertThat(unavailable.hint(1L, "好")).isEmpty();
        assertThat(unavailable.hint(1L, "  ")).isEmpty();
    }

    @Test
    @DisplayName("余弦相似度：同向为 1，正交为 0，零向量或维度不一致为 0")
    void cosineBasics() {
        assertThat(IntentEmbeddingRoute.cosine(new float[] {1, 0}, new float[] {2, 0})).isEqualTo(1.0);
        assertThat(IntentEmbeddingRoute.cosine(new float[] {1, 0}, new float[] {0, 1})).isEqualTo(0.0);
        assertThat(IntentEmbeddingRoute.cosine(new float[] {0, 0}, new float[] {0, 1})).isZero();
        assertThat(IntentEmbeddingRoute.cosine(new float[] {1, 0}, new float[] {1, 0, 0})).isZero();
    }
}
