package io.github.xiaou61.plugento.observability.metrics;

import io.github.xiaou61.plugento.kernel.api.observability.ObservabilityApi.SeriesPoint;
import io.github.xiaou61.plugento.kernel.api.observability.ObservabilityApi.ToolStat;
import io.github.xiaou61.plugento.kernel.api.trace.TraceRecorder;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * 实时指标聚合：在 TraceRecorder 入队前按分钟桶记录全部 Run / LLM / 工具调用（不受采样影响），
 * 供管理端监控大盘按 5/15/60 分钟窗口读取。指标保存在进程内存中，重启后重新累计。
 */
@Component
public class RealtimeMetricsAggregator {

    private static final long MINUTE_MS = 60_000L;
    private static final int MAX_MINUTES = 65;
    private static final int MAX_SAMPLES_PER_BUCKET = 400;
    private static final int MAX_TOP_TOOLS = 8;

    private final ConcurrentHashMap<Long, WorkspaceMetrics> workspaces = new ConcurrentHashMap<>();

    public record WindowMetrics(long completedRuns, long failedRuns, long cancelledRuns,
            long avgDurationMs, long p95DurationMs, long promptTokens, long completionTokens,
            long llmCalls, long llmErrors, long toolCalls, long toolErrors, long p95LlmMs, long p95ToolMs,
            List<SeriesPoint> series, List<ToolStat> topTools) {}

    public void recordSpan(TraceRecorder.Span span) {
        if (span == null || span.workspaceId() <= 0) {
            return;
        }
        boolean llm = "LLM_CALL".equals(span.type());
        boolean tool = "TOOL_CALL".equals(span.type());
        if (!llm && !tool) {
            return;
        }
        Instant at = span.finishedAt() != null ? span.finishedAt() : span.startedAt();
        long minute = minuteOf(at == null ? Instant.now() : at);
        long duration = span.durationMs() == null ? 0 : Math.max(0, span.durationMs());
        boolean error = !"SUCCESS".equals(span.status());
        Bucket bucket = workspace(span.workspaceId()).bucket(minute);
        synchronized (bucket) {
            if (llm) {
                bucket.llmCalls++;
                if (error) {
                    bucket.llmErrors++;
                }
                addSample(bucket.llmDurations, duration);
            } else {
                bucket.toolCalls++;
                if (error) {
                    bucket.toolErrors++;
                }
                addSample(bucket.toolDurations, duration);
                String toolName = span.toolName() == null || span.toolName().isBlank()
                        ? "unknown" : span.toolName();
                ToolBucket toolBucket = bucket.tools.computeIfAbsent(toolName, ignored -> new ToolBucket());
                toolBucket.calls++;
                if (error) {
                    toolBucket.errors++;
                }
                toolBucket.totalDurationMs += duration;
            }
        }
        workspace(span.workspaceId()).prune(minute - MAX_MINUTES);
    }

    public void recordRun(TraceRecorder.RunSummary run) {
        if (run == null || run.workspaceId() <= 0) {
            return;
        }
        String status = run.status();
        if (!"COMPLETED".equals(status) && !"FAILED".equals(status) && !"CANCELLED".equals(status)) {
            return;
        }
        Instant at = run.finishedAt() != null ? run.finishedAt() : run.startedAt();
        long minute = minuteOf(at == null ? Instant.now() : at);
        Bucket bucket = workspace(run.workspaceId()).bucket(minute);
        synchronized (bucket) {
            switch (status) {
                case "COMPLETED" -> bucket.completed++;
                case "FAILED" -> bucket.failed++;
                case "CANCELLED" -> bucket.cancelled++;
                default -> {
                }
            }
            if (run.durationMs() != null) {
                addSample(bucket.runDurations, Math.max(0, run.durationMs()));
            }
            if (run.promptTokens() != null) {
                bucket.promptTokens += run.promptTokens();
            }
            if (run.completionTokens() != null) {
                bucket.completionTokens += run.completionTokens();
            }
        }
        workspace(run.workspaceId()).prune(minute - MAX_MINUTES);
    }

