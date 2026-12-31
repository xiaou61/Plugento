package io.github.xiaou61.plugento.a2a.persistence;

import java.time.Instant;

public class A2aTaskRow {
    public Long id;
    public Long workspaceId;
    public String taskId;
    public String contextId;
    public String messageId;
    public String targetType;
    public Long targetId;
    public Long sessionId;
    public Long runId;
    public Long workflowRunId;
    /** 缓存的 A2A TaskState（如 TASK_STATE_WORKING / TASK_STATE_COMPLETED），读任务时按底层 Run 实时刷新。 */
    public String status;
    public String inputText;
    public String outputText;
    public String errorMessage;
    public Long createdBy;
    public Instant createdAt;
    public Instant updatedAt;

    public String targetKey() {
        return (targetType == null ? "AGENT" : targetType.toLowerCase(java.util.Locale.ROOT)) + "-" + targetId;
    }
}
