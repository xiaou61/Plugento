package io.github.xiaou61.plugento.observability.application;

import io.github.xiaou61.plugento.kernel.api.admin.AgentProfileApi;
import io.github.xiaou61.plugento.kernel.api.admin.AuditLogApi;
import io.github.xiaou61.plugento.kernel.api.admin.RunAdminApi;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.observability.ObservabilityApi;
import io.github.xiaou61.plugento.observability.anomaly.AgentAnomalyCountRow;
import io.github.xiaou61.plugento.observability.anomaly.AgentRunStatRow;
import io.github.xiaou61.plugento.observability.anomaly.RunAnomalyMapper;
import io.github.xiaou61.plugento.observability.anomaly.RunAnomalyRow;
import io.github.xiaou61.plugento.observability.anomaly.RunAnomalyScanner;
import io.github.xiaou61.plugento.observability.metrics.RealtimeMetricsAggregator;
import io.github.xiaou61.plugento.observability.performance.PerformanceService;
import io.github.xiaou61.plugento.observability.metrics.RealtimeMetricsAggregator.WindowMetrics;
import io.github.xiaou61.plugento.observability.trace.RedisStreamTraceTransport;
import io.github.xiaou61.plugento.observability.trace.TraceJdbc;
import io.github.xiaou61.plugento.observability.trace.TraceProperties;
import io.github.xiaou61.plugento.observability.trace.TraceQueryService;
import io.github.xiaou61.plugento.observability.trace.TraceRecorderImpl;
import io.github.xiaou61.plugento.observability.trace.TraceTransport;
import io.github.xiaou61.plugento.observability.trace.TraceWorker;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Service;

