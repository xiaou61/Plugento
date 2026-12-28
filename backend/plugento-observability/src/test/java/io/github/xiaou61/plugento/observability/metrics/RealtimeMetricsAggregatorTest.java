package io.github.xiaou61.plugento.observability.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.kernel.api.trace.TraceRecorder;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RealtimeMetricsAggregatorTest {

    @Test
    @DisplayName("按分钟桶聚合 Run / LLM / 工具指标，窗口内补零并计算 P95 与 Top 工具")
    void aggregatesWindowMetrics() {
        RealtimeMetricsAggregator aggregator = new RealtimeMetricsAggregator();
        Instant now = Instant.parse("2026-12-28T10:15:30Z");
        Instant oneMinuteAgo = now.minus(1, ChronoUnit.MINUTES);

        aggregator.recordRun(run(1, "RUNNING", null, null, null, now));
        aggregator.recordRun(run(1, "COMPLETED", 100L, 10, 20, now));
        aggregator.recordRun(run(1, "COMPLETED", 300L, 30, 40, oneMinuteAgo));
        aggregator.recordRun(run(1, "FAILED", 500L, 5, 0, oneMinuteAgo));
        aggregator.recordSpan(span(1, "LLM_CALL", "SUCCESS", null, 200L, now));
        aggregator.recordSpan(span(1, "LLM_CALL", "FAILED", null, 400L, now));
        aggregator.recordSpan(span(1, "TOOL_CALL", "SUCCESS", "search", 50L, now));
        aggregator.recordSpan(span(1, "TOOL_CALL", "FAILED", "search", 150L, now));
        aggregator.recordSpan(span(1, "TOOL_CALL", "SUCCESS", "python_run", 300L, now));
        aggregator.recordSpan(span(1, "OTLP_SPAN", "SUCCESS", "ignored", 999L, now));

        RealtimeMetricsAggregator.WindowMetrics metrics = aggregator.snapshot(1, 5, now);

        assertThat(metrics.completedRuns()).isEqualTo(2);
        assertThat(metrics.failedRuns()).isEqualTo(1);
        assertThat(metrics.cancelledRuns()).isZero();
        assertThat(metrics.promptTokens()).isEqualTo(45);
        assertThat(metrics.completionTokens()).isEqualTo(60);
        assertThat(metrics.llmCalls()).isEqualTo(2);
        assertThat(metrics.llmErrors()).isEqualTo(1);
        assertThat(metrics.toolCalls()).isEqualTo(3);
        assertThat(metrics.toolErrors()).isEqualTo(1);
        assertThat(metrics.p95LlmMs()).isEqualTo(400);
        assertThat(metrics.p95ToolMs()).isEqualTo(300);
        assertThat(metrics.avgDurationMs()).isEqualTo(300);

        assertThat(metrics.series()).hasSize(5);
        assertThat(metrics.series().get(0).minute()).isEqualTo(
                oneMinuteAgo.truncatedTo(ChronoUnit.MINUTES).minus(3, ChronoUnit.MINUTES).toEpochMilli());
        assertThat(metrics.series().get(3).completed()).isEqualTo(1);
        assertThat(metrics.series().get(3).failed()).isEqualTo(1);
        assertThat(metrics.series().get(4).completed()).isEqualTo(1);
        assertThat(metrics.series().get(4).llmCalls()).isEqualTo(2);
        assertThat(metrics.series().get(4).toolCalls()).isEqualTo(3);

        assertThat(metrics.topTools()).hasSize(2);
        assertThat(metrics.topTools().get(0).toolName()).isEqualTo("search");
        assertThat(metrics.topTools().get(0).calls()).isEqualTo(2);
        assertThat(metrics.topTools().get(0).errors()).isEqualTo(1);
        assertThat(metrics.topTools().get(0).avgDurationMs()).isEqualTo(100);
        assertThat(metrics.topTools().get(1).toolName()).isEqualTo("python_run");
    }

    private static TraceRecorder.RunSummary run(long workspaceId, String status, Long durationMs,
            Integer promptTokens, Integer completionTokens, Instant at) {
        return new TraceRecorder.RunSummary(workspaceId, 1L, 1L, "trace", status, null,
                promptTokens, completionTokens, durationMs, null, null, at, "RUNNING".equals(status) ? null : at,
                at, at);
    }

    private static TraceRecorder.Span span(long workspaceId, String type, String status, String toolName,
            long durationMs, Instant at) {
        return new TraceRecorder.Span(workspaceId, 1L, 1L, "trace", "span", null, 1, type, type, status,
                null, toolName, null, null, at, at, durationMs, null, null, null, null);
    }
}
