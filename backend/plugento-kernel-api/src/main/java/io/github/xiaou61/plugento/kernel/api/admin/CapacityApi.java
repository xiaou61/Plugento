package io.github.xiaou61.plugento.kernel.api.admin;

import java.time.Instant;

/** 容量与背压管理端口（ADR-0098）：单工作区并发/排队上限状态与准入校验。 */
public interface CapacityApi {

    /**
     * 工作区容量视图：当前活跃/排队 Run 数与生效上限。
     * activeRuns 含 PENDING / RUNNING / WAITING_CONFIRMATION；queuedRuns 为 QUEUED。
     */
    record WorkspaceCapacityView(boolean backpressureEnabled, int maxActiveRunsPerWorkspace,
            int maxQueuedRunsPerWorkspace, long activeRuns, long pendingRuns, long runningRuns,
            long waitingConfirmationRuns, long queuedRuns, boolean saturated, boolean queueSaturated,
            boolean clusterLockEnabled, long rejectedActive, long rejectedQueued, Instant generatedAt) {}

    /** 当前工作区容量状态与进程内背压拒绝计数。 */
    WorkspaceCapacityView status(long workspaceId);

    /**
     * 新 Run 准入校验：背压开关关闭时无操作；活跃数达到 maxActiveRunsPerWorkspace 或
     * 排队数达到 maxQueuedRunsPerWorkspace（queued=true 且上限 > 0）时抛出 429 配额异常。
     */
    void assertCanStartRun(long workspaceId, boolean queued);
}
