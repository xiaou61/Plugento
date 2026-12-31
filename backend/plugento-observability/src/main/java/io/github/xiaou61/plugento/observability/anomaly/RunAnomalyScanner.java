package io.github.xiaou61.plugento.observability.anomaly;

import io.github.xiaou61.plugento.kernel.api.inspect.RunInspectApi;
import io.github.xiaou61.plugento.kernel.api.inspect.RunInspectApi.EventRow;
import io.github.xiaou61.plugento.kernel.api.inspect.RunInspectApi.FinishedRun;
import io.github.xiaou61.plugento.kernel.api.observability.ObservabilityApi.AnomalyScanResult;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import io.github.xiaou61.plugento.observability.anomaly.RunAnomalyRules.Event;
import io.github.xiaou61.plugento.observability.anomaly.RunAnomalyRules.Finding;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** 运行异常扫描器（ADR-0089）：定时/手动扫描 COMPLETED Run，按工作区 features.observability 开关零行为。 */
@Service
public class RunAnomalyScanner {

    private static final Logger log = LoggerFactory.getLogger(RunAnomalyScanner.class);
    private static final int MANUAL_SCAN_MAX = 2000;
    private static final int BASELINE_DAYS = 7;
    private static final int BASELINE_LIMIT = 1000;
    private static final int RETENTION_DAYS = 90;
    private static final long OVERLAP_SECONDS = 120;

    private final RunInspectApi runInspectApi;
    private final RunAnomalyStore store;
    private final RunAnomalyMapper mapper;
    private final PlatformSettingsApi settingsApi;
    private final ObservabilityScanProperties properties;
    private volatile Instant lastWatermark;

    public RunAnomalyScanner(RunInspectApi runInspectApi, RunAnomalyStore store, RunAnomalyMapper mapper,
            PlatformSettingsApi settingsApi, ObservabilityScanProperties properties) {
        this.runInspectApi = runInspectApi;
        this.store = store;
        this.mapper = mapper;
        this.settingsApi = settingsApi;
        this.properties = properties;
    }

    /** 定时任务：扫描上一轮水位（重叠 2 分钟防漏）到当前时间内完成的 Run，并执行 90 天/孤儿清理。 */
    public void scanScheduled() {
        Instant now = Instant.now();
        Duration interval = properties.getAnomalyScanInterval();
        Instant since = lastWatermark == null ? now.minus(interval).minusSeconds(OVERLAP_SECONDS)
                : lastWatermark.minusSeconds(OVERLAP_SECONDS);
        lastWatermark = now;
        AnomalyScanResult result = scanWindow(null, since, now, properties.getAnomalyScanBatch());
        try {
            int expired = mapper.deleteOlderThan(now.minus(RETENTION_DAYS, ChronoUnit.DAYS));
            int orphans = mapper.deleteOrphans();
            if (expired > 0 || orphans > 0) {
                log.info("运行异常保留清理完成：过期 {} 条，孤儿 {} 条", expired, orphans);
            }
        } catch (RuntimeException e) {
            log.warn("运行异常保留清理失败：{}", e.getMessage());
        }
        if (result.scanned() > 0) {
            log.info("运行异常定时扫描完成：扫描 {} 个 Run，命中 {} 个", result.scanned(), result.flagged());
        }
    }

    /** 手动回填扫描：仅扫描指定工作区，sinceMinutes 1~10080（默认 60），单次最多 2000 条。 */
    public AnomalyScanResult scanWorkspace(long workspaceId, int sinceMinutes) {
        int minutes = Math.max(1, Math.min(10080, sinceMinutes <= 0 ? 60 : sinceMinutes));
        Instant now = Instant.now();
        Instant since = now.minusSeconds(minutes * 60L);
        int maxRuns = Math.max(properties.getAnomalyScanBatch(), MANUAL_SCAN_MAX);
        return scanWindow(workspaceId, since, now, maxRuns);
    }

    private AnomalyScanResult scanWindow(Long workspaceId, Instant since, Instant until, int maxRuns) {
        int scanned = 0;
        int flagged = 0;
        int batchSize = properties.getAnomalyScanBatch();
        long afterId = 0;
        while (scanned < maxRuns) {
            int limit = Math.min(batchSize, maxRuns - scanned);
            List<FinishedRun> runs = runInspectApi.listFinished(workspaceId, "COMPLETED", since, until, afterId,
                    limit);
            if (runs.isEmpty()) {
                break;
            }
            for (FinishedRun run : runs) {
                afterId = Math.max(afterId, run.id());
                if (!settingsApi.isFeatureEnabled(run.workspaceId(), "observability")) {
                    continue;
                }
                scanned++;
                if (evaluateAndStore(run)) {
                    flagged++;
                }
            }
            if (runs.size() < limit) {
                break;
            }
        }
        return new AnomalyScanResult(scanned, flagged);
    }

    private boolean evaluateAndStore(FinishedRun run) {
        try {
            String userMessage = runInspectApi.userMessageOfRun(run.id(), run.sessionId());
            List<Event> events = runInspectApi.eventsOfRun(run.id()).stream()
                    .map(RunAnomalyScanner::toEvent)
                    .toList();
            List<Integer> baseline = run.promptTokens() == null ? List.of()
                    : runInspectApi.promptTokenBaseline(run.workspaceId(), run.agentProfileId(),
                            Instant.now().minus(BASELINE_DAYS, ChronoUnit.DAYS), BASELINE_LIMIT);
            List<Finding> findings = RunAnomalyRules.evaluate(userMessage, run.promptTokens(), events, baseline);
            store.syncRun(run.workspaceId(), run.id(), findings);
            return !findings.isEmpty();
        } catch (RuntimeException e) {
            log.warn("运行异常扫描失败（run={}）：{}", run.id(), e.getMessage());
            return false;
        }
    }

    private static Event toEvent(EventRow row) {
        return new Event(row.type(), row.payloadJson());
    }
}
