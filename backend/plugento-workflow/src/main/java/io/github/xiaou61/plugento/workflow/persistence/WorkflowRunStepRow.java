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
    /** 并行步骤运行态 JSON：{onError, items:[{name,agentProfileId,prompt,status,sessionId,childRunId,output,errorMessage,startedAt,finishedAt}]}（ADR-0084）。 */
    public String subStepsJson;
    /** 子流程步骤引用的工作流 ID 与输入模板快照（ADR-0084）。 */
    public Long subWorkflowId;
    public String inputTemplate;
    /** A2A 步骤引用的远程 A2A Agent ID（ADR-0099）；非 A2A 步骤为空。 */
    public Long remoteAgentId;
    public String conditionText;
    public Integer trueStep;
    public Integer falseStep;
    public Instant startedAt;
    public Instant finishedAt;
}
