package io.github.xiaou61.plugento.kernel.api.workflow;

import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import java.time.Instant;
import java.util.List;

/**
 * 多 Agent 工作流编排（可选模块 plugento-workflow）：固定步骤串行（agent 步骤调用指定 Agent，approval 步骤等待人工审批，
 * condition 步骤条件分支，parallel 步骤虚拟线程并行子步骤，subflow 步骤调用同工作区子工作流），
 * 每个 agent 步骤/并行子步骤复用普通会话与 Run（沿用确认卡、配额、审计与运行追踪）。
 * approval 步骤支持或签（ANY，默认）/ 会签（ALL）、指定审批人、转交、审批意见与超时自动拒绝（ADR-0074）。
 * 并行/子流程见 ADR-0084。
 */
public interface WorkflowApi {

    /** 并行步骤的子步骤配置：名称、Agent 与提示词模板（支持 {{input}} / {{previous}} / {{> key}}）。 */
    record ParallelSubStep(String name, Long agentProfileId, String prompt) {}

    /**
     * approval 步骤可选字段：approvalMode=ANY（默认）/ALL；approverUserIds 为空时任意 ADMIN 可审批；
     * timeoutMinutes=1~1440，超时自动拒绝（null 不超时）；ADR-0086 追加 notifyOnCreate（进入待审批时是否推送，缺省视为开启）、
     * notifyChannel（auto/email/wecom/dingtalk/feishu）、escalateUserIds + escalateBeforeMinutes（超时前向升级对象提醒，
     * 需配合 timeoutMinutes 且提前分钟数小于超时）。
     * parallel 步骤：subSteps 1~8 个子步骤，onError=fail（默认）/continue，timeoutSeconds 为每个子步骤超时；
     * subflow 步骤：subWorkflowId 同工作区工作流 ID，inputTemplate 输入模板，timeoutSeconds 等待子运行超时（默认 1800）。
     */
    record StepInput(String name, String type, Long agentProfileId, String prompt, String condition,
            Integer trueStep, Integer falseStep, String approvalMode, List<Long> approverUserIds,
            Integer timeoutMinutes, Integer timeoutSeconds, Integer maxRetries, List<ParallelSubStep> subSteps,
            String onError, Long subWorkflowId, String inputTemplate,
            Boolean notifyOnCreate, String notifyChannel, List<Long> escalateUserIds,
            Integer escalateBeforeMinutes, Long remoteAgentId) {
        public StepInput(String name, String type, Long agentProfileId, String prompt) {
            this(name, type, agentProfileId, prompt, null, null, null, null, null, null, null, null, null, null,
                    null, null, null, null, null, null, null);
        }

        public StepInput(String name, String type, Long agentProfileId, String prompt, String condition,
                Integer trueStep, Integer falseStep, String approvalMode, List<Long> approverUserIds,
                Integer timeoutMinutes, Integer timeoutSeconds, Integer maxRetries) {
            this(name, type, agentProfileId, prompt, condition, trueStep, falseStep, approvalMode, approverUserIds,
                    timeoutMinutes, timeoutSeconds, maxRetries, null, null, null, null, null, null, null, null, null);
        }

        /** 兼容 16 参构造：并行/子流程字段（工作流 2.0，ADR-0084）。 */
        public StepInput(String name, String type, Long agentProfileId, String prompt, String condition,
                Integer trueStep, Integer falseStep, String approvalMode, List<Long> approverUserIds,
                Integer timeoutMinutes, Integer timeoutSeconds, Integer maxRetries, List<ParallelSubStep> subSteps,
                String onError, Long subWorkflowId, String inputTemplate) {
            this(name, type, agentProfileId, prompt, condition, trueStep, falseStep, approvalMode, approverUserIds,
                    timeoutMinutes, timeoutSeconds, maxRetries, subSteps, onError, subWorkflowId, inputTemplate,
                    null, null, null, null, null);
        }

        /** 兼容 20 参构造：不含 A2A 远程 Agent 字段（ADR-0099）。 */
        public StepInput(String name, String type, Long agentProfileId, String prompt, String condition,
                Integer trueStep, Integer falseStep, String approvalMode, List<Long> approverUserIds,
                Integer timeoutMinutes, Integer timeoutSeconds, Integer maxRetries, List<ParallelSubStep> subSteps,
                String onError, Long subWorkflowId, String inputTemplate, Boolean notifyOnCreate,
                String notifyChannel, List<Long> escalateUserIds, Integer escalateBeforeMinutes) {
            this(name, type, agentProfileId, prompt, condition, trueStep, falseStep, approvalMode, approverUserIds,
                    timeoutMinutes, timeoutSeconds, maxRetries, subSteps, onError, subWorkflowId, inputTemplate,
                    notifyOnCreate, notifyChannel, escalateUserIds, escalateBeforeMinutes, null);
        }
    }

