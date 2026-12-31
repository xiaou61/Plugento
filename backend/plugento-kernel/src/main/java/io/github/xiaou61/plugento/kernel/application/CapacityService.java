package io.github.xiaou61.plugento.kernel.application;

import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.admin.CapacityApi;
import io.github.xiaou61.plugento.kernel.api.chat.QuotaExceededException;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import io.github.xiaou61.plugento.kernel.cluster.ClusterLock;
import io.github.xiaou61.plugento.kernel.persistence.RunMapper;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Service;

/**
 * 容量与背压（ADR-0098）：按工作区限制同时活跃的 Run 数与排队 Run 数。
 * 开关 capacity.backpressureEnabled 默认关闭（关闭时零行为）；超限抛出 QuotaExceededException（HTTP 429）。
 * 计数来自 runs 表实时查询（多实例共享同一业务库），拒绝计数为进程内指标。
 */
@Service
public class CapacityService implements CapacityApi {

    private static final String KEY_ENABLED = "capacity.backpressureEnabled";
    private static final String KEY_MAX_ACTIVE = "capacity.maxActiveRunsPerWorkspace";
    private static final String KEY_MAX_QUEUED = "capacity.maxQueuedRunsPerWorkspace";
    private static final int DEFAULT_MAX_ACTIVE = 20;
    private static final int DEFAULT_MAX_QUEUED = 100;

    private final RunMapper runMapper;
    private final PlatformSettingsApi settingsApi;
    private final ClusterLock clusterLock;
    private final AtomicLong rejectedActive = new AtomicLong();
    private final AtomicLong rejectedQueued = new AtomicLong();

    public CapacityService(RunMapper runMapper, PlatformSettingsApi settingsApi, ClusterLock clusterLock) {
        this.runMapper = runMapper;
        this.settingsApi = settingsApi;
        this.clusterLock = clusterLock;
    }

    @Override
    public WorkspaceCapacityView status(long workspaceId) {
        Map<String, Object> settings = settingsApi.effectiveValues(workspaceId);
        boolean enabled = boolValue(settings.get(KEY_ENABLED), false);
        int maxActive = clamp(intValue(settings.get(KEY_MAX_ACTIVE), DEFAULT_MAX_ACTIVE), 1, 500);
        int maxQueued = clamp(intValue(settings.get(KEY_MAX_QUEUED), DEFAULT_MAX_QUEUED), 0, 1000);
        Map<String, Object> counts = runMapper.countCapacityByWorkspace(workspaceId);
        long active = count(counts, "active");
        long pending = count(counts, "pending");
        long running = count(counts, "running");
        long waiting = count(counts, "waiting");
        long queued = count(counts, "queued");
        boolean saturated = enabled && active >= maxActive;
        boolean queueSaturated = enabled && maxQueued > 0 && queued >= maxQueued;
        return new WorkspaceCapacityView(enabled, maxActive, maxQueued, active, pending, running, waiting, queued,
                saturated, queueSaturated, clusterLock != null && clusterLock.enabled(),
                rejectedActive.get(), rejectedQueued.get(), Instant.now());
    }

    @Override
    public void assertCanStartRun(long workspaceId, boolean queued) {
        Map<String, Object> settings = settingsApi.effectiveValues(workspaceId);
        if (!boolValue(settings.get(KEY_ENABLED), false)) {
            return;
        }
        int maxActive = clamp(intValue(settings.get(KEY_MAX_ACTIVE), DEFAULT_MAX_ACTIVE), 1, 500);
        int maxQueued = clamp(intValue(settings.get(KEY_MAX_QUEUED), DEFAULT_MAX_QUEUED), 0, 1000);
        Map<String, Object> counts = runMapper.countCapacityByWorkspace(workspaceId);
        if (queued) {
            long queuedCount = count(counts, "queued");
            if (maxQueued > 0 && queuedCount >= maxQueued) {
                rejectedQueued.incrementAndGet();
                throw new QuotaExceededException("工作区排队任务已达上限（" + maxQueued + "），请等待当前任务完成或稍后重试");
            }
            return;
        }
        long activeCount = count(counts, "active");
        if (activeCount >= maxActive) {
            rejectedActive.incrementAndGet();
            throw new QuotaExceededException("工作区并发运行数已达上限（" + maxActive + "），请等待已有任务完成或稍后重试");
        }
    }

    private static long count(Map<String, Object> counts, String key) {
        if (counts == null) {
            return 0L;
        }
        Object raw = counts.get(key);
        if (raw instanceof Number number) {
            return number.longValue();
        }
        Long parsed = raw == null ? null : Utils.parseLongOrNull(String.valueOf(raw));
        return parsed == null ? 0L : parsed;
    }

    private static boolean boolValue(Object raw, boolean fallback) {
        if (raw instanceof Boolean value) {
            return value;
        }
        if (raw instanceof String text) {
            return "true".equalsIgnoreCase(text.trim());
        }
        return fallback;
    }

    private static int intValue(Object raw, int fallback) {
        if (raw instanceof Number number) {
            return number.intValue();
        }
        Long parsed = raw == null ? null : Utils.parseLongOrNull(String.valueOf(raw));
        return parsed == null ? fallback : parsed.intValue();
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
