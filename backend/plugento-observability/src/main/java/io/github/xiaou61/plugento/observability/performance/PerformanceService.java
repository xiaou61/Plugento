package io.github.xiaou61.plugento.observability.performance;

import io.github.xiaou61.plugento.kernel.api.admin.AgentProfileApi;
import io.github.xiaou61.plugento.kernel.api.observability.ObservabilityApi.*;
import io.github.xiaou61.plugento.observability.trace.TraceJdbc;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * 性能可观测聚合（ADR-0094）：从业务库 runs/usage_records 采样（窗口内最多 2000 条）计算
 * Run / 模型 / Agent 的 p50/p95/p99、TTFT、成功率与 cached token；从 Trace 库聚合 LLM/工具耗时分解与 SLO 判定。
 */
@Service
public class PerformanceService {

    private static final int SAMPLE_LIMIT = 2000;

    private final PerformanceMapper mapper;
    private final TraceJdbc traceJdbc;
    private final AgentProfileApi agentProfileApi;
    private final PerformanceSloProperties slo;

    public PerformanceService(PerformanceMapper mapper, TraceJdbc traceJdbc, AgentProfileApi agentProfileApi,
            PerformanceSloProperties slo) {
        this.mapper = mapper;
        this.traceJdbc = traceJdbc;
        this.agentProfileApi = agentProfileApi;
        this.slo = slo;
    }

    public PerformanceOverviewView performance(long workspaceId, int windowMinutes) {
        int window = Math.max(1, Math.min(1440, windowMinutes <= 0 ? 60 : windowMinutes));
        Instant now = Instant.now();
        Instant since = now.minusSeconds(window * 60L);
        List<PerfRunRow> runRows = mapper.listRuns(workspaceId, since, SAMPLE_LIMIT);
        List<PerfUsageRow> usageRows = mapper.listUsage(workspaceId, since, SAMPLE_LIMIT);

        List<Double> runDurations = new ArrayList<>();
        List<Double> ttfts = new ArrayList<>();
        long completed = 0;
        long failed = 0;
        for (PerfRunRow run : runRows) {
            if ("COMPLETED".equals(run.status)) {
                completed++;
            } else if ("FAILED".equals(run.status)) {
                failed++;
            }
            if (run.startedAt != null && run.finishedAt != null) {
                runDurations.add((double) Math.max(0, Duration.between(run.startedAt, run.finishedAt).toMillis()));
            }
        }
        long promptSum = 0;
        long completionSum = 0;
        long cachedSum = 0;
        for (PerfUsageRow usage : usageRows) {
            if (usage.ttftMs != null) {
                ttfts.add(usage.ttftMs.doubleValue());
            }
            promptSum += nvl(usage.promptTokens);
            completionSum += nvl(usage.completionTokens);
            cachedSum += nvl(usage.cachedTokens);
        }
        int runCount = runRows.size();
        int successRate = runCount == 0 ? 0 : (int) Math.round(completed * 100.0 / runCount);
        double failureRate = runCount == 0 ? 0 : round2(failed * 100.0 / runCount);
        LatencyPercentiles durationStats = percentiles(runDurations);
        LatencyPercentiles ttftStats = percentiles(ttfts);
        int usageCount = Math.max(1, usageRows.size());
        RunPerf runs = new RunPerf(runCount, successRate, durationStats, ttftStats,
                round1((double) promptSum / usageCount), round1((double) completionSum / usageCount),
                round1((double) cachedSum / usageCount), failureRate, cacheHitRate(promptSum, cachedSum));

        List<ModelPerf> models = buildModels(usageRows);
        List<AgentPerf> agents = buildAgents(workspaceId, runRows, usageRows);
        PerfBreakdown breakdown = buildBreakdown(workspaceId, since, runCount);
        List<SloThreshold> slos = buildSlos(runs, models);
        boolean breached = slos.stream().anyMatch(SloThreshold::breached);
        return new PerformanceOverviewView(window, now, runs, models, agents, breakdown, slos, breached);
    }

