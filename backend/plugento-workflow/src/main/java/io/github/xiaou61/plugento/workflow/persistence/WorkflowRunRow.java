package io.github.xiaou61.plugento.workflow.persistence;

import java.time.Instant;

public class WorkflowRunRow {
    public Long id;
    public Long workspaceId;
    public Long workflowId;
    public String workflowName;
    public Long triggeredBy;
    public Long sourceSessionId;
    public String inputText;
    public String status;
    public Integer currentStepIndex;
    public String errorMessage;
    public Instant createdAt;
    public Instant updatedAt;
    public Instant finishedAt;
}