    record StepView(int index, String name, String type, Long agentProfileId, String prompt, String condition,
            Integer trueStep, Integer falseStep, String approvalMode, List<Long> approverUserIds,
            Integer timeoutMinutes, Integer timeoutSeconds, Integer maxRetries, List<ParallelSubStep> subSteps,
            String onError, Long subWorkflowId, String inputTemplate,
            Boolean notifyOnCreate, String notifyChannel, List<Long> escalateUserIds,
            Integer escalateBeforeMinutes, Long remoteAgentId) {
        /** 兼容 16 参构造：不含审批通知/升级字段。 */
        public StepView(int index, String name, String type, Long agentProfileId, String prompt, String condition,
                Integer trueStep, Integer falseStep, String approvalMode, List<Long> approverUserIds,
                Integer timeoutMinutes, Integer timeoutSeconds, Integer maxRetries, List<ParallelSubStep> subSteps,
                String onError, Long subWorkflowId, String inputTemplate) {
            this(index, name, type, agentProfileId, prompt, condition, trueStep, falseStep, approvalMode,
                    approverUserIds, timeoutMinutes, timeoutSeconds, maxRetries, subSteps, onError, subWorkflowId,
                    inputTemplate, null, null, null, null, null);
        }

        /** 兼容 20 参构造：不含 A2A 远程 Agent 字段（ADR-0099）。 */
        public StepView(int index, String name, String type, Long agentProfileId, String prompt, String condition,
                Integer trueStep, Integer falseStep, String approvalMode, List<Long> approverUserIds,
                Integer timeoutMinutes, Integer timeoutSeconds, Integer maxRetries, List<ParallelSubStep> subSteps,
                String onError, Long subWorkflowId, String inputTemplate, Boolean notifyOnCreate,
                String notifyChannel, List<Long> escalateUserIds, Integer escalateBeforeMinutes) {
            this(index, name, type, agentProfileId, prompt, condition, trueStep, falseStep, approvalMode,
                    approverUserIds, timeoutMinutes, timeoutSeconds, maxRetries, subSteps, onError, subWorkflowId,
                    inputTemplate, notifyOnCreate, notifyChannel, escalateUserIds, escalateBeforeMinutes, null);
        }
    }

    record WorkflowView(long id, String name, String description, List<StepView> steps, boolean enabled,
            long createdBy, Instant createdAt, Instant updatedAt) {}

    record WorkflowInput(String name, String description, List<StepInput> steps, Boolean enabled) {}

    /** 工作流定义版本快照（创建/更新/回滚各追加一个版本号）。 */
    record WorkflowVersionView(int versionNo, String name, String description, List<StepView> steps, boolean enabled,
            long createdBy, Instant createdAt) {}

    /** 内置工作流模板（无需数据库）：steps 可直接填入创建/编辑表单，Agent 步骤需用户自行选择 Agent。 */
    record WorkflowTemplateView(String key, String name, String description, List<StepInput> steps) {}

    /** 试运行单步结果：Agent 步骤给出渲染后的提示词，其他步骤给出配置说明。 */
    record DryRunStepView(int index, String name, String type, String renderedPrompt, String condition,
            String note) {}

    record DryRunView(long workflowId, String workflowName, String input, List<DryRunStepView> steps) {}

    /** 某提示词模板 key 被工作流步骤以 {{> key}} 片段引用的情况（供提示词库引用列表用）。 */
    record WorkflowPromptRef(long workflowId, String workflowName, List<Integer> stepIndexes) {}

    /** 审批记录：action = APPROVE / REJECT / TRANSFER / TIMEOUT_REJECT；toUserId 仅 TRANSFER 有值。 */
    record ApprovalRecordView(long userId, String action, Long toUserId, String comment, Instant at) {}

    /** 审批运行态（随运行步骤返回）：pendingApproverUserIds 为空且未指定审批人时任意 ADMIN 可审批。 */
    record ApprovalStateView(String mode, List<Long> approverUserIds, Integer timeoutMinutes,
            List<Long> pendingApproverUserIds, List<Long> approvedUserIds, List<ApprovalRecordView> records) {
        public ApprovalStateView {
            approverUserIds = approverUserIds == null ? List.of() : List.copyOf(approverUserIds);
            pendingApproverUserIds = pendingApproverUserIds == null ? List.of() : List.copyOf(pendingApproverUserIds);
            approvedUserIds = approvedUserIds == null ? List.of() : List.copyOf(approvedUserIds);
            records = records == null ? List.of() : List.copyOf(records);
        }
    }

    /** 并行步骤子步骤运行态（随运行步骤返回）：状态、输出、子会话/子运行号与错误。 */
    record RunSubStepView(String name, Long agentProfileId, String prompt, String status, Long sessionId,
            Long childRunId, String output, String errorMessage, Instant startedAt, Instant finishedAt) {}