    private List<ModelPerf> buildModels(List<PerfUsageRow> usageRows) {
        Map<String, List<PerfUsageRow>> groups = new LinkedHashMap<>();
        for (PerfUsageRow row : usageRows) {
            String model = row.model == null || row.model.isBlank() ? "未知模型" : row.model;
            groups.computeIfAbsent(model, key -> new ArrayList<>()).add(row);
        }
        List<ModelPerf> out = new ArrayList<>();
        for (Map.Entry<String, List<PerfUsageRow>> entry : groups.entrySet()) {
            List<PerfUsageRow> rows = entry.getValue();
            List<Double> latencies = new ArrayList<>();
            List<Double> modelTtfts = new ArrayList<>();
            long prompt = 0;
            long completion = 0;
            long cached = 0;
            for (PerfUsageRow row : rows) {
                if (row.latencyMs != null) {
                    latencies.add(row.latencyMs.doubleValue());
                }
                if (row.ttftMs != null) {
                    modelTtfts.add(row.ttftMs.doubleValue());
                }
                prompt += nvl(row.promptTokens);
                completion += nvl(row.completionTokens);
                cached += nvl(row.cachedTokens);
            }
            int count = Math.max(1, rows.size());
            out.add(new ModelPerf(entry.getKey(), rows.size(), percentiles(latencies),
                    round1(average(modelTtfts)), round1((double) prompt / count),
                    round1((double) completion / count), round1((double) cached / count),
                    cacheHitRate(prompt, cached)));
        }
        out.sort(Comparator.comparingLong(ModelPerf::requests).reversed()
                .thenComparing(ModelPerf::model));
        return out;
    }

    private List<AgentPerf> buildAgents(long workspaceId, List<PerfRunRow> runRows, List<PerfUsageRow> usageRows) {
        Map<Long, List<PerfRunRow>> runGroups = new LinkedHashMap<>();
        for (PerfRunRow run : runRows) {
            runGroups.computeIfAbsent(run.agentProfileId, key -> new ArrayList<>()).add(run);
        }
        Map<Long, List<PerfUsageRow>> usageGroups = new LinkedHashMap<>();
        for (PerfUsageRow usage : usageRows) {
            if (usage.agentProfileId != null) {
                usageGroups.computeIfAbsent(usage.agentProfileId, key -> new ArrayList<>()).add(usage);
            }
        }
        List<AgentPerf> out = new ArrayList<>();
        for (Map.Entry<Long, List<PerfRunRow>> entry : runGroups.entrySet()) {
            Long agentId = entry.getKey();
            List<PerfRunRow> rows = entry.getValue();
            List<Double> durations = new ArrayList<>();
            long completed = 0;
            for (PerfRunRow run : rows) {
                if ("COMPLETED".equals(run.status)) {
                    completed++;
                }
                if (run.startedAt != null && run.finishedAt != null) {
                    durations.add((double) Math.max(0, Duration.between(run.startedAt, run.finishedAt).toMillis()));
                }
            }
            List<PerfUsageRow> agentUsage = usageGroups.getOrDefault(agentId, List.of());
            List<Double> agentTtfts = new ArrayList<>();
            long prompt = 0;
            long cached = 0;
            for (PerfUsageRow usage : agentUsage) {
                if (usage.ttftMs != null) {
                    agentTtfts.add(usage.ttftMs.doubleValue());
                }
                prompt += nvl(usage.promptTokens);
                cached += nvl(usage.cachedTokens);
            }
            int count = Math.max(1, agentUsage.size());
            int successRate = rows.isEmpty() ? 0 : (int) Math.round(completed * 100.0 / rows.size());
            out.add(new AgentPerf(agentId, agentName(workspaceId, agentId), rows.size(), successRate,
                    percentiles(durations), round1(average(agentTtfts)), round1((double) prompt / count),
                    round1((double) cached / count)));
        }
        out.sort(Comparator.comparingInt(AgentPerf::runs).reversed());
        return out;
    }

