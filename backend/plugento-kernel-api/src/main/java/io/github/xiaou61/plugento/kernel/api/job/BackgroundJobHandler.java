package io.github.xiaou61.plugento.kernel.api.job;

/**
 * 通用后台任务处理器（ADR-0091）：模块/插件按 jobType 注册，由任务中心调度器串行认领并执行；
 * 抛出异常时由任务中心按 maxAttempts 退避重试，耗尽后置死信（DEAD）等待人工重试。
 */
public interface BackgroundJobHandler {

    record Context(long jobId, long workspaceId, String jobType, String payloadJson, int attempt) {}

    /** 任务类型，与入队时的 jobType 一致（如 ANOMALY_SCAN、RETENTION_CLEANUP）。 */
    String jobType();

    void execute(Context context) throws Exception;
}
