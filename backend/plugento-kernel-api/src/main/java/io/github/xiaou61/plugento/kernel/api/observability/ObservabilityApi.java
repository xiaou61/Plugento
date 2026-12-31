package io.github.xiaou61.plugento.kernel.api.observability;

import io.github.xiaou61.plugento.kernel.api.admin.AuditLogApi.AuditLogView;
import io.github.xiaou61.plugento.kernel.api.admin.RunAdminApi.RunAdminView;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 可观测模块端口：按 Run 查询运行追踪、实时监控大盘窗口聚合与运行异常巡检结果（ADR-0089）。
 * 实现位于可选模块 plugento-observability；模块关闭时管理端接口返回 404。
 */
public interface ObservabilityApi {

    record RunStepView(long id, int seq, String type, String toolName, String requestJson,
            String responseJson, String status, String errorMessage, Instant startedAt, Instant finishedAt) {}

    record TraceEventView(long id, String eventId, Long runId, String traceId, String spanId, Integer seq,
            String type, String name, String status, String payloadJson, Instant createdAt) {}

    /** 运行异常巡检结果（ADR-0089）；evidenceJson 仅存截断证据片段，页面按需解析展示。 */
    record RunAnomalyView(long id, long runId, long sessionId, Long agentProfileId, String rule, String severity,
            String summary, String evidenceJson, Instant detectedAt, String runStatus, Integer promptTokens,
            Integer completionTokens, Instant startedAt, Instant finishedAt) {}

    /** 运行异常手动/定时扫描结果。 */
    record AnomalyScanResult(int scanned, int flagged) {}

    /** 监控大盘按 Agent 分组统计（ADR-0089 P1）。 */
    record AgentStat(Long agentProfileId, String name, long runs, long completedRuns, int successRate,
            double avgPromptTokens, double avgDurationMs, long anomalies, int anomalyRate) {}

    record LatencyPercentiles(long samples, double p50, double p95, double p99, double avg) {}

    record RunPerf(int samples, int successRate, LatencyPercentiles durationMs, LatencyPercentiles ttftMs,
            double avgPromptTokens, double avgCompletionTokens, double avgCachedTokens, double failureRatePercent,
            double cacheHitRatePercent) {}

    record ModelPerf(String model, long requests, LatencyPercentiles latencyMs, double avgTtftMs,
            double avgPromptTokens, double avgCompletionTokens, double avgCachedTokens,
            double cacheHitRatePercent) {}

    record AgentPerf(Long agentProfileId, String name, int runs, int successRate,
            LatencyPercentiles durationMs, double avgTtftMs, double avgPromptTokens, double avgCachedTokens) {}

    record PerfBreakdown(double avgLlmMs, double avgToolMs, double llmSharePercent, double toolSharePercent,
            int llmSpans, int toolSpans, boolean traceAvailable) {}

    record SloThreshold(String key, String label, double target, double actual, String unit, boolean breached) {}

    record PerformanceOverviewView(int windowMinutes, Instant generatedAt, RunPerf runs, List<ModelPerf> models,
            List<AgentPerf> agents, PerfBreakdown breakdown, List<SloThreshold> slos, boolean sloBreached) {}

    record RunTraceView(String traceId, RunAdminView run, List<RunStepView> steps,
            List<TraceEventView> events, List<AuditLogView> auditLogs, List<RunAnomalyView> anomalies) {}

    record Summary(long totalRuns, long completedRuns, long failedRuns, long cancelledRuns,
            int successRate, long activeRuns, long waitingConfirmation,
            long avgDurationMs, long p95DurationMs,
            long promptTokens, long completionTokens,
            long llmCalls, long llmErrors, long toolCalls, long toolErrors,
            long p95LlmMs, long p95ToolMs) {}

    /** 实时趋势的一分钟桶；minute 为该分钟起点（epoch 毫秒）。 */
    record SeriesPoint(long minute, long completed, long failed, long cancelled,
            long llmCalls, long llmErrors, long toolCalls, long toolErrors,
            long promptTokens, long completionTokens, long avgDurationMs) {}

    record ToolStat(String toolName, long calls, long errors, long avgDurationMs) {}

    record Pipeline(boolean traceEnabled, String transport, boolean samplingEnabled, double samplingRate,
            long enqueued, long dropped, long sampledOut, long written, long failedBatches,
            boolean storeAvailable) {}

    record OverviewView(int windowMinutes, Instant generatedAt, Summary summary, List<SeriesPoint> series,
            List<ToolStat> topTools, List<RunAdminView> recentRuns, Pipeline pipeline, List<AgentStat> byAgent) {}

    RunTraceView trace(long workspaceId, long runId);

    List<RunStepView> steps(long workspaceId, long runId);

    OverviewView overview(long workspaceId, int windowMinutes);

    /** 异常列表分页：windowHours 默认 24、范围 1~720；runIds 供运行列表当页批量取徽标（最多 100 个）。 */
    PageResult<RunAnomalyView> anomalies(long workspaceId, Integer windowHours, String rule, String severity,
            List<Long> runIds, PageQuery query);

    /** 指定 Run 的异常列表（运行详情抽屉 / trace 视图）。 */
    List<RunAnomalyView> anomaliesForRun(long workspaceId, long runId);

    /** 按 Agent 聚合的近期运行异常摘要（治理中心，ADR-0105）：窗口内总条数、HIGH 条数与最近几条明细。 */
    record AgentAnomalySummary(long agentProfileId, long total, int highCount, List<RunAnomalyView> recent) {
        public AgentAnomalySummary {
            recent = recent == null ? List.of() : List.copyOf(recent);
        }
    }

    /** 按 Agent 分组统计窗口内运行异常（windowHours 1~720，默认 168）。 */
    default Map<Long, AgentAnomalySummary> anomaliesByAgent(long workspaceId, int windowHours) {
        return Map.of();
    }

    /** 手动回填扫描：sinceMinutes 1~10080，默认 60。 */
    AnomalyScanResult scanAnomalies(long workspaceId, int sinceMinutes);

    /** 性能可观测（ADR-0094）：窗口内 Run/模型/Agent p50/p95/p99、TTFT、cached token、耗时分解与 SLO 判定。 */
    PerformanceOverviewView performance(long workspaceId, int windowMinutes);
}