/** 可观测模块默认实现：Run 追踪查询、实时监控大盘聚合与运行异常巡检（ADR-0089）。 */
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
    private final RunAnomalyMapper anomalyMapper;
    private final RunAnomalyScanner anomalyScanner;
    private final AgentProfileApi agentProfileApi;
    private final PerformanceService performanceService;

    public ObservabilityService(TraceQueryService traceQueryService, RealtimeMetricsAggregator metrics,
            RunAdminApi runAdminApi, AuditLogApi auditLogApi, TraceRecorderImpl traceRecorder,
            TraceWorker traceWorker, TraceTransport traceTransport, TraceJdbc traceJdbc,
            TraceProperties traceProperties, RunAnomalyMapper anomalyMapper, RunAnomalyScanner anomalyScanner,
            AgentProfileApi agentProfileApi, PerformanceService performanceService) {
        this.traceQueryService = traceQueryService;
        this.metrics = metrics;
        this.runAdminApi = runAdminApi;
        this.auditLogApi = auditLogApi;
        this.traceRecorder = traceRecorder;
        this.traceWorker = traceWorker;
        this.traceTransport = traceTransport;
        this.traceJdbc = traceJdbc;
        this.traceProperties = traceProperties;
        this.anomalyMapper = anomalyMapper;
        this.anomalyScanner = anomalyScanner;
        this.agentProfileApi = agentProfileApi;
        this.performanceService = performanceService;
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
                auditLogApi.listForRun(workspaceId, run.sessionId(), runId),
                anomaliesForRun(workspaceId, runId));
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
        // 打开状态数量单次聚合查询、最近运行不查总数（原实现 4+2 次查询，大盘 50ms+）
        Map<String, Long> openCounts = runAdminApi.countOpenByStatus(workspaceId);
        long running = openCounts.getOrDefault("RUNNING", 0L);
        long waiting = openCounts.getOrDefault("WAITING_CONFIRMATION", 0L);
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
        List<RunAdminApi.RunAdminView> recentRuns = runAdminApi.recent(workspaceId, 8);
        Pipeline pipeline = new Pipeline(traceProperties.isEnabled(),
                traceTransport instanceof RedisStreamTraceTransport ? "redis-stream" : "memory",
                traceProperties.isSamplingEnabled(), traceProperties.getSamplingRate(),
                traceRecorder.enqueuedCount(), traceRecorder.droppedCount(), traceRecorder.sampledOutCount(),
                traceWorker.writtenMessages(), traceWorker.failedBatches(), traceJdbc.available());
        List<AgentStat> byAgent = buildAgentStats(workspaceId, now.minusSeconds(window * 60L));
        return new OverviewView(window, now, summary, windowMetrics.series(), windowMetrics.topTools(),
                recentRuns, pipeline, byAgent);
    }

    @Override
    public PageResult<RunAnomalyView> anomalies(long workspaceId, Integer windowHours, String rule,
            String severity, List<Long> runIds, PageQuery query) {
        int hours = windowHours == null || windowHours <= 0 ? 24 : Math.min(720, windowHours);
        Instant since = Instant.now().minusSeconds(hours * 3600L);
        String ruleFilter = normalizeUpper(rule);
        String severityFilter = normalizeUpper(severity);
        List<Long> ids = runIds == null ? List.of()
                : runIds.stream().filter(Objects::nonNull).limit(100).toList();
        long total = anomalyMapper.count(workspaceId, since, ruleFilter, severityFilter, ids);
        List<RunAnomalyView> items = anomalyMapper
                .list(workspaceId, since, ruleFilter, severityFilter, ids, query.size(), query.offset()).stream()
                .map(ObservabilityService::toAnomalyView)
                .toList();
        return PageResult.of(items, total, query);
    }

    @Override
    public List<RunAnomalyView> anomaliesForRun(long workspaceId, long runId) {
        return anomalyMapper.listByRunView(workspaceId, runId).stream()
                .map(ObservabilityService::toAnomalyView)
                .toList();
    }

    @Override
    public Map<Long, AgentAnomalySummary> anomaliesByAgent(long workspaceId, int windowHours) {
        int hours = windowHours <= 0 ? 168 : Math.min(720, windowHours);
        Instant since = Instant.now().minusSeconds(hours * 3600L);
        Map<Long, List<RunAnomalyView>> grouped = new LinkedHashMap<>();
        for (RunAnomalyRow row : anomalyMapper.listRecentByAgent(workspaceId, since, 2000)) {
            if (row.agentProfileId == null) {
                continue;
            }
            grouped.computeIfAbsent(row.agentProfileId, key -> new ArrayList<>()).add(toAnomalyView(row));
        }
        Map<Long, AgentAnomalySummary> out = new LinkedHashMap<>();
        for (Map.Entry<Long, List<RunAnomalyView>> entry : grouped.entrySet()) {
            List<RunAnomalyView> all = entry.getValue();
            long high = all.stream().filter(view -> "HIGH".equalsIgnoreCase(view.severity())).count();
            out.put(entry.getKey(), new AgentAnomalySummary(entry.getKey(), all.size(), (int) high,
                    all.subList(0, Math.min(3, all.size()))));
        }
        return out;
    }

    @Override
    public AnomalyScanResult scanAnomalies(long workspaceId, int sinceMinutes) {
        return anomalyScanner.scanWorkspace(workspaceId, sinceMinutes);
    }

    @Override
    public PerformanceOverviewView performance(long workspaceId, int windowMinutes) {
        return performanceService.performance(workspaceId, windowMinutes);
    }

    private static String normalizeUpper(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim().toUpperCase(Locale.ROOT);
    }

    private static RunAnomalyView toAnomalyView(RunAnomalyRow row) {
        return new RunAnomalyView(
                row.id == null ? 0 : row.id,
                row.runId == null ? 0 : row.runId,
                row.sessionId == null ? 0 : row.sessionId,
                row.agentProfileId,
                row.rule,
                row.severity,
                row.summary,
                row.evidenceJson,
                row.detectedAt,
                row.runStatus,
                row.promptTokens,
                row.completionTokens,
                row.startedAt,
                row.finishedAt);
    }

    private List<AgentStat> buildAgentStats(long workspaceId, Instant since) {
        Map<Long, AgentAccumulator> accumulators = new LinkedHashMap<>();
        for (AgentRunStatRow row : anomalyMapper.listRunRowsForAgentStats(workspaceId, since)) {
            AgentAccumulator acc = accumulators.computeIfAbsent(row.agentProfileId, k -> new AgentAccumulator());
            acc.runs++;
            if ("COMPLETED".equals(row.status)) {
                acc.completedRuns++;
                if (row.promptTokens != null) {
                    acc.promptTokenSum += row.promptTokens;
                    acc.promptTokenCount++;
                }
                if (row.startedAt != null && row.finishedAt != null) {
                    acc.durationMsSum += Math.max(0,
                            Duration.between(row.startedAt, row.finishedAt).toMillis());
                    acc.durationCount++;
                }
            }
        }
        Map<Long, Long> anomaliesByAgent = new HashMap<>();
        for (AgentAnomalyCountRow row : anomalyMapper.anomalyCountsByAgent(workspaceId, since)) {
            anomaliesByAgent.put(row.agentProfileId, row.anomalies == null ? 0L : row.anomalies);
        }
        List<AgentStat> stats = new ArrayList<>();
        for (Map.Entry<Long, AgentAccumulator> entry : accumulators.entrySet()) {
            Long agentId = entry.getKey();
            AgentAccumulator acc = entry.getValue();
            long anomalies = anomaliesByAgent.getOrDefault(agentId, 0L);
            int successRate = acc.runs == 0 ? 0 : (int) Math.round(acc.completedRuns * 100.0 / acc.runs);
            double avgPromptTokens = acc.promptTokenCount == 0 ? 0
                    : round1((double) acc.promptTokenSum / acc.promptTokenCount);
            double avgDurationMs = acc.durationCount == 0 ? 0
                    : round1((double) acc.durationMsSum / acc.durationCount);
            int anomalyRate = acc.runs == 0 ? 0 : (int) Math.round(anomalies * 100.0 / acc.runs);
            stats.add(new AgentStat(agentId, agentName(workspaceId, agentId), acc.runs, acc.completedRuns,
                    successRate, avgPromptTokens, avgDurationMs, anomalies, anomalyRate));
        }
        stats.sort(Comparator.comparingLong(AgentStat::runs).reversed()
                .thenComparing(Comparator.comparingLong(AgentStat::anomalies).reversed()));
        return stats;
    }

    private String agentName(long workspaceId, Long agentId) {
        if (agentId == null) {
            return "未指定 Agent";
        }
        try {
            AgentProfileApi.AgentProfileView view = agentProfileApi.get(workspaceId, agentId);
            return view == null || view.name() == null || view.name().isBlank() ? "Agent #" + agentId : view.name();
        } catch (RuntimeException e) {
            return "Agent #" + agentId;
        }
    }

    private static double round1(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    private static final class AgentAccumulator {
        long runs;
        long completedRuns;
        long promptTokenSum;
        long promptTokenCount;
        long durationMsSum;
        long durationCount;
    }
}
