package io.github.xiaou61.plugento.kernel.api.observability;

import io.github.xiaou61.plugento.kernel.api.admin.AuditLogApi.AuditLogView;
import io.github.xiaou61.plugento.kernel.api.admin.RunAdminApi.RunAdminView;
import java.time.Instant;
import java.util.List;

/**
 * 可观测模块端口：按 Run 查询运行追踪，以及实时监控大盘的窗口聚合指标。
 * 实现位于可选模块 plugento-observability；模块关闭时管理端接口返回 404。
 */
public interface ObservabilityApi {

    record RunStepView(long id, int seq, String type, String toolName, String requestJson,
            String responseJson, String status, String errorMessage, Instant startedAt, Instant finishedAt) {}

    record TraceEventView(long id, String eventId, Long runId, String traceId, String spanId, Integer seq,
            String type, String name, String status, String payloadJson, Instant createdAt) {}

    record RunTraceView(String traceId, RunAdminView run, List<RunStepView> steps,
            List<TraceEventView> events, List<AuditLogView> auditLogs) {}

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
            List<ToolStat> topTools, List<RunAdminView> recentRuns, Pipeline pipeline) {}

    RunTraceView trace(long workspaceId, long runId);

    List<RunStepView> steps(long workspaceId, long runId);

    OverviewView overview(long workspaceId, int windowMinutes);
}
