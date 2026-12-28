package io.github.xiaou61.plugento.observability.application;

import io.github.xiaou61.plugento.kernel.api.admin.AuditLogApi;
import io.github.xiaou61.plugento.kernel.api.admin.RunAdminApi;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.observability.ObservabilityApi;
import io.github.xiaou61.plugento.observability.metrics.RealtimeMetricsAggregator;
import io.github.xiaou61.plugento.observability.metrics.RealtimeMetricsAggregator.WindowMetrics;
import io.github.xiaou61.plugento.observability.trace.RedisStreamTraceTransport;
import io.github.xiaou61.plugento.observability.trace.TraceJdbc;
import io.github.xiaou61.plugento.observability.trace.TraceProperties;
import io.github.xiaou61.plugento.observability.trace.TraceQueryService;
import io.github.xiaou61.plugento.observability.trace.TraceRecorderImpl;
import io.github.xiaou61.plugento.observability.trace.TraceTransport;
import io.github.xiaou61.plugento.observability.trace.TraceWorker;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;

/** 可观测模块默认实现：Run 追踪查询（优先 trace_spans，回退旧 run_steps）与实时监控大盘聚合。 */
@Service
public class ObservabilityService implements ObservabilityApi {

    private final TraceQueryService traceQueryService;
    private final RealtimeMetricsAggregator metrics;
    private final RunAdminApi runAdminApi;
    private final AuditLogApi auditLogApi;
    private final TraceRecorderImpl traceRecorder;
    private final TraceWorker traceWorker;
    private final TraceTransport traceTransport;
    private final TraceJdbc traceJdbc;
    private final TraceProperties traceProperties;

    public ObservabilityService(TraceQueryService traceQueryService, RealtimeMetricsAggregator metrics,
            RunAdminApi runAdminApi, AuditLogApi auditLogApi, TraceRecorderImpl traceRecorder,
            TraceWorker traceWorker, TraceTransport traceTransport, TraceJdbc traceJdbc,
            TraceProperties traceProperties) {
        this.traceQueryService = traceQueryService;
        this.metrics = metrics;
        this.runAdminApi = runAdminApi;
        this.auditLogApi = auditLogApi;
        this.traceRecorder = traceRecorder;
        this.traceWorker = traceWorker;
        this.traceTransport = traceTransport;
        this.traceJdbc = traceJdbc;
        this.traceProperties = traceProperties;
    }

    @Override
    public RunTraceView trace(long workspaceId, long runId) {
        RunAdminApi.RunAdminView run = runAdminApi.get(workspaceId, runId);
        List<TraceEventView> events = traceQueryService.listEvents(runId);
        // 事件里已带 trace_id 时不再单独查 trace_runs（省一次查询）
        String traceId = events.stream()
                .map(TraceEventView::traceId)
                .filter(id -> id != null && !id.isBlank())
                .findFirst()
                .orElseGet(() -> traceQueryService.findTraceId(runId));
        return new RunTraceView(traceId, run, stepsForRun(runId), events,
                auditLogApi.listForRun(workspaceId, run.sessionId(), runId));
    }

    @Override
    public List<RunStepView> steps(long workspaceId, long runId) {
        runAdminApi.get(workspaceId, runId);
        return stepsForRun(runId);
    }

    private List<RunStepView> stepsForRun(long runId) {
        List<RunStepView> spans = traceQueryService.listSpans(runId);
        if (!spans.isEmpty()) {
            return spans;
        }
        // 兼容历史 run_steps 数据；新 Run 的步骤只写入 Trace 库
        return runAdminApi.legacySteps(runId);
    }

    @Override
    public OverviewView overview(long workspaceId, int windowMinutes) {
        int window = Math.max(1, Math.min(60, windowMinutes <= 0 ? 15 : windowMinutes));
        Instant now = Instant.now();
        WindowMetrics windowMetrics = metrics.snapshot(workspaceId, window, now);
        long running = runAdminApi.list(workspaceId, "RUNNING", null, PageQuery.of(1, 1)).total();
        long waiting = runAdminApi.list(workspaceId, "WAITING_CONFIRMATION", null, PageQuery.of(1, 1)).total();
        long totalRuns = windowMetrics.completedRuns() + windowMetrics.failedRuns() + windowMetrics.cancelledRuns();
        int successRate = totalRuns == 0 ? 0
                : (int) Math.round(windowMetrics.completedRuns() * 100.0 / totalRuns);
        Summary summary = new Summary(totalRuns, windowMetrics.completedRuns(), windowMetrics.failedRuns(),
                windowMetrics.cancelledRuns(), successRate, running + waiting, waiting,
                windowMetrics.avgDurationMs(), windowMetrics.p95DurationMs(),
                windowMetrics.promptTokens(), windowMetrics.completionTokens(),
                windowMetrics.llmCalls(), windowMetrics.llmErrors(),
                windowMetrics.toolCalls(), windowMetrics.toolErrors(),
                windowMetrics.p95LlmMs(), windowMetrics.p95ToolMs());
        List<RunAdminApi.RunAdminView> recentRuns = runAdminApi.list(workspaceId, null, null, PageQuery.of(1, 8)).items();
        Pipeline pipeline = new Pipeline(traceProperties.isEnabled(),
                traceTransport instanceof RedisStreamTraceTransport ? "redis-stream" : "memory",
                traceProperties.isSamplingEnabled(), traceProperties.getSamplingRate(),
                traceRecorder.enqueuedCount(), traceRecorder.droppedCount(), traceRecorder.sampledOutCount(),
                traceWorker.writtenMessages(), traceWorker.failedBatches(), traceJdbc.available());
        return new OverviewView(window, now, summary, windowMetrics.series(), windowMetrics.topTools(),
                recentRuns, pipeline);
    }
}
