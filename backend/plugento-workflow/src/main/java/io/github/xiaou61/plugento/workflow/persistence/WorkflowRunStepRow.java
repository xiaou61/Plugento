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
    /** 审批步骤运行态 JSON（mode/审批人/待审批/已通过/记录，ADR-0074）；非审批步骤为空。 */
    public String approvalJson;
    /** Agent 步骤级超时（秒，null=默认 1800）与失败重试次数（null=0，ADR-0075）。 */
    public Integer timeoutSeconds;
    public Integer maxRetries;
    public String conditionText;
    public Integer trueStep;
    public Integer falseStep;
    public Instant startedAt;
    public Instant finishedAt;
}