    record RunStepView(int index, String name, String type, Long agentProfileId, String prompt, String status,
            Long sessionId, Long childRunId, String output, String errorMessage, Instant startedAt,
            Instant finishedAt, String condition, Integer trueStep, Integer falseStep, ApprovalStateView approval,
            Integer timeoutSeconds, Integer maxRetries, List<RunSubStepView> subSteps, Long subWorkflowId,
            String inputTemplate, Long remoteAgentId) {
        /** 兼容 21 参构造：不含 A2A 远程 Agent 字段（ADR-0099）。 */
        public RunStepView(int index, String name, String type, Long agentProfileId, String prompt, String status,
                Long sessionId, Long childRunId, String output, String errorMessage, Instant startedAt,
                Instant finishedAt, String condition, Integer trueStep, Integer falseStep, ApprovalStateView approval,
                Integer timeoutSeconds, Integer maxRetries, List<RunSubStepView> subSteps, Long subWorkflowId,
                String inputTemplate) {
            this(index, name, type, agentProfileId, prompt, status, sessionId, childRunId, output, errorMessage,
                    startedAt, finishedAt, condition, trueStep, falseStep, approval, timeoutSeconds, maxRetries,
                    subSteps, subWorkflowId, inputTemplate, null);
        }
    }

    record WorkflowRunView(long id, long workflowId, String workflowName, long triggeredBy, String input,
            String status, int currentStepIndex, String errorMessage, Instant createdAt, Instant updatedAt,
            Instant finishedAt, List<RunStepView> steps, Long sourceSessionId, Long parentRunId) {}

    PageResult<WorkflowView> listWorkflows(long workspaceId, PageQuery query);

    WorkflowView getWorkflow(long workspaceId, long id);

    WorkflowView createWorkflow(long workspaceId, long userId, WorkflowInput input);

    default WorkflowView updateWorkflow(long workspaceId, long id, WorkflowInput input) {
        return updateWorkflow(workspaceId, id, input, 0L);
    }

    /** 修改工作流并追加一个版本快照（actorId 记入版本历史）。 */
    WorkflowView updateWorkflow(long workspaceId, long id, WorkflowInput input, long actorId);

    /** 内置工作流模板列表（并行调研、审批后发布、子流程示例）。 */
    List<WorkflowTemplateView> listTemplates();

    /** 工作流定义版本历史（按版本号倒序分页）。 */
    PageResult<WorkflowVersionView> listVersions(long workspaceId, long workflowId, PageQuery query);

    /** 回滚到指定历史版本：把该版本内容恢复为当前定义并追加一个新版本快照。 */
    WorkflowView rollbackWorkflow(long workspaceId, long id, int versionNo);

    /** 试运行：按输入渲染步骤提示词与审批/条件/并行/子流程配置说明，不创建会话/运行、不调用模型、不落库。 */
    DryRunView dryRun(long workspaceId, long id, String input);

    void deleteWorkflow(long workspaceId, long id);

    default WorkflowRunView startRun(long workspaceId, long userId, long workflowId, String input) {
        return startRun(workspaceId, userId, workflowId, input, null);
    }

    /** sourceSessionId 可空：非空时每个 Agent 步骤从该主线会话自动创建分支并在分支中执行（ADR-0055）。 */
    WorkflowRunView startRun(long workspaceId, long userId, long workflowId, String input, Long sourceSessionId);

    PageResult<WorkflowRunView> listRuns(long workspaceId, Long workflowId, PageQuery query);

    WorkflowRunView getRun(long workspaceId, long runId);

    /** 审批等待中的 approval 步骤：通过后继续后续步骤（ALL 会签需全部指定审批人通过），拒绝则工作流运行失败。 */
    default WorkflowRunView decideStep(long workspaceId, long userId, long runId, int stepIndex, boolean approve) {
        return decideStep(workspaceId, userId, runId, stepIndex, approve, null);
    }

    /** 同 decideStep，comment 为审批意见（可选，≤500 字符）。 */
    WorkflowRunView decideStep(long workspaceId, long userId, long runId, int stepIndex, boolean approve,
            String comment);

    /** 转交审批：当前审批人把待审批步骤转交给同工作区其他成员，目标用户成为新审批人并记录 TRANSFER。 */
    WorkflowRunView transferStep(long workspaceId, long userId, long runId, int stepIndex, long toUserId,
            String comment);

    /** 我的待审批：等待当前用户审批的运行（指定审批人含自己，或未指定审批人且为 ADMIN），按运行 id 倒序分页。 */
    PageResult<WorkflowRunView> listPendingApprovals(long workspaceId, long userId, PageQuery query);

    WorkflowRunView cancelRun(long workspaceId, long userId, long runId);

    /** 扫描工作区工作流步骤提示词中对指定提示词模板 key 的 {{> key}} 引用。 */
    List<WorkflowPromptRef> listPromptReferences(long workspaceId, String templateKey);
}
