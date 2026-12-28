package io.github.xiaou61.plugento.workflow.persistence;

import java.time.Instant;

public class WorkflowRunStepRow {
    public Long id;
    public Long runId;
    public Integer stepIndex;
    public String stepName;
    public String stepType;
    public Long agentProfileId;
    public String promptText;
    public String status;
    public Long sessionId;
    public Long childRunId;
    public String outputText;
    public String errorMessage;
    public String conditionText;
    public Integer trueStep;
    public Integer falseStep;
    public Instant startedAt;
    public Instant finishedAt;
}
