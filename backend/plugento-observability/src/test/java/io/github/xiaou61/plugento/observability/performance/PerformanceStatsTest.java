package io.github.xiaou61.plugento.observability.performance;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.kernel.api.observability.ObservabilityApi.LatencyPercentiles;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PerformanceStatsTest {

    @Test
    @DisplayName("空样本与 null 返回全 0")
    void emptySamples() {
        LatencyPercentiles empty = PerformanceService.percentiles(List.of());
        assertThat(empty.samples()).isZero();
        assertThat(empty.p95()).isZero();
        assertThat(empty.avg()).isZero();
        assertThat(PerformanceService.percentiles(null).samples()).isZero();
        assertThat(PerformanceService.percentiles(java.util.Arrays.asList(null, null)).samples()).isZero();
    }

    @Test
    @DisplayName("nearest-rank 分位数：1..100 的 p50/p95/p99 与均值")
    void nearestRankPercentiles() {
        List<Double> values = new ArrayList<>();
        for (int i = 1; i <= 100; i++) {
            values.add((double) i);
        }
        LatencyPercentiles stats = PerformanceService.percentiles(values);
        assertThat(stats.samples()).isEqualTo(100);
        assertThat(stats.p50()).isEqualTo(50.0);
        assertThat(stats.p95()).isEqualTo(95.0);
        assertThat(stats.p99()).isEqualTo(99.0);
        assertThat(stats.avg()).isEqualTo(50.5);
    }

    @Test
    @DisplayName("小样本与乱序输入：单样本全部相同，乱序不影响结果")
    void singleAndUnsorted() {
        LatencyPercentiles single = PerformanceService.percentiles(List.of(12.34));
        assertThat(single.p50()).isEqualTo(12.3);
        assertThat(single.p95()).isEqualTo(12.3);
        assertThat(single.p99()).isEqualTo(12.3);
        assertThat(single.avg()).isEqualTo(12.3);
        LatencyPercentiles unsorted = PerformanceService.percentiles(List.of(30.0, 10.0, 20.0));
        assertThat(unsorted.p50()).isEqualTo(20.0);
        assertThat(unsorted.p95()).isEqualTo(30.0);
        assertThat(unsorted.p99()).isEqualTo(30.0);
    }

    @Test
    @DisplayName("前缀缓存命中率：cached/prompt 百分比，prompt 为 0 或 cached 为 0 返回 0，上限 100")
    void cacheHitRate() {
        assertThat(PerformanceService.cacheHitRate(1000, 250)).isEqualTo(25.0);
        assertThat(PerformanceService.cacheHitRate(3, 1)).isEqualTo(33.3);
        assertThat(PerformanceService.cacheHitRate(0, 100)).isZero();
        assertThat(PerformanceService.cacheHitRate(1000, 0)).isZero();
        assertThat(PerformanceService.cacheHitRate(100, 200)).isEqualTo(100.0);
    }
}
