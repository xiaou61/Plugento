package io.github.xiaou61.plugento.kernel.api.workflow;

import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import java.time.Instant;
import java.util.List;

/**
 * 多 Agent 工作流编排（可选模块 plugento-workflow）：固定步骤串行（agent 步骤调用指定 Agent，approval 步骤等待人工审批），
 * 每个 agent 步骤复用普通会话与 Run（沿用确认卡、配额、审计与运行追踪）。
 */
public interface WorkflowApi {

    record StepInput(String name, String type, Long agentProfileId, String prompt, String condition,
            Integer trueStep, Integer falseStep) {
        public StepInput(String name, String type, Long agentProfileId, String prompt) {
            this(name, type, agentProfileId, prompt, null, null, null);
        }
    }

    record StepView(int index, String name, String type, Long agentProfileId, String prompt, String condition,
            Integer trueStep, Integer falseStep) {}


    record WorkflowView(long id, String name, String description, List<StepView> steps, boolean enabled,
            long createdBy, Instant createdAt, Instant updatedAt) {}

    record WorkflowInput(String name, String description, List<StepInput> steps, Boolean enabled) {}

    /** 某提示词模板 key 被工作流步骤以 {{> key}} 片段引用的情况（供提示词库引用列表用）。 */
    record WorkflowPromptRef(long workflowId, String workflowName, List<Integer> stepIndexes) {}

    record RunStepView(int index, String name, String type, Long agentProfileId, String prompt, String status,
            Long sessionId, Long childRunId, String output, String errorMessage, Instant startedAt,
            Instant finishedAt, String condition, Integer trueStep, Integer falseStep) {}

    record WorkflowRunView(long id, long workflowId, String workflowName, long triggeredBy, String input,
            String status, int currentStepIndex, String errorMessage, Instant createdAt, Instant updatedAt,
            Instant finishedAt, List<RunStepView> steps, Long sourceSessionId) {}

    PageResult<WorkflowView> listWorkflows(long workspaceId, PageQuery query);

    WorkflowView getWorkflow(long workspaceId, long id);

    WorkflowView createWorkflow(long workspaceId, long userId, WorkflowInput input);

    WorkflowView updateWorkflow(long workspaceId, long id, WorkflowInput input);

    void deleteWorkflow(long workspaceId, long id);

    default WorkflowRunView startRun(long workspaceId, long userId, long workflowId, String input) {
        return startRun(workspaceId, userId, workflowId, input, null);
    }

    /** sourceSessionId 可空：非空时每个 Agent 步骤从该主线会话自动创建分支并在分支中执行（ADR-0055）。 */
    WorkflowRunView startRun(long workspaceId, long userId, long workflowId, String input, Long sourceSessionId);

    PageResult<WorkflowRunView> listRuns(long workspaceId, Long workflowId, PageQuery query);

    WorkflowRunView getRun(long workspaceId, long runId);

    /** 审批等待中的 approval 步骤；通过则继续执行后续步骤，拒绝则工作流运行失败。 */
    WorkflowRunView decideStep(long workspaceId, long userId, long runId, int stepIndex, boolean approve);

    WorkflowRunView cancelRun(long workspaceId, long userId, long runId);

    /** 扫描工作区工作流步骤提示词中对指定提示词模板 key 的 {{> key}} 引用。 */
    List<WorkflowPromptRef> listPromptReferences(long workspaceId, String templateKey);
}
