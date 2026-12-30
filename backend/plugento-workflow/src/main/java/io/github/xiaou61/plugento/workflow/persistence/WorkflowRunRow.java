package io.github.xiaou61.plugento.workflow.persistence;

import java.time.Instant;

public class WorkflowRunRow {
    public Long id;
    public Long workspaceId;
    public Long workflowId;
    public String workflowName;
    public Long triggeredBy;
    public Long sourceSessionId;
    /** 子流程运行时指向父运行；普通运行/定时触发为空（ADR-0084）。 */
    public Long parentRunId;
    public String inputText;
    public String status;
    public Integer currentStepIndex;
    public String errorMessage;
    public Instant createdAt;
    public Instant updatedAt;
    public Instant finishedAt;
}