    public WindowMetrics snapshot(long workspaceId, int windowMinutes, Instant now) {
        int minutes = Math.max(1, Math.min(60, windowMinutes));
        long endMinute = minuteOf(now);
        long startMinute = endMinute - minutes + 1;
        WorkspaceMetrics metrics = workspaces.get(workspaceId);
        if (metrics != null) {
            metrics.prune(endMinute - MAX_MINUTES);
        }

        long completed = 0;
        long failed = 0;
        long cancelled = 0;
        long promptTokens = 0;
        long completionTokens = 0;
        long llmCalls = 0;
        long llmErrors = 0;
        long toolCalls = 0;
        long toolErrors = 0;
        List<Long> runDurations = new ArrayList<>();
        List<Long> llmDurations = new ArrayList<>();
        List<Long> toolDurations = new ArrayList<>();
        Map<String, ToolAgg> tools = new HashMap<>();
        List<SeriesPoint> series = new ArrayList<>(minutes);

        for (long minute = startMinute; minute <= endMinute; minute++) {
            Bucket bucket = metrics == null ? null : metrics.buckets.get(minute);
            if (bucket == null) {
                series.add(new SeriesPoint(minute * MINUTE_MS, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0));
                continue;
            }
            long bCompleted;
            long bFailed;
            long bCancelled;
            long bPrompt;
            long bCompletion;
            long bLlmCalls;
            long bLlmErrors;
            long bToolCalls;
            long bToolErrors;
            long bAvgRun;
            synchronized (bucket) {
                bCompleted = bucket.completed;
                bFailed = bucket.failed;
                bCancelled = bucket.cancelled;
                bPrompt = bucket.promptTokens;
                bCompletion = bucket.completionTokens;
                bLlmCalls = bucket.llmCalls;
                bLlmErrors = bucket.llmErrors;
                bToolCalls = bucket.toolCalls;
                bToolErrors = bucket.toolErrors;
                bAvgRun = average(bucket.runDurations);
                runDurations.addAll(bucket.runDurations);
                llmDurations.addAll(bucket.llmDurations);
                toolDurations.addAll(bucket.toolDurations);
                for (Map.Entry<String, ToolBucket> entry : bucket.tools.entrySet()) {
                    ToolBucket tb = entry.getValue();
                    ToolAgg agg = tools.computeIfAbsent(entry.getKey(), ignored -> new ToolAgg());
                    agg.calls += tb.calls;
                    agg.errors += tb.errors;
                    agg.totalDurationMs += tb.totalDurationMs;
                }
            }
            completed += bCompleted;
            failed += bFailed;
            cancelled += bCancelled;
            promptTokens += bPrompt;
            completionTokens += bCompletion;
            llmCalls += bLlmCalls;
            llmErrors += bLlmErrors;
            toolCalls += bToolCalls;
            toolErrors += bToolErrors;
            series.add(new SeriesPoint(minute * MINUTE_MS, bCompleted, bFailed, bCancelled,
                    bLlmCalls, bLlmErrors, bToolCalls, bToolErrors, bPrompt, bCompletion, bAvgRun));
        }

        List<ToolStat> topTools = tools.entrySet().stream()
                .sorted(Comparator.<Map.Entry<String, ToolAgg>>comparingLong(e -> e.getValue().calls)
                        .reversed().thenComparing(Map.Entry::getKey))
                .limit(MAX_TOP_TOOLS)
                .map(e -> new ToolStat(e.getKey(), e.getValue().calls, e.getValue().errors,
                        e.getValue().calls == 0 ? 0 : e.getValue().totalDurationMs / e.getValue().calls))
                .toList();
        return new WindowMetrics(completed, failed, cancelled, average(runDurations), p95(runDurations),
                promptTokens, completionTokens, llmCalls, llmErrors, toolCalls, toolErrors,
                p95(llmDurations), p95(toolDurations), series, topTools);
    }

    private WorkspaceMetrics workspace(long workspaceId) {
        return workspaces.computeIfAbsent(workspaceId, ignored -> new WorkspaceMetrics());
    }

    private static long minuteOf(Instant instant) {
        return Math.floorDiv(instant.toEpochMilli(), MINUTE_MS);
    }

    // shortcut: 每分钟每类只保留前 400 个耗时样本估算 P95，高吞吐场景改用 TDigest 或预聚合表
    private static void addSample(List<Long> samples, long value) {
        if (samples.size() < MAX_SAMPLES_PER_BUCKET) {
            samples.add(value);
        }
    }

    private static long average(List<Long> samples) {
        if (samples.isEmpty()) {
            return 0;
        }
        long sum = 0;
        for (long value : samples) {
            sum += value;
        }
        return sum / samples.size();
    }

    private static long p95(List<Long> samples) {
        if (samples.isEmpty()) {
            return 0;
        }
        List<Long> sorted = new ArrayList<>(samples);
        sorted.sort(Long::compareTo);
        int index = (int) Math.ceil(sorted.size() * 0.95) - 1;
        return sorted.get(Math.max(0, Math.min(sorted.size() - 1, index)));
    }

    private static final class WorkspaceMetrics {
        private final ConcurrentHashMap<Long, Bucket> buckets = new ConcurrentHashMap<>();

        private Bucket bucket(long minute) {
            return buckets.computeIfAbsent(minute, ignored -> new Bucket());
        }

        private void prune(long keepFromMinute) {
            buckets.keySet().removeIf(minute -> minute < keepFromMinute);
        }
    }

    private static final class Bucket {
        private long completed;
        private long failed;
        private long cancelled;
        private long promptTokens;
        private long completionTokens;
        private long llmCalls;
        private long llmErrors;
        private long toolCalls;
        private long toolErrors;
        private final List<Long> runDurations = new ArrayList<>();
        private final List<Long> llmDurations = new ArrayList<>();
        private final List<Long> toolDurations = new ArrayList<>();
        private final Map<String, ToolBucket> tools = new HashMap<>();
    }

    private static final class ToolBucket {
        private long calls;
        private long errors;
        private long totalDurationMs;
    }

    private static final class ToolAgg {
        private long calls;
        private long errors;
        private long totalDurationMs;
    }
}
