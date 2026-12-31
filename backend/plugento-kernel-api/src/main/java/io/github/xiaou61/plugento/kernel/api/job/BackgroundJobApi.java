package io.github.xiaou61.plugento.kernel.api.job;

import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import java.time.Instant;

/**
 * 统一后台任务中心端口（ADR-0091）：聚合通用后台任务台账与现有异步来源
 * （定时任务、出站 Webhook、推送投递、评测运行、工作流运行）的执行历史，支持筛选、汇总与手动重试/重跑。
 */
public interface BackgroundJobApi {

    /**
     * 统一任务视图。key 为 "source:sourceId"（如 job:12、push:34）；status 归一化为
     * PENDING / RUNNING / SUCCEEDED / FAILED / DEAD / CANCELLED / WAITING / SCHEDULED / DISABLED。
     */
    record JobView(String key, String source, long sourceId, String jobType, String name, String status,
            int attempts, int maxAttempts, String idempotencyKey, String lastError, Instant nextRetryAt,
            Instant startedAt, Instant finishedAt, Instant createdAt, Instant updatedAt, boolean retryable) {}

    record JobSummary(long total, long pending, long running, long failed, long dead, long succeeded,
            long scheduled) {}

    /** 入队通用后台任务：幂等键非空时同工作区重复入队返回已有任务（不重复执行）。 */
    record JobInput(String jobType, String name, String idempotencyKey, String payloadJson, Integer maxAttempts,
            Instant nextRunAt) {}

    PageResult<JobView> list(long workspaceId, String source, String status, PageQuery query);

    JobSummary summary(long workspaceId);

    JobView get(long workspaceId, String key);

    /** 手动重试/重跑：job/outbound 重置为 PENDING 重新投递，push/eval/workflow 创建新的执行，scheduled 立即触发一次。 */
    JobView retry(long workspaceId, long actorId, String key);

    /** 入队一条通用后台任务（幂等：相同 idempotencyKey 返回已有任务）。 */
    JobView enqueue(long workspaceId, JobInput input);
}