    private PerfBreakdown buildBreakdown(long workspaceId, Instant since, int runCount) {
        if (!traceJdbc.available()) {
            return new PerfBreakdown(0, 0, 0, 0, 0, 0, false);
        }
        long[] totals = new long[4]; // llmSpans, llmMs, toolSpans, toolMs
        try {
            traceJdbc.jdbc().query("""
                    SELECT type, COUNT(*) AS cnt, COALESCE(SUM(duration_ms), 0) AS total_ms
                    FROM trace_spans
                    WHERE workspace_id = ? AND created_at >= ? AND type IN ('LLM_CALL', 'TOOL_CALL')
                    GROUP BY type
                    """, rs -> {
                String type = rs.getString("type");
                long count = rs.getLong("cnt");
                long total = rs.getLong("total_ms");
                if ("LLM_CALL".equals(type)) {
                    totals[0] = count;
                    totals[1] = total;
                } else if ("TOOL_CALL".equals(type)) {
                    totals[2] = count;
                    totals[3] = total;
                }
            }, workspaceId, Timestamp.from(since));
        } catch (RuntimeException e) {
            return new PerfBreakdown(0, 0, 0, 0, 0, 0, false);
        }
        int samples = Math.max(1, runCount);
        double avgLlm = (double) totals[1] / samples;
        double avgTool = (double) totals[3] / samples;
        double total = Math.max(1, totals[1] + totals[3]);
        return new PerfBreakdown(round1(avgLlm), round1(avgTool),
                round1(totals[1] * 100.0 / total), round1(totals[3] * 100.0 / total),
                (int) totals[0], (int) totals[2], true);
    }

    private List<SloThreshold> buildSlos(RunPerf runs, List<ModelPerf> models) {
        double worstModelP95 = models.stream().mapToDouble(m -> m.latencyMs().p95()).max().orElse(0);
        List<SloThreshold> slos = new ArrayList<>();
        slos.add(new SloThreshold("run.p95DurationMs", "Run 端到端耗时 P95",
                slo.getRunP95DurationMs(), runs.durationMs().p95(), "ms",
                runs.durationMs().samples() > 0 && runs.durationMs().p95() > slo.getRunP95DurationMs()));
        slos.add(new SloThreshold("run.failureRatePercent", "Run 失败率",
                slo.getRunFailureRatePercent(), runs.failureRatePercent(), "%",
                runs.samples() > 0 && runs.failureRatePercent() > slo.getRunFailureRatePercent()));
        slos.add(new SloThreshold("run.p95TtftMs", "首 Token 延迟（TTFT）P95",
                slo.getRunP95TtftMs(), runs.ttftMs().p95(), "ms",
                runs.ttftMs().samples() > 0 && runs.ttftMs().p95() > slo.getRunP95TtftMs()));
        slos.add(new SloThreshold("model.p95LatencyMs", "模型调用耗时 P95（最差模型）",
                slo.getModelP95LatencyMs(), round1(worstModelP95), "ms",
                !models.isEmpty() && worstModelP95 > slo.getModelP95LatencyMs()));
        return slos;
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

    /** 最近秩分位数（nearest-rank）：p50 / p95 / p99 与均值；空样本返回全 0。 */
    public static LatencyPercentiles percentiles(List<Double> values) {
        if (values == null || values.isEmpty()) {
            return new LatencyPercentiles(0, 0, 0, 0, 0);
        }
        List<Double> sorted = values.stream().filter(java.util.Objects::nonNull).sorted().toList();
        if (sorted.isEmpty()) {
            return new LatencyPercentiles(0, 0, 0, 0, 0);
        }
        double sum = sorted.stream().mapToDouble(Double::doubleValue).sum();
        return new LatencyPercentiles(sorted.size(), round1(percentile(sorted, 0.50)),
                round1(percentile(sorted, 0.95)), round1(percentile(sorted, 0.99)),
                round1(sum / sorted.size()));
    }

    private static double percentile(List<Double> sorted, double ratio) {
        int index = (int) Math.ceil(sorted.size() * ratio) - 1;
        index = Math.max(0, Math.min(sorted.size() - 1, index));
        return sorted.get(index);
    }

    private static double average(List<Double> values) {
        if (values == null || values.isEmpty()) {
            return 0;
        }
        double sum = 0;
        for (Double value : values) {
            if (value != null) {
                sum += value;
            }
        }
        return sum / values.size();
    }

    private static long nvl(Integer value) {
        return value == null ? 0L : value;
    }

    private static double round1(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    /** 前缀缓存命中率：cached_tokens 占 prompt_tokens 的百分比（0~100，1 位小数）。 */
    static double cacheHitRate(long promptTokens, long cachedTokens) {
        if (promptTokens <= 0 || cachedTokens <= 0) {
            return 0;
        }
        return round1(Math.min(100.0, cachedTokens * 100.0 / promptTokens));
    }

    private static double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}
