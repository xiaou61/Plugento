package io.github.xiaou61.plugento.workflow.application;

import io.github.xiaou61.plugento.account.api.AccountApi;
import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.admin.AgentProfileApi;
import io.github.xiaou61.plugento.kernel.api.admin.AuditLogApi;
import io.github.xiaou61.plugento.kernel.api.admin.PromptTemplateApi;
import io.github.xiaou61.plugento.kernel.api.a2a.A2aClientApi;
import io.github.xiaou61.plugento.kernel.api.chat.AccessDeniedException;
import io.github.xiaou61.plugento.kernel.api.chat.ChatApi;
import io.github.xiaou61.plugento.kernel.api.chat.MessageView;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.chat.RunView;
import io.github.xiaou61.plugento.kernel.api.chat.SessionView;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import io.github.xiaou61.plugento.kernel.api.workflow.WorkflowApi;
import io.github.xiaou61.plugento.workflow.persistence.WorkflowDefinitionMapper;
import io.github.xiaou61.plugento.workflow.persistence.WorkflowDefinitionRow;
import io.github.xiaou61.plugento.workflow.persistence.WorkflowRunMapper;
import io.github.xiaou61.plugento.workflow.persistence.WorkflowRunRow;
import io.github.xiaou61.plugento.workflow.persistence.WorkflowRunStepMapper;
import io.github.xiaou61.plugento.workflow.persistence.WorkflowRunStepRow;
import io.github.xiaou61.plugento.workflow.persistence.WorkflowVersionMapper;
import io.github.xiaou61.plugento.workflow.persistence.WorkflowVersionRow;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * 多 Agent 工作流执行引擎（v1）：固定步骤串行，agent 步骤为每一步创建独立会话并以触发者身份发起普通 Run
 * （复用确认卡、配额、审计与运行追踪），approval 步骤暂停等待人工审批后继续；不新增 Run 状态与内核改动。
 */
@Service
public class WorkflowService implements WorkflowApi, DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(WorkflowService.class);
    private static final int MAX_STEPS = 10;
    private static final int MAX_NAME_CHARS = 120;
    private static final int MAX_DESCRIPTION_CHARS = 500;
    private static final int MAX_PROMPT_CHARS = 4000;
    private static final int MAX_INPUT_CHARS = 8000;
    private static final long POLL_INTERVAL_MS = 400;
    private static final int DEFAULT_STEP_TIMEOUT_SECONDS = 1800;
    private static final int MIN_STEP_TIMEOUT_SECONDS = 1;
    private static final int MAX_STEP_TIMEOUT_SECONDS = 7200;
    private static final int MAX_STEP_RETRIES = 5;
    private static final long STALE_PENDING_SECONDS = 120;
    private static final long STALE_RUNNING_SECONDS = MAX_STEP_TIMEOUT_SECONDS + 300L;
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{(input|previous)\\}\\}");
    private static final String TYPE_AGENT = "agent";
    private static final String TYPE_A2A = "a2a";
    private static final String TYPE_APPROVAL = "approval";
    private static final String TYPE_CONDITION = "condition";
    private static final String TYPE_PARALLEL = "parallel";
    private static final String TYPE_SUBFLOW = "subflow";
    private static final int MAX_SUB_STEPS = 8;
    private static final int MAX_SUBFLOW_DEPTH = 3;
    private static final String ON_ERROR_FAIL = "fail";
    private static final String ON_ERROR_CONTINUE = "continue";
    private static final int MAX_CONDITION_CHARS = 500;
    private static final String APPROVAL_ANY = "ANY";
    private static final String APPROVAL_ALL = "ALL";
    private static final int MAX_APPROVERS = 20;
    private static final int MAX_TIMEOUT_MINUTES = 1440;
    private static final int MAX_COMMENT_CHARS = 500;
    private static final Pattern CONDITION_PATTERN = Pattern.compile(
            "^\\s*\\{\\{(input|previous)\\}\\}\\s+(contains|notContains|equals|startsWith|endsWith)\\s+(.+?)\\s*$");

    private final WorkflowDefinitionMapper definitionMapper;
    private final WorkflowRunMapper runMapper;
    private final WorkflowRunStepMapper stepMapper;
    private final WorkflowVersionMapper versionMapper;
    private final ChatApi chatApi;
    private final AgentProfileApi agentProfileApi;
    private final PromptTemplateApi promptTemplateApi;
    private final AccountApi accountApi;
    private final AuditLogApi auditLogApi;
    private final WorkflowApprovalNotifier approvalNotifier;
    private final PlatformSettingsApi settingsApi;
    private final ObjectProvider<A2aClientApi> a2aClientApiProvider;
    private final TransactionTemplate transactionTemplate;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledExecutorService staleReaper;

    public WorkflowService(WorkflowDefinitionMapper definitionMapper, WorkflowRunMapper runMapper,
            WorkflowRunStepMapper stepMapper, WorkflowVersionMapper versionMapper, ChatApi chatApi,
            AgentProfileApi agentProfileApi, PromptTemplateApi promptTemplateApi, AccountApi accountApi,
            AuditLogApi auditLogApi, WorkflowApprovalNotifier approvalNotifier, PlatformSettingsApi settingsApi,
            ObjectProvider<A2aClientApi> a2aClientApiProvider, TransactionTemplate transactionTemplate) {
        this.definitionMapper = definitionMapper;
        this.runMapper = runMapper;
        this.stepMapper = stepMapper;
        this.versionMapper = versionMapper;
        this.chatApi = chatApi;
        this.agentProfileApi = agentProfileApi;
        this.promptTemplateApi = promptTemplateApi;
        this.accountApi = accountApi;
        this.auditLogApi = auditLogApi;
        this.approvalNotifier = approvalNotifier;
        this.settingsApi = settingsApi;
        this.a2aClientApiProvider = a2aClientApiProvider;
        this.transactionTemplate = transactionTemplate;
        this.staleReaper = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "workflow-stale-reaper");
            thread.setDaemon(true);
            return thread;
        });
        this.staleReaper.scheduleWithFixedDelay(this::reapStaleSafely, 60, 60, TimeUnit.SECONDS);
    }

    // ---------- 定义 ----------

    @Override
    public PageResult<WorkflowView> listWorkflows(long workspaceId, PageQuery query) {
        List<WorkflowView> items = definitionMapper.list(workspaceId, query.offset(), query.size()).stream()
                .map(this::toView).toList();
        return PageResult.of(items, definitionMapper.count(workspaceId), query);
    }

    @Override
    public WorkflowView getWorkflow(long workspaceId, long id) {
        return toView(requireDefinition(workspaceId, id));
    }

    @Override
    public WorkflowView createWorkflow(long workspaceId, long userId, WorkflowInput input) {
        List<StepInput> steps = validate(workspaceId, input, null);
        Instant now = Instant.now();
        WorkflowDefinitionRow row = new WorkflowDefinitionRow();
        row.workspaceId = workspaceId;
        row.name = input.name().trim();
        row.description = Utils.trimToNull(input.description());
        row.stepsJson = serializeSteps(steps);
        row.enabled = input.enabled() == null || input.enabled();
        row.createdBy = userId;
        row.createdAt = now;
        row.updatedAt = now;
        definitionMapper.insert(row);
        saveVersion(row, userId);
        WorkflowView view = toView(row);
        AuditChanges.record("workflow", null, snapshot(view));
        return view;
    }

    @Override
    public WorkflowView updateWorkflow(long workspaceId, long id, WorkflowInput input, long actorId) {
        WorkflowDefinitionRow row = requireDefinition(workspaceId, id);
        WorkflowView before = toView(row);
        List<StepInput> steps = validate(workspaceId, input, id);
        row.name = input.name().trim();
        row.description = Utils.trimToNull(input.description());
        row.stepsJson = serializeSteps(steps);
        row.enabled = input.enabled() == null || input.enabled();
        row.updatedAt = Instant.now();
        definitionMapper.update(row);
        saveVersion(row, actorId > 0 ? actorId : (row.createdBy == null ? 0L : row.createdBy));
        WorkflowView after = toView(row);
        AuditChanges.record("workflow", snapshot(before), snapshot(after));
        return after;
    }

    @Override
    public List<WorkflowTemplateView> listTemplates() {
        ParallelSubStep research1 = new ParallelSubStep("行业现状", null, "请从行业现状角度调研并给出要点：{{input}}");
        ParallelSubStep research2 = new ParallelSubStep("竞品分析", null, "请从主要竞品与差异角度分析：{{input}}");
        ParallelSubStep research3 = new ParallelSubStep("风险提示", null, "请从潜在风险与合规角度分析：{{input}}");
        List<WorkflowTemplateView> templates = new ArrayList<>();
        templates.add(new WorkflowTemplateView("parallel-research", "并行调研",
                "并行调用多个 Agent 从行业、竞品、风险角度调研同一输入，再汇总为结构化结果（需为每个步骤选择 Agent）",
                List.of(
                        new StepInput("并行调研", TYPE_PARALLEL, null, "", null, null, null, null, null, null, null,
                                null, List.of(research1, research2, research3), ON_ERROR_FAIL, null, null),
                        new StepInput("汇总调研", TYPE_AGENT, null, "基于以下并行调研结果，输出结构化汇总：\n{{previous}}",
                                null, null, null, null, null, null, null, null, null, null, null, null))));
        templates.add(new WorkflowTemplateView("approval-publish", "审批后发布",
                "Agent 生成发布稿，经人工审批（或签）后由后续 Agent 整理最终发布稿（需选择 Agent，可选审批人）",
                List.of(
                        new StepInput("生成发布稿", TYPE_AGENT, null, "根据以下输入撰写发布稿：{{input}}", null, null,
                                null, null, null, null, null, null, null, null, null, null),
                        new StepInput("人工审批", TYPE_APPROVAL, null, "", null, null, null, APPROVAL_ANY, List.of(),
                                null, null, null, null, null, null, null),
                        new StepInput("发布整理", TYPE_AGENT, null, "基于已审批内容整理最终发布稿：{{previous}}", null,
                                null, null, null, null, null, null, null, null, null, null, null))));
        templates.add(new WorkflowTemplateView("subflow-example", "子流程示例",
                "先预处理输入，再调用另一个工作流作为子流程并汇总其结果（需选择子流程工作流与 Agent）",
                List.of(
                        new StepInput("预处理", TYPE_AGENT, null, "整理输入要点：{{input}}", null, null, null, null,
                                null, null, null, null, null, null, null, null),
                        new StepInput("执行子流程", TYPE_SUBFLOW, null, "", null, null, null, null, null, null, null,
                                null, null, null, null, "{{previous}}"),
                        new StepInput("汇总结果", TYPE_AGENT, null, "基于子流程结果汇总：{{previous}}", null, null, null,
                                null, null, null, null, null, null, null, null, null))));
        return List.copyOf(templates);
    }

    @Override
    public PageResult<WorkflowVersionView> listVersions(long workspaceId, long workflowId, PageQuery query) {
        requireDefinition(workspaceId, workflowId);
        List<WorkflowVersionView> items = versionMapper.list(workspaceId, workflowId, query.offset(), query.size())
                .stream().map(this::toVersionView).toList();
        return PageResult.of(items, versionMapper.count(workspaceId, workflowId), query);
    }

    @Override
    @Transactional
    public WorkflowView rollbackWorkflow(long workspaceId, long id, int versionNo) {
        WorkflowDefinitionRow row = requireDefinition(workspaceId, id);
        WorkflowVersionRow version = versionMapper.find(workspaceId, id, versionNo)
                .orElseThrow(() -> new NotFoundException("工作流版本不存在：" + versionNo));
        WorkflowView before = toView(row);
        row.name = version.name;
        row.description = version.description;
        row.stepsJson = version.stepsJson;
        row.enabled = version.enabled == null || version.enabled;
        row.updatedAt = Instant.now();
        definitionMapper.update(row);
        saveVersion(row, row.createdBy == null ? 0L : row.createdBy);
        WorkflowView after = toView(row);
        AuditChanges.record("workflow", snapshot(before), snapshot(after));
        return after;
    }

    @Override
    public DryRunView dryRun(long workspaceId, long id, String input) {
        WorkflowDefinitionRow definition = requireDefinition(workspaceId, id);
        String text = input == null ? "" : input.trim();
        if (text.isEmpty()) {
            throw new IllegalArgumentException("运行输入不能为空");
        }
        if (text.length() > MAX_INPUT_CHARS) {
            throw new IllegalArgumentException("运行输入过长（最多 " + MAX_INPUT_CHARS + " 字符）");
        }
        List<StepView> steps = parseSteps(definition.stepsJson);
        List<DryRunStepView> out = new ArrayList<>();
        for (StepView step : steps) {
            if (TYPE_AGENT.equals(step.type())) {
                String agentName = "";
                String note = "试运行：仅渲染提示词，不创建会话、不调用模型";
                if (step.agentProfileId() != null) {
                    try {
                        AgentProfileApi.AgentProfileView agent = agentProfileApi.get(workspaceId, step.agentProfileId());
                        if (agent != null) {
                            agentName = agent.name() == null ? "" : agent.name();
                            if (!agent.enabled()) {
                                note = "Agent 已停用：" + step.agentProfileId();
                            }
                        }
                    } catch (RuntimeException e) {
                        note = "Agent 不存在：" + step.agentProfileId();
                    }
                }
                Map<String, String> context = new java.util.HashMap<>();
                context.put("date", java.time.LocalDate.now().toString());
                context.put("datetime", Utils.nowDateTimeText());
                context.put("input", text);
                context.put("previous", "");
                context.put("agent_name", agentName);
                String rendered = promptTemplateApi.renderText(workspaceId, step.prompt(), Map.of(), context);
                String prompt = renderPrompt(rendered, text, "");
                out.add(new DryRunStepView(step.index(), step.name(), step.type(), prompt, null, note));
            } else if (TYPE_A2A.equals(step.type())) {
                Map<String, String> context = new java.util.HashMap<>();
                context.put("date", java.time.LocalDate.now().toString());
                context.put("datetime", Utils.nowDateTimeText());
                context.put("input", text);
                context.put("previous", "");
                context.put("agent_name", "");
                String rendered = promptTemplateApi.renderText(workspaceId,
                        step.prompt() == null ? "" : step.prompt(), Map.of(), context);
                String prompt = renderPrompt(rendered, text, "");
                int timeout = step.timeoutSeconds() == null ? DEFAULT_STEP_TIMEOUT_SECONDS : step.timeoutSeconds();
                String note = "A2A Agent：调用远程 A2A Agent #" + step.remoteAgentId() + "，轮询任务至终态，超时 "
                        + timeout + " 秒；试运行不调用远程服务";
                out.add(new DryRunStepView(step.index(), step.name(), step.type(), prompt, null, note));
            } else if (TYPE_APPROVAL.equals(step.type())) {
                String mode = step.approvalMode() == null ? APPROVAL_ANY : step.approvalMode();
                StringBuilder note = new StringBuilder("审批模式 ").append(mode);
                if (step.approverUserIds() != null && !step.approverUserIds().isEmpty()) {
                    note.append("，审批人 ").append(step.approverUserIds());
                } else {
                    note.append("，未指定审批人（仅 ADMIN 可审批）");
                }
                if (step.timeoutMinutes() != null) {
                    note.append("，超时 ").append(step.timeoutMinutes()).append(" 分钟自动拒绝");
                }
                if (step.escalateBeforeMinutes() != null) {
                    note.append("，超时前 ").append(step.escalateBeforeMinutes()).append(" 分钟提醒");
                    if (step.escalateUserIds() != null && !step.escalateUserIds().isEmpty()) {
                        note.append("升级对象 ").append(step.escalateUserIds());
                    }
                }
                note.append(step.notifyOnCreate() != null && !step.notifyOnCreate()
                        ? "，不推送待审批通知" : "，推送待审批通知");
                if (step.notifyChannel() != null && !step.notifyChannel().isBlank()) {
                    note.append("（渠道 ").append(step.notifyChannel()).append("）");
                }
                out.add(new DryRunStepView(step.index(), step.name(), step.type(), null, null, note.toString()));
            } else if (TYPE_PARALLEL.equals(step.type())) {
                List<String> lines = new ArrayList<>();
                List<ParallelSubStep> subSteps = step.subSteps() == null ? List.of() : step.subSteps();
                for (ParallelSubStep sub : subSteps) {
                    String agentName = "";
                    if (sub.agentProfileId() != null) {
                        try {
                            AgentProfileApi.AgentProfileView agent = agentProfileApi.get(workspaceId,
                                    sub.agentProfileId());
                            if (agent != null) {
                                agentName = agent.name() == null ? "" : agent.name();
                            }
                        } catch (RuntimeException ignored) {
                            agentName = "Agent #" + sub.agentProfileId();
                        }
                    }
                    Map<String, String> ctx = new java.util.HashMap<>();
                    ctx.put("date", java.time.LocalDate.now().toString());
                    ctx.put("datetime", Utils.nowDateTimeText());
                    ctx.put("input", text);
                    ctx.put("previous", "");
                    ctx.put("agent_name", agentName);
                    String rendered = promptTemplateApi.renderText(workspaceId, sub.prompt() == null ? "" : sub.prompt(),
                            Map.of(), ctx);
                    lines.add("[" + sub.name() + "] " + renderPrompt(rendered, text, "")
                            + (sub.agentProfileId() == null ? "（待选择 Agent）" : ""));
                }
                String onError = step.onError() == null ? ON_ERROR_FAIL : step.onError();
                out.add(new DryRunStepView(step.index(), step.name(), step.type(), String.join("\n", lines), null,
                        "试运行：并行 " + subSteps.size() + " 个子步骤（失败策略 " + onError
                                + "），仅渲染提示词，不创建会话、不调用模型"));
            } else if (TYPE_SUBFLOW.equals(step.type())) {
                String template = step.inputTemplate() == null ? "" : step.inputTemplate();
                Map<String, String> ctx = new java.util.HashMap<>();
                ctx.put("date", java.time.LocalDate.now().toString());
                ctx.put("datetime", Utils.nowDateTimeText());
                ctx.put("input", text);
                ctx.put("previous", "");
                String rendered = promptTemplateApi.renderText(workspaceId, template, Map.of(), ctx);
                String childInput = renderPrompt(rendered, text, "");
                String note = "子流程：调用工作流 #" + step.subWorkflowId() + "，等待子运行完成，超时 "
                        + (step.timeoutSeconds() == null ? DEFAULT_STEP_TIMEOUT_SECONDS : step.timeoutSeconds())
                        + " 秒；试运行不创建子运行";
                out.add(new DryRunStepView(step.index(), step.name(), step.type(), childInput, null, note));
            } else {
                out.add(new DryRunStepView(step.index(), step.name(), step.type(), null, step.condition(),
                        "条件步骤在运行时按前序步骤输出求值，试运行不判定分支"));
            }
        }
        return new DryRunView(definition.id, definition.name, text, out);
    }

    @Override
    public void deleteWorkflow(long workspaceId, long id) {
        WorkflowDefinitionRow row = requireDefinition(workspaceId, id);
        definitionMapper.delete(id, workspaceId);
        versionMapper.deleteByWorkflow(workspaceId, id);
        AuditChanges.record("workflow", snapshot(toView(row)), null);
    }

    private void saveVersion(WorkflowDefinitionRow row, long actorId) {
        Integer max = versionMapper.maxVersionNo(row.workspaceId, row.id);
        WorkflowVersionRow version = new WorkflowVersionRow();
        version.workspaceId = row.workspaceId;
        version.workflowId = row.id;
        version.versionNo = (max == null ? 0 : max) + 1;
        version.name = row.name;
        version.description = row.description;
        version.stepsJson = row.stepsJson;
        version.enabled = row.enabled == null || row.enabled;
        version.createdBy = actorId;
        version.createdAt = Instant.now();
        versionMapper.insert(version);
    }

    private WorkflowVersionView toVersionView(WorkflowVersionRow row) {
        return new WorkflowVersionView(row.versionNo, row.name, row.description == null ? "" : row.description,
                parseSteps(row.stepsJson), Boolean.TRUE.equals(row.enabled),
                row.createdBy == null ? 0L : row.createdBy, row.createdAt);
    }

    // ---------- 运行 ----------

    @Override
    @Transactional
    public WorkflowRunView startRun(long workspaceId, long userId, long workflowId, String input,
            Long sourceSessionId) {
        WorkflowDefinitionRow definition = requireDefinition(workspaceId, workflowId);
        if (!Boolean.TRUE.equals(definition.enabled)) {
            throw new IllegalArgumentException("工作流已停用");
        }
        String text = input == null ? "" : input.trim();
        if (text.isEmpty()) {
            throw new IllegalArgumentException("运行输入不能为空");
        }
        if (text.length() > MAX_INPUT_CHARS) {
            throw new IllegalArgumentException("运行输入过长（最多 " + MAX_INPUT_CHARS + " 字符）");
        }
        List<StepView> steps = parseSteps(definition.stepsJson);
        if (steps.isEmpty()) {
            throw new IllegalArgumentException("工作流没有步骤");
        }
        if (sourceSessionId != null) {
            chatApi.requireSessionAccess(workspaceId, userId, sourceSessionId,
                    io.github.xiaou61.plugento.kernel.api.chat.SessionRole.EDITOR);
        }
        WorkflowRunRow run = createRunRecord(workspaceId, userId, definition, steps, text, sourceSessionId, null);
        submitAfterCommit(workspaceId, run.id);
        return toRunView(run, stepMapper.listByRun(run.id));
    }

    /** 创建运行与步骤快照（供 startRun 与子流程子运行复用；不负责提交执行线程）。 */
    private WorkflowRunRow createRunRecord(long workspaceId, long userId, WorkflowDefinitionRow definition,
            List<StepView> steps, String text, Long sourceSessionId, Long parentRunId) {
        Instant now = Instant.now();
        WorkflowRunRow run = new WorkflowRunRow();
        run.workspaceId = workspaceId;
        run.workflowId = definition.id;
        run.workflowName = definition.name;
        run.triggeredBy = userId;
        run.sourceSessionId = sourceSessionId;
        run.parentRunId = parentRunId;
        run.inputText = text;
        run.status = "PENDING";
        run.currentStepIndex = 0;
        run.createdAt = now;
        run.updatedAt = now;
        runMapper.insert(run);
        for (StepView step : steps) {
            WorkflowRunStepRow row = new WorkflowRunStepRow();
            row.runId = run.id;
            row.stepIndex = step.index();
            row.stepName = step.name();
            row.stepType = step.type();
            row.agentProfileId = step.agentProfileId();
            row.promptText = step.prompt();
            row.conditionText = step.condition();
            row.trueStep = step.trueStep();
            row.falseStep = step.falseStep();
            row.status = "PENDING";
            row.timeoutSeconds = step.timeoutSeconds();
            row.maxRetries = step.maxRetries();
            if (TYPE_APPROVAL.equals(step.type())) {
                row.approvalJson = initialApprovalJson(step);
            }
            if (TYPE_PARALLEL.equals(step.type())) {
                row.subStepsJson = initialSubStepsJson(step);
            }
            if (TYPE_SUBFLOW.equals(step.type())) {
                row.subWorkflowId = step.subWorkflowId();
                row.inputTemplate = step.inputTemplate();
            }
            if (TYPE_A2A.equals(step.type())) {
                row.remoteAgentId = step.remoteAgentId();
            }
            stepMapper.insert(row);
        }
        return run;
    }

    @Override
    public PageResult<WorkflowRunView> listRuns(long workspaceId, Long workflowId, PageQuery query) {
        List<WorkflowRunRow> rows = workflowId == null
                ? runMapper.list(workspaceId, query.offset(), query.size())
                : runMapper.listByWorkflow(workspaceId, workflowId, query.offset(), query.size());
        long total = workflowId == null
                ? runMapper.count(workspaceId)
                : runMapper.countByWorkflow(workspaceId, workflowId);
        Map<Long, List<WorkflowRunStepRow>> stepsByRun = new LinkedHashMap<>();
        if (!rows.isEmpty()) {
            List<Long> runIds = rows.stream().map(row -> row.id).filter(java.util.Objects::nonNull).toList();
            for (WorkflowRunStepRow step : stepMapper.listByRunIds(runIds)) {
                stepsByRun.computeIfAbsent(step.runId, ignored -> new ArrayList<>()).add(step);
            }
        }
        List<WorkflowRunView> items = rows.stream()
                .map(row -> toRunView(row, stepsByRun.getOrDefault(row.id, List.of())))
                .toList();
        return PageResult.of(items, total, query);
    }

    @Override
    public WorkflowRunView getRun(long workspaceId, long runId) {
        WorkflowRunRow run = requireRun(workspaceId, runId);
        return toRunView(run, stepMapper.listByRun(runId));
    }

    @Override
    @Transactional
    public WorkflowRunView decideStep(long workspaceId, long userId, long runId, int stepIndex, boolean approve,
            String comment) {
        String cleanedComment = normalizeComment(comment);
        WorkflowRunRow run = requireRun(workspaceId, runId);
        if (!"WAITING_APPROVAL".equals(run.status) || run.currentStepIndex == null || run.currentStepIndex != stepIndex) {
            throw new IllegalArgumentException("当前没有等待审批的步骤");
        }
        WorkflowRunStepRow step = stepMapper.find(runId, stepIndex)
                .orElseThrow(() -> new NotFoundException("工作流步骤不存在"));
        if (!TYPE_APPROVAL.equals(step.stepType) || !"WAITING_APPROVAL".equals(step.status)) {
            throw new IllegalArgumentException("该步骤不是等待审批的审批节点");
        }
        ApprovalState state = parseApproval(step);
        AccountApi.MemberDetail actor = actor(workspaceId, userId);
        ensureApprover(state, actor, userId);
        if (state.safeApproved().contains(userId)) {
            throw new IllegalArgumentException("你已审批过该步骤，等待其他审批人审批");
        }
        Instant now = Instant.now();
        String expectedJson = step.approvalJson;
        boolean pass;
        if (approve) {
            state.safeApproved().add(userId);
            state.addRecord(userId, "APPROVE", null, cleanedComment, now.toString());
            pass = !state.isAllMode() || state.safeApproved().containsAll(state.safePending());
        } else {
            state.addRecord(userId, "REJECT", null, cleanedComment, now.toString());
            pass = false;
        }
        step.approvalJson = Utils.stringify(state);
        if (pass) {
            step.status = "COMPLETED";
            step.finishedAt = now;
            step.errorMessage = null;
            if (stepMapper.updateApprovalIfUnchanged(step, "WAITING_APPROVAL", expectedJson) == 0) {
                throw new IllegalArgumentException("审批状态已变化，请刷新后重试");
            }
            // 先对步骤做条件更新，再迁移运行状态；任一步失败都会随事务回滚，保证只有一个请求生效。
            if (runMapper.transition(runId, "WAITING_APPROVAL", "RUNNING", stepIndex + 1, null, now, null) == 0) {
                throw new IllegalArgumentException("当前没有等待审批的步骤");
            }
            AuditChanges.record("workflow-run", Map.of("status", "WAITING_APPROVAL", "stepIndex", stepIndex),
                    stepAuditAfter("RUNNING", stepIndex, approve, cleanedComment, state));
            submitAfterCommit(workspaceId, runId);
        } else if (approve) {
            // 会签部分通过：保持 WAITING_APPROVAL，等待其余指定审批人。
            if (stepMapper.updateApprovalIfUnchanged(step, "WAITING_APPROVAL", expectedJson) == 0) {
                throw new IllegalArgumentException("审批状态已变化，请刷新后重试");
            }
            AuditChanges.record("workflow-run", Map.of("status", "WAITING_APPROVAL", "stepIndex", stepIndex),
                    stepAuditAfter("WAITING_APPROVAL", stepIndex, true, cleanedComment, state));
        } else {
            String runError = Utils.truncate("审批被拒绝：" + step.stepName
                    + (cleanedComment == null ? "" : "：" + cleanedComment), 900);
            step.status = "REJECTED";
            step.errorMessage = Utils.truncate(
                    cleanedComment == null ? "审批被拒绝" : "审批被拒绝：" + cleanedComment, 900);
            step.finishedAt = now;
            if (stepMapper.updateApprovalIfUnchanged(step, "WAITING_APPROVAL", expectedJson) == 0) {
                throw new IllegalArgumentException("审批状态已变化，请刷新后重试");
            }
            if (runMapper.transition(runId, "WAITING_APPROVAL", "FAILED", stepIndex, runError, now, now) == 0) {
                throw new IllegalArgumentException("当前没有等待审批的步骤");
            }
            AuditChanges.record("workflow-run", Map.of("status", "WAITING_APPROVAL", "stepIndex", stepIndex),
                    stepAuditAfter("FAILED", stepIndex, false, cleanedComment, state));
        }
        return getRun(workspaceId, runId);
    }

    @Override
    @Transactional
    public WorkflowRunView transferStep(long workspaceId, long userId, long runId, int stepIndex, long toUserId,
            String comment) {
        String cleanedComment = normalizeComment(comment);
        if (toUserId <= 0) {
            throw new IllegalArgumentException("toUserId 不合法");
        }
        WorkflowRunRow run = requireRun(workspaceId, runId);
        if (!"WAITING_APPROVAL".equals(run.status) || run.currentStepIndex == null || run.currentStepIndex != stepIndex) {
            throw new IllegalArgumentException("当前没有等待审批的步骤");
        }
        WorkflowRunStepRow step = stepMapper.find(runId, stepIndex)
                .orElseThrow(() -> new NotFoundException("工作流步骤不存在"));
        if (!TYPE_APPROVAL.equals(step.stepType) || !"WAITING_APPROVAL".equals(step.status)) {
            throw new IllegalArgumentException("该步骤不是等待审批的审批节点");
        }
        ApprovalState state = parseApproval(step);
        AccountApi.MemberDetail actor = actor(workspaceId, userId);
        ensureApprover(state, actor, userId);
        if (state.safeApproved().contains(userId)) {
            throw new IllegalArgumentException("已审批的成员不能转交");
        }
        if (toUserId == userId) {
            throw new IllegalArgumentException("不能转交给本人");
        }
        if (state.safePending().contains(toUserId)) {
            throw new IllegalArgumentException("目标用户已是该步骤审批人");
        }
        AccountApi.MemberDetail target;
        try {
            target = accountApi.getMemberDetail(workspaceId, toUserId);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("转交目标用户不存在：" + toUserId);
        }
        if (!"ACTIVE".equalsIgnoreCase(target.status())) {
            throw new IllegalArgumentException("转交目标用户已停用：" + toUserId);
        }
        List<Long> before = List.copyOf(state.safePending());
        if (before.isEmpty()) {
            // 未指定审批人（任意 ADMIN）时，转交后收敛为指定目标审批人。
            state.safePending().add(toUserId);
        } else {
            state.safePending().removeIf(id -> id.equals(userId));
            state.safePending().add(toUserId);
        }
        state.addRecord(userId, "TRANSFER", toUserId, cleanedComment, Instant.now().toString());
        String expectedJson = step.approvalJson;
        step.approvalJson = Utils.stringify(state);
        if (stepMapper.updateApprovalIfUnchanged(step, "WAITING_APPROVAL", expectedJson) == 0) {
            throw new IllegalArgumentException("审批状态已变化，请刷新后重试");
        }
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("status", "WAITING_APPROVAL");
        after.put("stepIndex", stepIndex);
        after.put("pendingApproverUserIds", state.safePending());
        after.put("transferredFrom", userId);
        after.put("transferredTo", toUserId);
        AuditChanges.record("workflow-run", Map.of("status", "WAITING_APPROVAL", "stepIndex", stepIndex,
                "pendingApproverUserIds", before), after);
        final WorkflowRunRow transferRun = run;
        final WorkflowRunStepRow transferStep = step;
        final ApprovalState transferredState = state;
        if (transferredState.notifyOnCreate == null || transferredState.notifyOnCreate) {
            runAfterCommit(() -> {
                try {
                    approvalNotifier.notifyTransfer(transferRun.workspaceId, transferRun.id, transferRun.workflowName,
                            transferStep.stepName, toUserId, userId, transferredState.notifyChannel);
                } catch (RuntimeException e) {
                    log.warn("审批转交通知失败（run={}）：{}", transferRun.id, e.getMessage());
                }
            });
        }
        return getRun(workspaceId, runId);
    }

    @Override
    public PageResult<WorkflowRunView> listPendingApprovals(long workspaceId, long userId, PageQuery query) {
        AccountApi.MemberDetail actor;
        try {
            actor = accountApi.getMemberDetail(workspaceId, userId);
        } catch (RuntimeException e) {
            return PageResult.of(List.of(), 0, query);
        }
        boolean admin = "ADMIN".equalsIgnoreCase(actor.role());
        List<WorkflowRunView> pending = new ArrayList<>();
        for (WorkflowRunRow run : runMapper.listByStatus(workspaceId, "WAITING_APPROVAL")) {
            if (run.currentStepIndex == null) {
                continue;
            }
            WorkflowRunStepRow step = stepMapper.find(run.id, run.currentStepIndex).orElse(null);
            if (step == null || !TYPE_APPROVAL.equals(step.stepType)) {
                continue;
            }
            ApprovalState state = parseApproval(step);
            List<Long> waiting = state.safePending();
            boolean mine = waiting.isEmpty() ? admin
                    : waiting.contains(userId) && !state.safeApproved().contains(userId);
            if (mine) {
                pending.add(toRunView(run, stepMapper.listByRun(run.id)));
            }
        }
        return PageResult.slice(pending, query);
    }

    /**
     * 审批超时自动拒绝（ADR-0074）与超时升级（ADR-0086）：对 WAITING_APPROVAL 且当前审批步骤配置 timeoutMinutes 的运行，
     * 进入升级窗口时先向升级对象/审批人/管理员推送提醒（记录 ESCALATE 与审计），
     * 超过 startedAt + timeoutMinutes 仍未决时置 FAILED / 步骤 REJECTED 并记录 TIMEOUT_REJECT、审计与超时通知。
     * 返回本轮超时拒绝条数。
     */
    public int expireOverdueApprovals() {
        int expired = 0;
        Instant now = Instant.now();
        for (WorkflowRunRow run : runMapper.listAllByStatus("WAITING_APPROVAL")) {
            if (run.currentStepIndex == null) {
                continue;
            }
            WorkflowRunStepRow step = stepMapper.find(run.id, run.currentStepIndex).orElse(null);
            if (step == null || !TYPE_APPROVAL.equals(step.stepType) || !"WAITING_APPROVAL".equals(step.status)) {
                continue;
            }
            ApprovalState state = parseApproval(step);
            if (state.timeoutMinutes == null || step.startedAt == null) {
                continue;
            }
            Instant deadline = step.startedAt.plusSeconds(state.timeoutMinutes * 60L);
            if (now.isBefore(deadline)) {
                maybeSendEscalationReminder(run, step, state, now, deadline);
                continue;
            }
            String error = Utils.truncate("审批超时自动拒绝：" + step.stepName, 900);
            if (runMapper.transition(run.id, "WAITING_APPROVAL", "FAILED", run.currentStepIndex, error, now, now) == 0) {
                continue;
            }
            String expectedJson = step.approvalJson;
            state.addRecord(0L, "TIMEOUT_REJECT", null, null, now.toString());
            step.status = "REJECTED";
            step.errorMessage = "审批超时自动拒绝";
            step.finishedAt = now;
            step.approvalJson = Utils.stringify(state);
            if (stepMapper.updateApprovalIfUnchanged(step, "WAITING_APPROVAL", expectedJson) == 0) {
                log.warn("审批超时更新步骤状态冲突（run={}, step={}）", run.id, run.currentStepIndex);
                continue;
            }
            recordApprovalSystemAudit(run, step, "workflow.run.timeout", "审批超时自动拒绝", state);
            try {
                approvalNotifier.notifyTimedOut(run.workspaceId, run.id, run.workflowName, step.stepName,
                        state.safeEscalate(), state.safePending(), state.notifyChannel);
            } catch (RuntimeException e) {
                log.warn("审批超时通知失败（run={}）：{}", run.id, e.getMessage());
            }
            expired++;
        }
        return expired;
    }

    private void maybeSendEscalationReminder(WorkflowRunRow run, WorkflowRunStepRow step, ApprovalState state,
            Instant now, Instant deadline) {
        if (state.escalateBeforeMinutes == null || state.escalateBeforeMinutes <= 0) {
            return;
        }
        if (Boolean.TRUE.equals(state.escalationReminded)) {
            return;
        }
        Instant remindAt = deadline.minusSeconds(state.escalateBeforeMinutes * 60L);
        if (now.isBefore(remindAt)) {
            return;
        }
        String expectedJson = step.approvalJson;
        state.escalationReminded = true;
        state.addRecord(0L, "ESCALATE", null, "超时前提醒", now.toString());
        step.approvalJson = Utils.stringify(state);
        if (stepMapper.updateApprovalIfUnchanged(step, "WAITING_APPROVAL", expectedJson) == 0) {
            log.warn("审批升级提醒更新步骤状态冲突（run={}, step={}）", run.id, run.currentStepIndex);
            return;
        }
        recordApprovalSystemAudit(run, step, "workflow.run.escalate", "审批超时前升级提醒", state);
        long remainingSeconds = Math.max(1, java.time.Duration.between(now, deadline).toSeconds());
        int remainingMinutes = (int) Math.max(1, (remainingSeconds + 59) / 60);
        try {
            approvalNotifier.notifyEscalationReminder(run.workspaceId, run.id, run.workflowName, step.stepName,
                    state.safeEscalate(), state.safePending(), state.notifyChannel, remainingMinutes);
        } catch (RuntimeException e) {
            log.warn("审批升级提醒发送失败（run={}）：{}", run.id, e.getMessage());
        }
    }

    private void recordApprovalSystemAudit(WorkflowRunRow run, WorkflowRunStepRow step, String action,
            String description, ApprovalState state) {
        try {
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("runId", run.id);
            detail.put("stepIndex", step.stepIndex);
            detail.put("workflowName", run.workflowName);
            detail.put("stepName", step.stepName);
            detail.put("records", state.safeRecords().size());
            auditLogApi.record(new AuditLogApi.AuditLogEntry(run.workspaceId, 0L, "system", "系统", "SYSTEM", action,
                    description, "POST", "/api/v1/workflow-approvals/{runId}/steps/{stepIndex}/decision",
                    "workflow-run", String.valueOf(run.id), 200, true, null, null, Utils.stringify(detail),
                    null, null));
        } catch (RuntimeException e) {
            log.debug("记录审批超时审计失败：{}", e.getMessage());
        }
    }

    @Override
    @Transactional
    public WorkflowRunView cancelRun(long workspaceId, long userId, long runId) {
        WorkflowRunRow run = requireRun(workspaceId, runId);
        if (!List.of("PENDING", "RUNNING", "WAITING_APPROVAL").contains(run.status)) {
            throw new IllegalArgumentException("工作流运行已结束，无法取消");
        }
        List<Long> chatChildIds = new ArrayList<>();
        List<Long> workflowChildIds = new ArrayList<>();
        if (!cancelRunInternal(run, "已取消", chatChildIds, workflowChildIds)) {
            throw new IllegalArgumentException("工作流运行已结束，无法取消");
        }
        AuditChanges.record("workflow-run", Map.of("status", run.status), Map.of("status", "CANCELLED"));
        if (!chatChildIds.isEmpty() || !workflowChildIds.isEmpty()) {
            runAfterCommit(() -> {
                for (Long childRunId : chatChildIds) {
                    cancelChildQuietly(run, childRunId);
                }
                for (Long childWorkflowRunId : workflowChildIds) {
                    cancelWorkflowChildQuietly(run.workspaceId, childWorkflowRunId);
                }
            });
        }
        return getRun(workspaceId, runId);
    }

    /**
     * 取消未终态运行的内部实现：条件迁移运行状态、收敛当前步骤（并行步骤标记未完成子步骤 CANCELLED 并收集其子会话运行、
     * 子流程步骤收集子工作流运行），返回是否取消成功；子运行取消由调用方在事务提交后执行。
     */
    private boolean cancelRunInternal(WorkflowRunRow run, String errorMessage, List<Long> chatChildIds,
            List<Long> workflowChildIds) {
        Instant now = Instant.now();
        int index = run.currentStepIndex == null ? 0 : run.currentStepIndex;
        if (runMapper.cancelActive(run.id, "CANCELLED", index, errorMessage, now, now) == 0) {
            return false;
        }
        List<WorkflowRunStepRow> steps = stepMapper.listByRun(run.id);
        WorkflowRunStepRow step = steps.stream().filter(s -> s.stepIndex != null && s.stepIndex == index)
                .findFirst().orElse(null);
        if (step != null) {
            String stepStatus = step.status;
            if (List.of("PENDING", "RUNNING", "WAITING_APPROVAL").contains(stepStatus)) {
                if ("RUNNING".equals(stepStatus) && TYPE_PARALLEL.equals(step.stepType)) {
                    ParallelState state = parseParallelState(step.subStepsJson);
                    for (ParallelState.SubStep item : state.safeItems()) {
                        if (!List.of("COMPLETED", "FAILED", "CANCELLED").contains(item.status)) {
                            if (item.childRunId != null) {
                                chatChildIds.add(item.childRunId);
                            }
                            item.status = "CANCELLED";
                            item.errorMessage = errorMessage;
                            item.finishedAt = now.toString();
                        }
                    }
                    step.subStepsJson = Utils.stringify(state);
                } else if ("RUNNING".equals(stepStatus) && TYPE_SUBFLOW.equals(step.stepType)) {
                    if (step.childRunId != null) {
                        workflowChildIds.add(step.childRunId);
                    }
                } else if ("RUNNING".equals(stepStatus) && step.childRunId != null) {
                    chatChildIds.add(step.childRunId);
                }
                step.status = "CANCELLED";
                step.finishedAt = now;
                stepMapper.updateIfStatus(step, stepStatus);
            }
        }
        return true;
    }

    /** 取消子流程运行（连同其当前步骤的子运行），忽略不存在/已终态等异常。 */
    private void cancelWorkflowChildQuietly(long workspaceId, long childWorkflowRunId) {
        try {
            WorkflowRunRow child = runMapper.find(childWorkflowRunId, workspaceId).orElse(null);
            if (child == null || !List.of("PENDING", "RUNNING", "WAITING_APPROVAL").contains(child.status)) {
                return;
            }
            List<Long> chatIds = new ArrayList<>();
            List<Long> workflowIds = new ArrayList<>();
            cancelRunInternal(child, "父运行已取消或超时", chatIds, workflowIds);
            for (Long chatId : chatIds) {
                cancelChildQuietly(child, chatId);
            }
            for (Long nestedId : workflowIds) {
                cancelWorkflowChildQuietly(workspaceId, nestedId);
            }
        } catch (RuntimeException e) {
            log.warn("取消子流程运行失败（run={}）：{}", childWorkflowRunId, e.getMessage());
        }
    }

    private void submit(long workspaceId, long runId) {
        try {
            executor.submit(() -> executeSafely(workspaceId, runId));
        } catch (RejectedExecutionException e) {
            log.warn("工作流运行提交失败（run={}）：{}", runId, e.getMessage());
            runMapper.find(runId, workspaceId).ifPresent(run -> {
                if ("PENDING".equals(run.status) || "RUNNING".equals(run.status)) {
                    Instant now = Instant.now();
                    runMapper.transition(runId, run.status, "FAILED",
                            run.currentStepIndex == null ? 0 : run.currentStepIndex, "工作流执行器已关闭", now, now);
                }
            });
        }
    }

    /** 事务提交后再启动执行线程，避免线程读到未提交的旧状态；无事务时直接提交。 */
    private void submitAfterCommit(long workspaceId, long runId) {
        runAfterCommit(() -> submit(workspaceId, runId));
    }

    private static void runAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    private void executeSafely(long workspaceId, long runId) {
        try {
            execute(workspaceId, runId);
        } catch (RuntimeException e) {
            log.warn("工作流运行失败（run={}）：{}", runId, e.getMessage());
            WorkflowRunRow current = runMapper.find(runId, workspaceId).orElse(null);
            if (current == null) {
                return;
            }
            String message = Utils.truncate(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(), 900);
            Instant now = Instant.now();
            if (!List.of("PENDING", "RUNNING", "WAITING_APPROVAL").contains(current.status)) {
                // 已取消或已终态的运行不再被异常处理覆盖为 FAILED。
                return;
            }
            if (current.currentStepIndex != null) {
                stepMapper.find(runId, current.currentStepIndex).ifPresent(step -> {
                    if ("RUNNING".equals(step.status)) {
                        step.status = "FAILED";
                        step.errorMessage = message;
                        step.finishedAt = now;
                        stepMapper.updateIfStatus(step, "RUNNING");
                    }
                });
            }
            runMapper.transition(runId, current.status, "FAILED",
                    current.currentStepIndex == null ? 0 : current.currentStepIndex, message, now, now);
        }
    }

    private void execute(long workspaceId, long runId) {
        while (true) {
            WorkflowRunRow run = runMapper.find(runId, workspaceId).orElse(null);
            if (run == null) {
                return;
            }
            if (!"PENDING".equals(run.status) && !"RUNNING".equals(run.status)) {
                return;
            }
            List<WorkflowRunStepRow> steps = stepMapper.listByRun(runId);
            int index = run.currentStepIndex == null ? 0 : run.currentStepIndex;
            if (index >= steps.size()) {
                Instant now = Instant.now();
                runMapper.transition(runId, run.status, "COMPLETED", steps.size(), null, now, now);
                return;
            }
            WorkflowRunStepRow step = steps.get(index);
            if (TYPE_CONDITION.equals(step.stepType)) {
                executeConditionStep(run, step, steps);
                continue;
            }
            if (TYPE_APPROVAL.equals(step.stepType)) {
                Instant now = Instant.now();
                java.util.concurrent.atomic.AtomicBoolean entered = new java.util.concurrent.atomic.AtomicBoolean(false);
                // 运行状态与审批步骤状态在同一事务提交：轮询不会读到 WAITING_APPROVAL 但步骤仍 PENDING / startedAt 为空
                transactionTemplate.executeWithoutResult(status -> {
                    if (runMapper.transition(runId, run.status, "WAITING_APPROVAL", index, null, now, null) == 0) {
                        return;
                    }
                    step.status = "WAITING_APPROVAL";
                    step.startedAt = now;
                    if (stepMapper.updateIfStatus(step, "PENDING") > 0) {
                        entered.set(true);
                    }
                });
                if (entered.get()) {
                    ApprovalState state = parseApproval(step);
                    if (state.notifyOnCreate == null || state.notifyOnCreate) {
                        try {
                            approvalNotifier.notifyApprovalPending(workspaceId, runId, run.workflowName,
                                    step.stepName, state.safePending(), state.notifyChannel);
                        } catch (RuntimeException e) {
                            log.warn("审批待办通知失败（run={}）：{}", runId, e.getMessage());
                        }
                    }
                }
                return;
            }
            if (TYPE_PARALLEL.equals(step.stepType)) {
                executeParallelStep(run, step, steps);
                continue;
            }
            if (TYPE_SUBFLOW.equals(step.stepType)) {
                executeSubflowStep(run, step, steps);
                continue;
            }
            if (TYPE_A2A.equals(step.stepType)) {
                executeA2aStep(run, step, steps);
                continue;
            }
            executeAgentStep(run, step, steps);
        }
    }

    private void executeConditionStep(WorkflowRunRow run, WorkflowRunStepRow step, List<WorkflowRunStepRow> steps) {
        Instant now = Instant.now();
        if (runMapper.transition(run.id, run.status, "RUNNING", step.stepIndex, null, now, null) == 0) {
            return;
        }
        step.status = "RUNNING";
        step.startedAt = now;
        step.errorMessage = null;
        if (stepMapper.updateIfStatus(step, "PENDING") == 0) {
            return;
        }
        boolean matched = evaluateCondition(step.conditionText, run.inputText, previousOutput(steps, step.stepIndex));
        int target = matched
                ? (step.trueStep != null ? step.trueStep : step.stepIndex + 1)
                : (step.falseStep != null ? step.falseStep : step.stepIndex + 1);
        if (target > steps.size()) {
            target = steps.size();
        }
        if (target <= step.stepIndex) {
            throw new IllegalStateException("条件分支目标必须大于当前步骤：" + step.stepIndex);
        }
        step.status = "COMPLETED";
        step.outputText = "条件" + (matched ? "成立" : "不成立") + " → "
                + (target >= steps.size() ? "结束" : "步骤 " + (target + 1));
        step.finishedAt = Instant.now();
        if (stepMapper.updateIfStatus(step, "RUNNING") == 0) {
            return;
        }
        // 被条件分支跳过的中间步骤标记为 CANCELLED，避免运行详情停留在 PENDING。
        Instant skippedAt = Instant.now();
        for (int i = step.stepIndex + 1; i < target; i++) {
            stepMapper.find(run.id, i).ifPresent(skipped -> {
                if ("PENDING".equals(skipped.status)) {
                    skipped.status = "CANCELLED";
                    skipped.errorMessage = "条件分支跳过";
                    skipped.finishedAt = skippedAt;
                    stepMapper.updateIfStatus(skipped, "PENDING");
                }
            });
        }
        runMapper.transition(run.id, "RUNNING", "RUNNING", target, null, Instant.now(), null);
    }

    private void executeAgentStep(WorkflowRunRow run, WorkflowRunStepRow step, List<WorkflowRunStepRow> steps) {
        Instant now = Instant.now();
        if (runMapper.transition(run.id, run.status, "RUNNING", step.stepIndex, null, now, null) == 0) {
            // 已取消或状态已变：不再启动这一步。
            return;
        }
        step.status = "RUNNING";
        step.startedAt = now;
        step.errorMessage = null;
        if (stepMapper.updateIfStatus(step, "PENDING") == 0) {
            return;
        }

        Long agentId = step.agentProfileId;
        if (agentId == null) {
            throw new IllegalStateException("Agent 步骤缺少 agentProfileId");
        }
        AgentProfileApi.AgentProfileView agent = agentProfileApi.get(run.workspaceId, agentId);
        if (agent == null || !agent.enabled()) {
            throw new IllegalStateException("Agent 不存在或已停用：" + agentId);
        }
        String previousOutput = previousOutput(steps, step.stepIndex);
        Map<String, String> promptContext = new java.util.HashMap<>();
        promptContext.put("date", java.time.LocalDate.now().toString());
        promptContext.put("datetime", Utils.nowDateTimeText());
        promptContext.put("input", run.inputText == null ? "" : run.inputText);
        promptContext.put("previous", previousOutput == null ? "" : previousOutput);
        promptContext.put("agent_name", agent.name() == null ? "" : agent.name());
        String renderedStepPrompt = promptTemplateApi.renderText(run.workspaceId, step.promptText, Map.of(),
                promptContext);
        String prompt = renderPrompt(renderedStepPrompt, run.inputText, previousOutput);
        String sessionTitle = Utils.truncate("工作流「" + run.workflowName + "」· " + step.stepName, 200);
        int timeoutSeconds = step.timeoutSeconds == null ? DEFAULT_STEP_TIMEOUT_SECONDS : step.timeoutSeconds;
        int maxRetries = step.maxRetries == null ? 0 : step.maxRetries;
        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            WorkflowRunRow before = runMapper.find(run.id, run.workspaceId).orElse(null);
            if (before == null || !"RUNNING".equals(before.status)) {
                return;
            }
            SessionView session = run.sourceSessionId != null
                    ? chatApi.createBranch(run.workspaceId, run.triggeredBy, run.sourceSessionId, null, sessionTitle,
                            null, agentId)
                    : chatApi.createSession(run.workspaceId, run.triggeredBy, sessionTitle, agentId);
            step.sessionId = session.id();
            step.childRunId = null;
            if (stepMapper.updateIfStatus(step, "RUNNING") == 0) {
                return;
            }
            RunView started = chatApi.startRun(run.workspaceId, run.triggeredBy, session.id(), prompt, List.of(), null);
            step.childRunId = started.id();
            if (stepMapper.updateIfStatus(step, "RUNNING") == 0) {
                cancelChildQuietly(run, started.id());
                return;
            }
            long deadline = System.currentTimeMillis() + timeoutSeconds * 1000L;
            String failure = null;
            boolean retryable = false;
            boolean childCancelled = false;
            String output = null;
            while (true) {
                if (System.currentTimeMillis() > deadline) {
                    cancelChildQuietly(run, started.id());
                    failure = "子运行超时（" + timeoutSeconds + " 秒）";
                    retryable = true;
                    break;
                }
                sleepQuietly();
                WorkflowRunRow latest = runMapper.find(run.id, run.workspaceId).orElse(null);
                if (latest == null) {
                    cancelChildQuietly(run, started.id());
                    return;
                }
                if ("CANCELLED".equals(latest.status)) {
                    cancelChildQuietly(run, started.id());
                    step.status = "CANCELLED";
                    step.finishedAt = Instant.now();
                    stepMapper.updateIfStatus(step, "RUNNING");
                    return;
                }
                RunView current;
                try {
                    current = chatApi.getRun(run.workspaceId, run.triggeredBy, started.id());
                } catch (RuntimeException e) {
                    failure = "查询子运行失败：" + e.getMessage();
                    break;
                }
                String status = current.status();
                if ("COMPLETED".equals(status)) {
                    output = lastAssistantMessage(run, session.id(), started.id());
                    break;
                }
                if ("FAILED".equals(status)) {
                    failure = current.errorMessage() == null ? "子运行FAILED" : current.errorMessage();
                    retryable = true;
                    break;
                }
                if ("CANCELLED".equals(status)) {
                    childCancelled = true;
                    failure = current.errorMessage() == null ? "子运行CANCELLED" : current.errorMessage();
                    break;
                }
                // QUEUED / RUNNING / WAITING_CONFIRMATION：继续等待
            }
            if (failure == null) {
                step.status = "COMPLETED";
                step.outputText = output == null ? "" : output;
                step.errorMessage = null;
                step.finishedAt = Instant.now();
                if (stepMapper.updateIfStatus(step, "RUNNING") == 0) {
                    return;
                }
                // 若期间已被取消，transition 返回 0，CANCELLED 不会被覆盖。
                runMapper.transition(run.id, "RUNNING", "RUNNING", step.stepIndex + 1, null, Instant.now(), null);
                return;
            }
            if (childCancelled) {
                step.status = "CANCELLED";
                step.errorMessage = Utils.truncate(failure, 900);
                step.finishedAt = Instant.now();
                stepMapper.updateIfStatus(step, "RUNNING");
                runMapper.transition(run.id, "RUNNING", "CANCELLED", step.stepIndex, step.errorMessage,
                        Instant.now(), Instant.now());
                return;
            }
            if (retryable && attempt < maxRetries) {
                log.info("工作流 Agent 步骤失败，准备重试（run={}, step={}, attempt={}/{}）：{}", run.id,
                        step.stepIndex, attempt + 1, maxRetries, Utils.truncate(failure, 200));
                continue;
            }
            String message = attempt > 0 ? "重试 " + attempt + " 次后仍失败：" + failure : failure;
            step.status = "FAILED";
            step.errorMessage = Utils.truncate(message, 900);
            step.finishedAt = Instant.now();
            stepMapper.updateIfStatus(step, "RUNNING");
            runMapper.transition(run.id, "RUNNING", "FAILED", step.stepIndex, step.errorMessage,
                    Instant.now(), Instant.now());
            return;
        }
    }

    /** A2A Agent 步骤（ADR-0099）：调用已登记的远程 A2A Agent，轮询任务至终态；超时/取消时尽力取消远程任务。 */
    private void executeA2aStep(WorkflowRunRow run, WorkflowRunStepRow step, List<WorkflowRunStepRow> steps) {
        Instant now = Instant.now();
        if (runMapper.transition(run.id, run.status, "RUNNING", step.stepIndex, null, now, null) == 0) {
            return;
        }
        step.status = "RUNNING";
        step.startedAt = now;
        step.errorMessage = null;
        if (stepMapper.updateIfStatus(step, "PENDING") == 0) {
            return;
        }
        if (!settingsApi.isFeatureEnabled(run.workspaceId, "a2a")) {
            throw new IllegalStateException("A2A 模块未启用");
        }
        A2aClientApi a2aClient = a2aClientApiProvider.getIfAvailable();
        if (a2aClient == null) {
            throw new IllegalStateException("A2A 模块未启用");
        }
        Long remoteAgentId = step.remoteAgentId;
        if (remoteAgentId == null) {
            throw new IllegalStateException("A2A 步骤缺少 remoteAgentId");
        }
        a2aClient.requireEnabledRemoteAgent(run.workspaceId, remoteAgentId, "");
        String previousOutput = previousOutput(steps, step.stepIndex);
        Map<String, String> promptContext = new java.util.HashMap<>();
        promptContext.put("date", java.time.LocalDate.now().toString());
        promptContext.put("datetime", Utils.nowDateTimeText());
        promptContext.put("input", run.inputText == null ? "" : run.inputText);
        promptContext.put("previous", previousOutput == null ? "" : previousOutput);
        promptContext.put("agent_name", "");
        String renderedStepPrompt = promptTemplateApi.renderText(run.workspaceId, step.promptText, Map.of(),
                promptContext);
        String prompt = renderPrompt(renderedStepPrompt, run.inputText, previousOutput);
        int timeoutSeconds = step.timeoutSeconds == null ? DEFAULT_STEP_TIMEOUT_SECONDS : step.timeoutSeconds;
        int maxRetries = step.maxRetries == null ? 0 : step.maxRetries;
        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            WorkflowRunRow before = runMapper.find(run.id, run.workspaceId).orElse(null);
            if (before == null || !"RUNNING".equals(before.status)) {
                return;
            }
            A2aClientApi.RemoteTaskHandle handle;
            try {
                handle = a2aClient.startTask(run.workspaceId, run.triggeredBy, remoteAgentId, prompt);
            } catch (RuntimeException e) {
                String failure = Utils.errorMessage(e, 900);
                if (attempt < maxRetries) {
                    log.info("工作流 A2A 步骤启动失败，准备重试（run={}, step={}, attempt={}/{}）：{}", run.id,
                            step.stepIndex, attempt + 1, maxRetries, Utils.truncate(failure, 200));
                    continue;
                }
                String message = attempt > 0 ? "重试 " + attempt + " 次后仍失败：" + failure : failure;
                failA2aStep(run, step, message);
                return;
            }
            String remoteTaskId = handle.taskId();
            long deadline = System.currentTimeMillis() + timeoutSeconds * 1000L;
            String failure = null;
            boolean retryable = false;
            boolean remoteCancelled = false;
            String output = null;
            if (remoteTaskId == null) {
                String state = handle.state() == null ? "" : handle.state();
                if ("COMPLETED".equals(state)) {
                    output = handle.outputText() == null ? "" : handle.outputText();
                } else {
                    failure = handle.errorMessage() == null || handle.errorMessage().isBlank()
                            ? "远程 A2A Agent 返回状态：" + state : handle.errorMessage();
                    retryable = "FAILED".equals(state);
                }
            } else {
                while (true) {
                    if (System.currentTimeMillis() > deadline) {
                        a2aClient.cancelTask(run.workspaceId, run.triggeredBy, remoteAgentId, remoteTaskId);
                        failure = "远程 A2A 任务超时（" + timeoutSeconds + " 秒）";
                        retryable = true;
                        break;
                    }
                    sleepQuietly();
                    WorkflowRunRow latest = runMapper.find(run.id, run.workspaceId).orElse(null);
                    if (latest == null) {
                        a2aClient.cancelTask(run.workspaceId, run.triggeredBy, remoteAgentId, remoteTaskId);
                        return;
                    }
                    if ("CANCELLED".equals(latest.status)) {
                        a2aClient.cancelTask(run.workspaceId, run.triggeredBy, remoteAgentId, remoteTaskId);
                        step.status = "CANCELLED";
                        step.finishedAt = Instant.now();
                        stepMapper.updateIfStatus(step, "RUNNING");
                        return;
                    }
                    A2aClientApi.RemoteTaskState state;
                    try {
                        state = a2aClient.getTask(run.workspaceId, run.triggeredBy, remoteAgentId, remoteTaskId);
                    } catch (RuntimeException e) {
                        failure = "查询远程 A2A 任务失败：" + Utils.errorMessage(e, 500);
                        retryable = true;
                        break;
                    }
                    String current = state.state() == null ? "" : state.state();
                    if ("COMPLETED".equals(current)) {
                        output = state.outputText() == null ? "" : state.outputText();
                        break;
                    }
                    if ("FAILED".equals(current) || "REJECTED".equals(current) || "CANCELED".equals(current)) {
                        remoteCancelled = "CANCELED".equals(current);
                        failure = state.errorMessage() == null || state.errorMessage().isBlank()
                                ? "远程任务状态：" + current : state.errorMessage();
                        retryable = !remoteCancelled;
                        break;
                    }
                    if ("INPUT_REQUIRED".equals(current) || "AUTH_REQUIRED".equals(current)) {
                        failure = state.errorMessage() == null || state.errorMessage().isBlank()
                                ? "远程 A2A 任务需要人工输入/授权（" + current + "），工作流无法自动继续"
                                : state.errorMessage();
                        a2aClient.cancelTask(run.workspaceId, run.triggeredBy, remoteAgentId, remoteTaskId);
                        break;
                    }
                }
            }
            if (failure == null) {
                step.status = "COMPLETED";
                step.outputText = output == null ? "" : output;
                step.errorMessage = null;
                step.finishedAt = Instant.now();
                if (stepMapper.updateIfStatus(step, "RUNNING") == 0) {
                    return;
                }
                runMapper.transition(run.id, "RUNNING", "RUNNING", step.stepIndex + 1, null, Instant.now(), null);
                return;
            }
            if (remoteCancelled) {
                step.status = "CANCELLED";
                step.errorMessage = Utils.truncate(failure, 900);
                step.finishedAt = Instant.now();
                stepMapper.updateIfStatus(step, "RUNNING");
                runMapper.transition(run.id, "RUNNING", "CANCELLED", step.stepIndex, step.errorMessage,
                        Instant.now(), Instant.now());
                return;
            }
            if (remoteTaskId != null) {
                a2aClient.cancelTask(run.workspaceId, run.triggeredBy, remoteAgentId, remoteTaskId);
            }
            if (retryable && attempt < maxRetries) {
                log.info("工作流 A2A 步骤失败，准备重试（run={}, step={}, attempt={}/{}）：{}", run.id,
                        step.stepIndex, attempt + 1, maxRetries, Utils.truncate(failure, 200));
                continue;
            }
            String message = attempt > 0 ? "重试 " + attempt + " 次后仍失败：" + failure : failure;
            failA2aStep(run, step, message);
            return;
        }
    }

    private void failA2aStep(WorkflowRunRow run, WorkflowRunStepRow step, String message) {
        step.status = "FAILED";
        step.errorMessage = Utils.truncate(message, 900);
        step.finishedAt = Instant.now();
        stepMapper.updateIfStatus(step, "RUNNING");
        runMapper.transition(run.id, "RUNNING", "FAILED", step.stepIndex, step.errorMessage, Instant.now(),
                Instant.now());
    }

    private void executeParallelStep(WorkflowRunRow run, WorkflowRunStepRow step, List<WorkflowRunStepRow> steps) {
        Instant now = Instant.now();
        if (runMapper.transition(run.id, run.status, "RUNNING", step.stepIndex, null, now, null) == 0) {
            return;
        }
        step.status = "RUNNING";
        step.startedAt = now;
        step.errorMessage = null;
        if (stepMapper.updateIfStatus(step, "PENDING") == 0) {
            return;
        }
        ParallelState state = parseParallelState(step.subStepsJson);
        List<ParallelState.SubStep> items = state.safeItems();
        if (items.isEmpty()) {
            failRunningStep(run, step, "并行步骤缺少子步骤");
            return;
        }
        int timeoutSeconds = step.timeoutSeconds == null ? DEFAULT_STEP_TIMEOUT_SECONDS : step.timeoutSeconds;
        String previousOutput = previousOutput(steps, step.stepIndex);
        Object lock = new Object();
        List<CompletableFuture<Void>> futures = new ArrayList<>();
        for (ParallelState.SubStep item : items) {
            futures.add(CompletableFuture.runAsync(
                    () -> runParallelSubStep(run, step, state, item, previousOutput, timeoutSeconds, lock),
                    executor));
        }
        try {
            CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join();
        } catch (CompletionException e) {
            log.warn("并行步骤子步骤执行异常（run={}, step={}）：{}", run.id, step.stepIndex,
                    e.getCause() == null ? e.getMessage() : e.getCause().getMessage());
        }
        WorkflowRunRow latest = runMapper.find(run.id, run.workspaceId).orElse(null);
        if (latest == null) {
            return;
        }
        if ("CANCELLED".equals(latest.status)) {
            for (ParallelState.SubStep item : items) {
                if (!List.of("COMPLETED", "FAILED", "CANCELLED").contains(item.status)) {
                    item.status = "CANCELLED";
                    item.errorMessage = "已取消";
                    item.finishedAt = Instant.now().toString();
                }
            }
            step.subStepsJson = Utils.stringify(state);
            step.status = "CANCELLED";
            step.finishedAt = Instant.now();
            stepMapper.updateIfStatus(step, "RUNNING");
            return;
        }
        List<ParallelState.SubStep> failed = items.stream()
                .filter(item -> !"COMPLETED".equals(item.status)).toList();
        boolean continueOnError = ON_ERROR_CONTINUE.equals(state.safeOnError());
        if (!failed.isEmpty() && !continueOnError) {
            StringBuilder message = new StringBuilder("并行步骤失败：");
            for (int i = 0; i < failed.size(); i++) {
                ParallelState.SubStep item = failed.get(i);
                if (i > 0) {
                    message.append("；");
                }
                message.append("[").append(item.name).append("] ")
                        .append(item.errorMessage == null ? "子步骤未完成（" + item.status + "）" : item.errorMessage);
            }
            String error = Utils.truncate(message.toString(), 900);
            step.subStepsJson = Utils.stringify(state);
            step.status = "FAILED";
            step.outputText = aggregateParallelOutput(items, false);
            step.errorMessage = error;
            step.finishedAt = Instant.now();
            stepMapper.updateIfStatus(step, "RUNNING");
            runMapper.transition(run.id, "RUNNING", "FAILED", step.stepIndex, error, Instant.now(), Instant.now());
            return;
        }
        String output = aggregateParallelOutput(items, continueOnError);
        step.subStepsJson = Utils.stringify(state);
        step.status = "COMPLETED";
        step.outputText = output;
        step.errorMessage = failed.isEmpty() ? null
                : Utils.truncate("部分子步骤失败：" + failed.stream()
                        .map(item -> "[" + item.name + "] " + (item.errorMessage == null ? item.status
                                : item.errorMessage)).reduce((a, b) -> a + "；" + b).orElse(""), 900);
        step.finishedAt = Instant.now();
        if (stepMapper.updateIfStatus(step, "RUNNING") == 0) {
            return;
        }
        runMapper.transition(run.id, "RUNNING", "RUNNING", step.stepIndex + 1, null, Instant.now(), null);
    }

    /** 并行子步骤：以触发者身份创建子会话与普通 Run 并等待终态（单个子步骤独立超时，不重试）。 */
    private void runParallelSubStep(WorkflowRunRow run, WorkflowRunStepRow step, ParallelState state,
            ParallelState.SubStep item, String previousOutput, int timeoutSeconds, Object lock) {
        Long agentId = item.agentProfileId;
        if (agentId == null) {
            markSubStep(item, step, state, lock, "FAILED", "子步骤缺少 agentProfileId", null);
            return;
        }
        AgentProfileApi.AgentProfileView agent;
        try {
            agent = agentProfileApi.get(run.workspaceId, agentId);
        } catch (RuntimeException e) {
            markSubStep(item, step, state, lock, "FAILED", "Agent 不存在：" + agentId, null);
            return;
        }
        if (agent == null || !agent.enabled()) {
            markSubStep(item, step, state, lock, "FAILED", "Agent 不存在或已停用：" + agentId, null);
            return;
        }
        try {
            Map<String, String> promptContext = buildPromptContext(run, agent, previousOutput);
            String renderedStepPrompt = promptTemplateApi.renderText(run.workspaceId,
                    item.prompt == null ? "" : item.prompt, Map.of(), promptContext);
            String prompt = renderPrompt(renderedStepPrompt, run.inputText, previousOutput);
            String sessionTitle = Utils.truncate(
                    "工作流「" + run.workflowName + "」· " + step.stepName + " · " + item.name, 200);
            SessionView session = run.sourceSessionId != null
                    ? chatApi.createBranch(run.workspaceId, run.triggeredBy, run.sourceSessionId, null, sessionTitle,
                            null, agentId)
                    : chatApi.createSession(run.workspaceId, run.triggeredBy, sessionTitle, agentId);
            RunView started = chatApi.startRun(run.workspaceId, run.triggeredBy, session.id(), prompt, List.of(),
                    null);
            boolean alive;
            synchronized (lock) {
                item.sessionId = session.id();
                item.childRunId = started.id();
                item.status = "RUNNING";
                item.startedAt = Instant.now().toString();
                step.subStepsJson = Utils.stringify(state);
                alive = stepMapper.updateIfStatus(step, "RUNNING") > 0;
            }
            if (!alive) {
                cancelChildQuietly(run, started.id());
                return;
            }
            long deadline = System.currentTimeMillis() + timeoutSeconds * 1000L;
            while (true) {
                if (System.currentTimeMillis() > deadline) {
                    cancelChildQuietly(run, started.id());
                    markSubStep(item, step, state, lock, "FAILED", "子运行超时（" + timeoutSeconds + " 秒）", null);
                    return;
                }
                sleepQuietly();
                WorkflowRunRow latest = runMapper.find(run.id, run.workspaceId).orElse(null);
                if (latest == null || "CANCELLED".equals(latest.status)) {
                    cancelChildQuietly(run, started.id());
                    markSubStep(item, step, state, lock, "CANCELLED", "已取消", null);
                    return;
                }
                RunView current;
                try {
                    current = chatApi.getRun(run.workspaceId, run.triggeredBy, started.id());
                } catch (RuntimeException e) {
                    markSubStep(item, step, state, lock, "FAILED", "查询子运行失败：" + e.getMessage(), null);
                    return;
                }
                String status = current.status();
                if ("COMPLETED".equals(status)) {
                    markSubStep(item, step, state, lock, "COMPLETED", null,
                            lastAssistantMessage(run, session.id(), started.id()));
                    return;
                }
                if ("FAILED".equals(status)) {
                    markSubStep(item, step, state, lock, "FAILED",
                            current.errorMessage() == null ? "子运行FAILED" : current.errorMessage(), null);
                    return;
                }
                if ("CANCELLED".equals(status)) {
                    markSubStep(item, step, state, lock, "CANCELLED",
                            current.errorMessage() == null ? "子运行CANCELLED" : current.errorMessage(), null);
                    return;
                }
            }
        } catch (RuntimeException e) {
            markSubStep(item, step, state, lock, "FAILED", e.getMessage() == null ? "子步骤执行异常" : e.getMessage(),
                    null);
        }
    }

    private void markSubStep(ParallelState.SubStep item, WorkflowRunStepRow step, ParallelState state, Object lock,
            String status, String errorMessage, String output) {
        synchronized (lock) {
            item.status = status;
            item.errorMessage = errorMessage == null ? null : Utils.truncate(errorMessage, 900);
            if (output != null) {
                item.output = output;
            }
            item.finishedAt = Instant.now().toString();
            step.subStepsJson = Utils.stringify(state);
            stepMapper.updateIfStatus(step, "RUNNING");
        }
    }

    /** 并行聚合输出：成功为「[子步骤名] 输出」，失败策略 continue 时失败项标注「[子步骤名] 失败：错误」。 */
    static String aggregateParallelOutput(List<ParallelState.SubStep> items, boolean annotateFailures) {
        List<String> parts = new ArrayList<>();
        for (ParallelState.SubStep item : items) {
            if ("COMPLETED".equals(item.status)) {
                parts.add("[" + item.name + "] " + (item.output == null ? "" : item.output));
            } else if (annotateFailures) {
                parts.add("[" + item.name + "] 失败：" + (item.errorMessage == null ? item.status : item.errorMessage));
            }
        }
        return String.join("\n\n", parts);
    }

    private void executeSubflowStep(WorkflowRunRow run, WorkflowRunStepRow step, List<WorkflowRunStepRow> steps) {
        Instant now = Instant.now();
        if (runMapper.transition(run.id, run.status, "RUNNING", step.stepIndex, null, now, null) == 0) {
            return;
        }
        step.status = "RUNNING";
        step.startedAt = now;
        step.errorMessage = null;
        if (stepMapper.updateIfStatus(step, "PENDING") == 0) {
            return;
        }
        Long subWorkflowId = step.subWorkflowId;
        if (subWorkflowId == null) {
            failRunningStep(run, step, "子流程步骤缺少 subWorkflowId");
            return;
        }
        WorkflowDefinitionRow target = definitionMapper.find(subWorkflowId, run.workspaceId).orElse(null);
        if (target == null) {
            failRunningStep(run, step, "子流程工作流不存在：" + subWorkflowId);
            return;
        }
        if (!Boolean.TRUE.equals(target.enabled)) {
            failRunningStep(run, step, "子流程工作流已停用：" + subWorkflowId);
            return;
        }
        List<Long> ancestors = ancestorWorkflowIds(run);
        if (ancestors.contains(subWorkflowId)) {
            failRunningStep(run, step, "子流程不能引用自身或形成环");
            return;
        }
        int depth = ancestors.size() - 1;
        if (depth + 1 > MAX_SUBFLOW_DEPTH) {
            failRunningStep(run, step, "子流程嵌套深度超过上限（" + MAX_SUBFLOW_DEPTH + "）");
            return;
        }
        List<StepView> targetSteps = parseSteps(target.stepsJson);
        if (targetSteps.isEmpty()) {
            failRunningStep(run, step, "子流程工作流没有步骤：" + subWorkflowId);
            return;
        }
        String previous = previousOutput(steps, step.stepIndex);
        String template = step.inputTemplate == null ? "" : step.inputTemplate;
        Map<String, String> ctx = new java.util.HashMap<>();
        ctx.put("date", java.time.LocalDate.now().toString());
        ctx.put("datetime", Utils.nowDateTimeText());
        ctx.put("input", run.inputText == null ? "" : run.inputText);
        ctx.put("previous", previous == null ? "" : previous);
        String renderedTemplate = promptTemplateApi.renderText(run.workspaceId, template, Map.of(), ctx);
        String childInput = renderPrompt(renderedTemplate, run.inputText, previous);
        if (childInput == null || childInput.isBlank()) {
            childInput = run.inputText == null ? "" : run.inputText;
        }
        WorkflowRunRow child;
        try {
            final String inputForChild = childInput;
            final WorkflowDefinitionRow targetDef = target;
            final List<StepView> childSteps = targetSteps;
            child = transactionTemplate.execute(status -> createRunRecord(run.workspaceId, run.triggeredBy, targetDef,
                    childSteps, inputForChild, run.sourceSessionId, run.id));
        } catch (RuntimeException e) {
            failRunningStep(run, step, "创建子流程运行失败：" + e.getMessage());
            return;
        }
        if (child == null || child.id == null) {
            failRunningStep(run, step, "创建子流程运行失败");
            return;
        }
        step.childRunId = child.id;
        if (stepMapper.updateIfStatus(step, "RUNNING") == 0) {
            cancelWorkflowChildQuietly(run.workspaceId, child.id);
            return;
        }
        submit(run.workspaceId, child.id);
        int timeoutSeconds = step.timeoutSeconds == null ? DEFAULT_STEP_TIMEOUT_SECONDS : step.timeoutSeconds;
        long deadline = System.currentTimeMillis() + timeoutSeconds * 1000L;
        while (true) {
            if (System.currentTimeMillis() > deadline) {
                cancelWorkflowChildQuietly(run.workspaceId, child.id);
                failRunningStep(run, step, "子流程超时（" + timeoutSeconds + " 秒）");
                return;
            }
            sleepQuietly();
            WorkflowRunRow parent = runMapper.find(run.id, run.workspaceId).orElse(null);
            if (parent == null) {
                cancelWorkflowChildQuietly(run.workspaceId, child.id);
                return;
            }
            if ("CANCELLED".equals(parent.status)) {
                cancelWorkflowChildQuietly(run.workspaceId, child.id);
                step.status = "CANCELLED";
                step.errorMessage = "已取消";
                step.finishedAt = Instant.now();
                stepMapper.updateIfStatus(step, "RUNNING");
                return;
            }
            WorkflowRunRow childLatest = runMapper.find(child.id, run.workspaceId).orElse(null);
            if (childLatest == null) {
                failRunningStep(run, step, "子流程运行不存在：" + child.id);
                return;
            }
            String status = childLatest.status;
            if ("COMPLETED".equals(status)) {
                step.status = "COMPLETED";
                step.outputText = finalOutput(childLatest);
                step.errorMessage = null;
                step.finishedAt = Instant.now();
                if (stepMapper.updateIfStatus(step, "RUNNING") == 0) {
                    return;
                }
                runMapper.transition(run.id, "RUNNING", "RUNNING", step.stepIndex + 1, null, Instant.now(), null);
                return;
            }
            if ("FAILED".equals(status)) {
                String message = childLatest.errorMessage == null ? "子流程运行FAILED" : childLatest.errorMessage;
                failRunningStep(run, step, "子流程失败：" + message);
                return;
            }
            if ("CANCELLED".equals(status)) {
                step.status = "CANCELLED";
                step.errorMessage = Utils.truncate(childLatest.errorMessage == null ? "子流程运行CANCELLED"
                        : childLatest.errorMessage, 900);
                step.finishedAt = Instant.now();
                stepMapper.updateIfStatus(step, "RUNNING");
                runMapper.transition(run.id, "RUNNING", "CANCELLED", step.stepIndex, step.errorMessage,
                        Instant.now(), Instant.now());
                return;
            }
        }
    }

    private void failRunningStep(WorkflowRunRow run, WorkflowRunStepRow step, String message) {
        Instant now = Instant.now();
        String truncated = Utils.truncate(message == null ? "步骤执行失败" : message, 900);
        step.status = "FAILED";
        step.errorMessage = truncated;
        step.finishedAt = now;
        stepMapper.updateIfStatus(step, "RUNNING");
        runMapper.transition(run.id, "RUNNING", "FAILED", step.stepIndex, truncated, now, now);
    }

    /** 运行所属工作流及全部祖先运行的 workflowId（首元素为当前运行），供子流程防环与深度校验。 */
    private List<Long> ancestorWorkflowIds(WorkflowRunRow run) {
        List<Long> ids = new ArrayList<>();
        ids.add(run.workflowId);
        WorkflowRunRow current = run;
        int guard = 0;
        while (current.parentRunId != null && guard++ < 50) {
            WorkflowRunRow parent = runMapper.find(current.parentRunId, current.workspaceId).orElse(null);
            if (parent == null) {
                break;
            }
            ids.add(parent.workflowId);
            current = parent;
        }
        return ids;
    }

    /** 运行最终输出：最后一个 COMPLETED 的非条件步骤输出。 */
    private String finalOutput(WorkflowRunRow childRun) {
        List<WorkflowRunStepRow> steps = stepMapper.listByRun(childRun.id);
        for (int i = steps.size() - 1; i >= 0; i--) {
            WorkflowRunStepRow row = steps.get(i);
            if ("COMPLETED".equals(row.status) && !TYPE_CONDITION.equals(row.stepType)
                    && row.outputText != null && !row.outputText.isBlank()) {
                return row.outputText;
            }
        }
        return "";
    }

    private Map<String, String> buildPromptContext(WorkflowRunRow run, AgentProfileApi.AgentProfileView agent,
            String previousOutput) {
        Map<String, String> promptContext = new java.util.HashMap<>();
        promptContext.put("date", java.time.LocalDate.now().toString());
        promptContext.put("datetime", Utils.nowDateTimeText());
        promptContext.put("input", run.inputText == null ? "" : run.inputText);
        promptContext.put("previous", previousOutput == null ? "" : previousOutput);
        promptContext.put("agent_name", agent == null || agent.name() == null ? "" : agent.name());
        return promptContext;
    }

    private static ParallelState parseParallelState(String json) {
        if (json == null || json.isBlank()) {
            return new ParallelState();
        }
        try {
            ParallelState state = Utils.jsonMapper().readValue(json, ParallelState.class);
            return state == null ? new ParallelState() : state;
        } catch (Exception e) {
            return new ParallelState();
        }
    }

    private static String initialSubStepsJson(StepView step) {
        ParallelState state = new ParallelState();
        state.onError = step.onError() == null ? ON_ERROR_FAIL : step.onError();
        List<ParallelSubStep> subSteps = step.subSteps() == null ? List.of() : step.subSteps();
        for (ParallelSubStep sub : subSteps) {
            ParallelState.SubStep item = new ParallelState.SubStep();
            item.name = sub.name();
            item.agentProfileId = sub.agentProfileId();
            item.prompt = sub.prompt();
            state.safeItems().add(item);
        }
        return Utils.stringify(state);
    }

    private void cancelChildQuietly(WorkflowRunRow run, long childRunId) {
        try {
            chatApi.cancelRun(run.workspaceId, run.triggeredBy, childRunId);
        } catch (RuntimeException ignored) {
            // 子运行可能已结束
        }
    }

    private String lastAssistantMessage(WorkflowRunRow run, long sessionId, long childRunId) {
        try {
            List<MessageView> messages = chatApi.getSession(run.workspaceId, run.triggeredBy, sessionId).messages();
            for (int i = messages.size() - 1; i >= 0; i--) {
                MessageView message = messages.get(i);
                if ("ASSISTANT".equals(message.role())
                        && (message.runId() == null || message.runId() == childRunId)) {
                    return message.content();
                }
            }
            for (int i = messages.size() - 1; i >= 0; i--) {
                if ("ASSISTANT".equals(messages.get(i).role())) {
                    return messages.get(i).content();
                }
            }
        } catch (RuntimeException e) {
            log.warn("读取子会话输出失败（session={}）：{}", sessionId, e.getMessage());
        }
        return "";
    }

    private static String previousOutput(List<WorkflowRunStepRow> steps, int currentIndex) {
        for (int i = Math.min(currentIndex - 1, steps.size() - 1); i >= 0; i--) {
            WorkflowRunStepRow row = steps.get(i);
            if ("COMPLETED".equals(row.status) && !TYPE_CONDITION.equals(row.stepType)
                    && row.outputText != null && !row.outputText.isBlank()) {
                return row.outputText;
            }
        }
        return "";
    }

    static String renderPrompt(String template, String input, String previous) {
        String text = template == null ? "" : template.trim();
        String in = input == null ? "" : input;
        if (text.isEmpty()) {
            return in;
        }
        String prev = previous == null ? "" : previous;
        Matcher matcher = PLACEHOLDER.matcher(text);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            matcher.appendReplacement(out,
                    Matcher.quoteReplacement("input".equals(matcher.group(1)) ? in : prev));
        }
        matcher.appendTail(out);
        String rendered = out.toString();
        return rendered.isBlank() ? in : rendered;
    }

    private static void sleepQuietly() {
        try {
            Thread.sleep(POLL_INTERVAL_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("工作流执行被中断", e);
        }
    }

    @Override
    public void destroy() {
        staleReaper.shutdownNow();
        executor.shutdownNow();
    }

    /**
     * 回收服务重启/崩溃后丢失执行线程的运行：PENDING 超过 2 分钟、RUNNING 超过步骤超时上限（默认 1800 秒、最大 7200 秒）+ 5 分钟余量
     * 仍未更新则置 FAILED，避免永久卡住。阈值高于单步最长执行时间，不会误伤仍在推进的运行。
     */
    private void reapStaleSafely() {
        try {
            int expiredApprovals = expireOverdueApprovals();
            if (expiredApprovals > 0) {
                log.info("审批超时自动拒绝 {} 个工作流运行", expiredApprovals);
            }
        } catch (RuntimeException e) {
            log.warn("审批超时回收失败：{}", e.getMessage());
        }
        try {
            Instant now = Instant.now();
            List<WorkflowRunRow> stale = runMapper.listStale(now.minusSeconds(STALE_PENDING_SECONDS),
                    now.minusSeconds(STALE_RUNNING_SECONDS));
            for (WorkflowRunRow run : stale) {
                Instant ts = Instant.now();
                String message = "工作流执行中断（服务重启或长时间无进展）";
                int index = run.currentStepIndex == null ? 0 : run.currentStepIndex;
                if (runMapper.transition(run.id, run.status, "FAILED", index, message, ts, ts) == 0) {
                    continue;
                }
                stepMapper.find(run.id, index).ifPresent(step -> {
                    String stepStatus = step.status;
                    if ("PENDING".equals(stepStatus) || "RUNNING".equals(stepStatus)) {
                        step.status = "FAILED";
                        step.errorMessage = message;
                        step.finishedAt = ts;
                        stepMapper.updateIfStatus(step, stepStatus);
                    }
                });
            }
        } catch (RuntimeException e) {
            log.warn("工作流超时回收失败：{}", e.getMessage());
        }
    }

    // ---------- 校验与视图 ----------

    private WorkflowDefinitionRow requireDefinition(long workspaceId, long id) {
        return definitionMapper.find(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("工作流不存在"));
    }

    private WorkflowRunRow requireRun(long workspaceId, long runId) {
        return runMapper.find(runId, workspaceId)
                .orElseThrow(() -> new NotFoundException("工作流运行不存在"));
    }

    private List<StepInput> validate(long workspaceId, WorkflowInput input, Long selfWorkflowId) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        String name = input.name() == null ? "" : input.name().trim();
        if (name.isEmpty()) {
            throw new IllegalArgumentException("工作流名称不能为空");
        }
        if (name.length() > MAX_NAME_CHARS) {
            throw new IllegalArgumentException("工作流名称过长（最多 " + MAX_NAME_CHARS + " 字符）");
        }
        String description = Utils.trimToNull(input.description());
        if (description != null && description.length() > MAX_DESCRIPTION_CHARS) {
            throw new IllegalArgumentException("工作流说明过长（最多 " + MAX_DESCRIPTION_CHARS + " 字符）");
        }
        List<StepInput> steps = input.steps() == null ? List.of() : input.steps();
        if (steps.isEmpty()) {
            throw new IllegalArgumentException("至少需要一个步骤");
        }
        if (steps.size() > MAX_STEPS) {
            throw new IllegalArgumentException("步骤数量过多（最多 " + MAX_STEPS + " 个）");
        }
        List<StepInput> cleaned = new ArrayList<>();
        for (int i = 0; i < steps.size(); i++) {
            StepInput step = steps.get(i);
            String prefix = "第 " + (i + 1) + " 个步骤";
            if (step == null) {
                throw new IllegalArgumentException(prefix + "不能为空");
            }
            String stepName = step.name() == null ? "" : step.name().trim();
            if (stepName.isEmpty()) {
                throw new IllegalArgumentException(prefix + "名称不能为空");
            }
            if (stepName.length() > MAX_NAME_CHARS) {
                throw new IllegalArgumentException(prefix + "名称过长（最多 " + MAX_NAME_CHARS + " 字符）");
            }
            String type = step.type() == null ? "" : step.type().trim().toLowerCase(java.util.Locale.ROOT);
            if (!TYPE_AGENT.equals(type) && !TYPE_A2A.equals(type) && !TYPE_APPROVAL.equals(type)
                    && !TYPE_CONDITION.equals(type) && !TYPE_PARALLEL.equals(type) && !TYPE_SUBFLOW.equals(type)) {
                throw new IllegalArgumentException(prefix + "类型只支持 agent、a2a、approval、condition、parallel 或 subflow");
            }
            Long agentProfileId = step.agentProfileId();
            Long remoteAgentId = null;
            String prompt = step.prompt() == null ? "" : step.prompt().trim();
            String conditionText = null;
            Integer trueStep = null;
            Integer falseStep = null;
            String approvalMode = null;
            List<Long> approverIds = List.of();
            Integer timeoutMinutes = null;
            Integer timeoutSeconds = null;
            Integer maxRetries = null;
            Boolean notifyOnCreate = null;
            String notifyChannel = null;
            List<Long> escalateUserIds = List.of();
            Integer escalateBeforeMinutes = null;
            List<ParallelSubStep> subSteps = null;
            String onError = null;
            Long subWorkflowId = null;
            String inputTemplate = null;
            if (TYPE_AGENT.equals(type)) {
                if (agentProfileId == null) {
                    throw new IllegalArgumentException(prefix + "需要选择 Agent");
                }
                AgentProfileApi.AgentProfileView agent;
                try {
                    agent = agentProfileApi.get(workspaceId, agentProfileId);
                } catch (RuntimeException e) {
                    throw new IllegalArgumentException(prefix + "的 Agent 不存在：" + agentProfileId);
                }
                if (agent == null) {
                    throw new IllegalArgumentException(prefix + "的 Agent 不存在：" + agentProfileId);
                }
                if (!agent.enabled()) {
                    throw new IllegalArgumentException(prefix + "的 Agent 已停用：" + agentProfileId);
                }
                if (prompt.length() > MAX_PROMPT_CHARS) {
                    throw new IllegalArgumentException(prefix + "提示词过长（最多 " + MAX_PROMPT_CHARS + " 字符）");
                }
                timeoutSeconds = step.timeoutSeconds();
                if (timeoutSeconds != null && (timeoutSeconds < MIN_STEP_TIMEOUT_SECONDS
                        || timeoutSeconds > MAX_STEP_TIMEOUT_SECONDS)) {
                    throw new IllegalArgumentException(prefix + "超时需在 1~" + MAX_STEP_TIMEOUT_SECONDS + " 秒之间");
                }
                maxRetries = step.maxRetries();
                if (maxRetries != null && (maxRetries < 0 || maxRetries > MAX_STEP_RETRIES)) {
                    throw new IllegalArgumentException(prefix + "重试次数需在 0~" + MAX_STEP_RETRIES + " 之间");
                }
            } else if (TYPE_A2A.equals(type)) {
                agentProfileId = null;
                remoteAgentId = step.remoteAgentId();
                if (remoteAgentId == null || remoteAgentId <= 0) {
                    throw new IllegalArgumentException(prefix + "需要选择远程 A2A Agent");
                }
                if (!settingsApi.isFeatureEnabled(workspaceId, "a2a")) {
                    throw new IllegalArgumentException(prefix + "的 A2A 模块未启用（features.a2a）");
                }
                A2aClientApi a2aClient = a2aClientApiProvider.getIfAvailable();
                if (a2aClient == null) {
                    throw new IllegalArgumentException(prefix + "的 A2A 模块未启用");
                }
                a2aClient.requireEnabledRemoteAgent(workspaceId, remoteAgentId, prefix + "的");
                if (prompt.length() > MAX_PROMPT_CHARS) {
                    throw new IllegalArgumentException(prefix + "提示词过长（最多 " + MAX_PROMPT_CHARS + " 字符）");
                }
                timeoutSeconds = step.timeoutSeconds();
                if (timeoutSeconds != null && (timeoutSeconds < MIN_STEP_TIMEOUT_SECONDS
                        || timeoutSeconds > MAX_STEP_TIMEOUT_SECONDS)) {
                    throw new IllegalArgumentException(prefix + "超时需在 1~" + MAX_STEP_TIMEOUT_SECONDS + " 秒之间");
                }
                maxRetries = step.maxRetries();
                if (maxRetries != null && (maxRetries < 0 || maxRetries > MAX_STEP_RETRIES)) {
                    throw new IllegalArgumentException(prefix + "重试次数需在 0~" + MAX_STEP_RETRIES + " 之间");
                }
            } else if (TYPE_APPROVAL.equals(type)) {
                agentProfileId = null;
                prompt = "";
                approvalMode = normalizeApprovalMode(step.approvalMode(), prefix);
                approverIds = normalizeApprovers(workspaceId, step.approverUserIds(), prefix);
                timeoutMinutes = step.timeoutMinutes();
                if (timeoutMinutes != null && (timeoutMinutes < 1 || timeoutMinutes > MAX_TIMEOUT_MINUTES)) {
                    throw new IllegalArgumentException(prefix + "超时需在 1~" + MAX_TIMEOUT_MINUTES + " 分钟之间");
                }
                if (APPROVAL_ALL.equals(approvalMode) && approverIds.isEmpty()) {
                    throw new IllegalArgumentException(prefix + "会签（ALL）需要至少指定一名审批人");
                }
                notifyOnCreate = step.notifyOnCreate();
                notifyChannel = normalizeNotifyChannel(step.notifyChannel(), prefix);
                escalateUserIds = normalizeUsers(workspaceId, step.escalateUserIds(), prefix + "的超时升级对象");
                escalateBeforeMinutes = step.escalateBeforeMinutes();
                if (escalateBeforeMinutes != null) {
                    if (timeoutMinutes == null) {
                        throw new IllegalArgumentException(prefix + "配置超时升级（escalateBeforeMinutes）时必须同时配置 timeoutMinutes");
                    }
                    if (escalateBeforeMinutes < 1 || escalateBeforeMinutes >= timeoutMinutes) {
                        throw new IllegalArgumentException(prefix + "超时升级提前分钟数需在 1~" + (timeoutMinutes - 1) + " 之间");
                    }
                }
            } else if (TYPE_PARALLEL.equals(type)) {
                agentProfileId = null;
                prompt = "";
                List<ParallelSubStep> inputSubSteps = step.subSteps() == null ? List.of() : step.subSteps();
                if (inputSubSteps.isEmpty() || inputSubSteps.size() > MAX_SUB_STEPS) {
                    throw new IllegalArgumentException(prefix + "并行子步骤数量需在 1~" + MAX_SUB_STEPS + " 之间");
                }
                List<ParallelSubStep> normalizedSubSteps = new ArrayList<>();
                for (int j = 0; j < inputSubSteps.size(); j++) {
                    ParallelSubStep sub = inputSubSteps.get(j);
                    String subPrefix = prefix + "第 " + (j + 1) + " 个子步骤";
                    if (sub == null) {
                        throw new IllegalArgumentException(subPrefix + "不能为空");
                    }
                    String subName = sub.name() == null ? "" : sub.name().trim();
                    if (subName.isEmpty()) {
                        throw new IllegalArgumentException(subPrefix + "名称不能为空");
                    }
                    if (subName.length() > MAX_NAME_CHARS) {
                        throw new IllegalArgumentException(subPrefix + "名称过长（最多 " + MAX_NAME_CHARS + " 字符）");
                    }
                    if (sub.agentProfileId() == null) {
                        throw new IllegalArgumentException(subPrefix + "需要选择 Agent");
                    }
                    requireEnabledAgent(workspaceId, sub.agentProfileId(), subPrefix);
                    String subPrompt = sub.prompt() == null ? "" : sub.prompt().trim();
                    if (subPrompt.length() > MAX_PROMPT_CHARS) {
                        throw new IllegalArgumentException(subPrefix + "提示词过长（最多 " + MAX_PROMPT_CHARS + " 字符）");
                    }
                    normalizedSubSteps.add(new ParallelSubStep(subName, sub.agentProfileId(), subPrompt));
                }
                subSteps = List.copyOf(normalizedSubSteps);
                onError = normalizeOnError(step.onError(), prefix);
                timeoutSeconds = step.timeoutSeconds();
                if (timeoutSeconds != null && (timeoutSeconds < MIN_STEP_TIMEOUT_SECONDS
                        || timeoutSeconds > MAX_STEP_TIMEOUT_SECONDS)) {
                    throw new IllegalArgumentException(prefix + "超时需在 1~" + MAX_STEP_TIMEOUT_SECONDS + " 秒之间");
                }
            } else if (TYPE_SUBFLOW.equals(type)) {
                agentProfileId = null;
                prompt = "";
                subWorkflowId = step.subWorkflowId();
                if (subWorkflowId == null || subWorkflowId <= 0) {
                    throw new IllegalArgumentException(prefix + "需要选择子流程工作流");
                }
                if (selfWorkflowId != null && selfWorkflowId.equals(subWorkflowId)) {
                    throw new IllegalArgumentException(prefix + "的子流程不能引用自身");
                }
                inputTemplate = step.inputTemplate() == null ? "" : step.inputTemplate().trim();
                if (inputTemplate.length() > MAX_PROMPT_CHARS) {
                    throw new IllegalArgumentException(prefix + "输入模板过长（最多 " + MAX_PROMPT_CHARS + " 字符）");
                }
                timeoutSeconds = step.timeoutSeconds();
                if (timeoutSeconds != null && (timeoutSeconds < MIN_STEP_TIMEOUT_SECONDS
                        || timeoutSeconds > MAX_STEP_TIMEOUT_SECONDS)) {
                    throw new IllegalArgumentException(prefix + "超时需在 1~" + MAX_STEP_TIMEOUT_SECONDS + " 秒之间");
                }
            } else {
                agentProfileId = null;
                prompt = "";
                conditionText = step.condition() == null ? "" : step.condition().trim();
                if (conditionText.isEmpty() || conditionText.length() > MAX_CONDITION_CHARS) {
                    throw new IllegalArgumentException(prefix + "条件不能为空且最多 " + MAX_CONDITION_CHARS + " 字符");
                }
                validateCondition(conditionText, prefix);
                trueStep = validateBranchTarget(step.trueStep(), i, steps.size(), prefix + "成立目标");
                falseStep = validateBranchTarget(step.falseStep(), i, steps.size(), prefix + "不成立目标");
            }
            boolean approval = TYPE_APPROVAL.equals(type);
            boolean agent = TYPE_AGENT.equals(type);
            boolean a2a = TYPE_A2A.equals(type);
            boolean timed = agent || a2a || TYPE_PARALLEL.equals(type) || TYPE_SUBFLOW.equals(type);
            cleaned.add(new StepInput(stepName, type, agentProfileId, prompt, conditionText, trueStep, falseStep,
                    approval ? approvalMode : null, approval ? approverIds : null, approval ? timeoutMinutes : null,
                    timed ? timeoutSeconds : null, agent || a2a ? maxRetries : null,
                    TYPE_PARALLEL.equals(type) ? subSteps : null,
                    TYPE_PARALLEL.equals(type) ? onError : null,
                    TYPE_SUBFLOW.equals(type) ? subWorkflowId : null,
                    TYPE_SUBFLOW.equals(type) ? inputTemplate : null,
                    approval ? notifyOnCreate : null, approval ? notifyChannel : null,
                    approval ? escalateUserIds : null, approval ? escalateBeforeMinutes : null,
                    a2a ? remoteAgentId : null));
        }
        // 子流程目标存在性、防环与嵌套深度（保存时校验；运行时会再次按运行父子链复核）
        LinkedHashSet<Long> path = new LinkedHashSet<>();
        if (selfWorkflowId != null) {
            path.add(selfWorkflowId);
        }
        for (int i = 0; i < cleaned.size(); i++) {
            StepInput step = cleaned.get(i);
            if (!TYPE_SUBFLOW.equals(step.type())) {
                continue;
            }
            String prefix = "第 " + (i + 1) + " 个步骤";
            if (definitionMapper.find(step.subWorkflowId(), workspaceId).isEmpty()) {
                throw new IllegalArgumentException(prefix + "的子流程工作流不存在：" + step.subWorkflowId());
            }
            validateSubflowGraph(workspaceId, step.subWorkflowId(), 1, path, prefix);
        }
        return cleaned;
    }

    private void requireEnabledAgent(long workspaceId, long agentProfileId, String prefix) {
        AgentProfileApi.AgentProfileView agent;
        try {
            agent = agentProfileApi.get(workspaceId, agentProfileId);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(prefix + "的 Agent 不存在：" + agentProfileId);
        }
        if (agent == null) {
            throw new IllegalArgumentException(prefix + "的 Agent 不存在：" + agentProfileId);
        }
        if (!agent.enabled()) {
            throw new IllegalArgumentException(prefix + "的 Agent 已停用：" + agentProfileId);
        }
    }

    private void validateSubflowGraph(long workspaceId, long workflowId, int depth, LinkedHashSet<Long> path,
            String prefix) {
        if (path.contains(workflowId)) {
            throw new IllegalArgumentException(prefix + "的子流程不能形成环");
        }
        if (depth > MAX_SUBFLOW_DEPTH) {
            throw new IllegalArgumentException(prefix + "的子流程嵌套深度超过上限（" + MAX_SUBFLOW_DEPTH + "）");
        }
        WorkflowDefinitionRow target = definitionMapper.find(workflowId, workspaceId)
                .orElseThrow(() -> new IllegalArgumentException(prefix + "的子流程工作流不存在：" + workflowId));
        path.add(workflowId);
        try {
            List<StepView> targetSteps;
            try {
                targetSteps = parseSteps(target.stepsJson);
            } catch (RuntimeException e) {
                targetSteps = List.of();
            }
            for (StepView targetStep : targetSteps) {
                if (TYPE_SUBFLOW.equals(targetStep.type()) && targetStep.subWorkflowId() != null) {
                    if (definitionMapper.find(targetStep.subWorkflowId(), workspaceId).isEmpty()) {
                        throw new IllegalArgumentException(prefix + "的子流程工作流不存在：" + targetStep.subWorkflowId());
                    }
                    validateSubflowGraph(workspaceId, targetStep.subWorkflowId(), depth + 1, path, prefix);
                }
            }
        } finally {
            path.remove(workflowId);
        }
    }

    private static String normalizeOnError(String value, String prefix) {
        if (value == null || value.isBlank()) {
            return ON_ERROR_FAIL;
        }
        String normalized = value.trim().toLowerCase(java.util.Locale.ROOT);
        if (!ON_ERROR_FAIL.equals(normalized) && !ON_ERROR_CONTINUE.equals(normalized)) {
            throw new IllegalArgumentException(prefix + "失败策略只支持 fail 或 continue");
        }
        return normalized;
    }

    private WorkflowView toView(WorkflowDefinitionRow row) {
        return new WorkflowView(row.id, row.name, row.description == null ? "" : row.description,
                parseSteps(row.stepsJson), Boolean.TRUE.equals(row.enabled),
                row.createdBy == null ? 0L : row.createdBy, row.createdAt, row.updatedAt);
    }

    private WorkflowRunView toRunView(WorkflowRunRow run, List<WorkflowRunStepRow> steps) {
        List<RunStepView> views = steps.stream().map(step -> new RunStepView(step.stepIndex, step.stepName,
                step.stepType, step.agentProfileId, step.promptText, step.status, step.sessionId, step.childRunId,
                step.outputText, step.errorMessage, step.startedAt, step.finishedAt,
                step.conditionText, step.trueStep, step.falseStep,
                TYPE_APPROVAL.equals(step.stepType) ? toApprovalView(parseApproval(step)) : null,
                step.timeoutSeconds, step.maxRetries,
                TYPE_PARALLEL.equals(step.stepType) ? toRunSubStepViews(step.subStepsJson) : List.of(),
                step.subWorkflowId, step.inputTemplate, step.remoteAgentId)).toList();
        return new WorkflowRunView(run.id, run.workflowId, run.workflowName, run.triggeredBy, run.inputText,
                run.status, run.currentStepIndex == null ? 0 : run.currentStepIndex, run.errorMessage,
                run.createdAt, run.updatedAt, run.finishedAt, views, run.sourceSessionId, run.parentRunId);
    }

    private static List<RunSubStepView> toRunSubStepViews(String json) {
        List<RunSubStepView> out = new ArrayList<>();
        if (json == null || json.isBlank()) {
            return out;
        }
        for (ParallelState.SubStep item : parseParallelState(json).safeItems()) {
            out.add(new RunSubStepView(item.name, item.agentProfileId, item.prompt,
                    item.status == null ? "PENDING" : item.status, item.sessionId, item.childRunId, item.output,
                    item.errorMessage, parseInstantOrNull(item.startedAt), parseInstantOrNull(item.finishedAt)));
        }
        return out;
    }

    private static Instant parseInstantOrNull(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(text);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String serializeSteps(List<StepInput> steps) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (StepInput step : steps) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", step.name());
            item.put("type", step.type());
            item.put("agentProfileId", step.agentProfileId());
            item.put("prompt", step.prompt());
            if (step.condition() != null) {
                item.put("condition", step.condition());
            }
            if (step.trueStep() != null) {
                item.put("trueStep", step.trueStep());
            }
            if (step.falseStep() != null) {
                item.put("falseStep", step.falseStep());
            }
            if (step.approvalMode() != null) {
                item.put("approvalMode", step.approvalMode());
            }
            if (step.approverUserIds() != null && !step.approverUserIds().isEmpty()) {
                item.put("approverUserIds", step.approverUserIds());
            }
            if (step.timeoutMinutes() != null) {
                item.put("timeoutMinutes", step.timeoutMinutes());
            }
            if (step.timeoutSeconds() != null) {
                item.put("timeoutSeconds", step.timeoutSeconds());
            }
            if (step.maxRetries() != null) {
                item.put("maxRetries", step.maxRetries());
            }
            if (step.notifyOnCreate() != null) {
                item.put("notifyOnCreate", step.notifyOnCreate());
            }
            if (step.notifyChannel() != null) {
                item.put("notifyChannel", step.notifyChannel());
            }
            if (step.escalateUserIds() != null && !step.escalateUserIds().isEmpty()) {
                item.put("escalateUserIds", step.escalateUserIds());
            }
            if (step.escalateBeforeMinutes() != null) {
                item.put("escalateBeforeMinutes", step.escalateBeforeMinutes());
            }
            if (step.subSteps() != null && !step.subSteps().isEmpty()) {
                List<Map<String, Object>> subs = new ArrayList<>();
                for (ParallelSubStep sub : step.subSteps()) {
                    Map<String, Object> subItem = new LinkedHashMap<>();
                    subItem.put("name", sub.name());
                    subItem.put("agentProfileId", sub.agentProfileId());
                    subItem.put("prompt", sub.prompt());
                    subs.add(subItem);
                }
                item.put("subSteps", subs);
            }
            if (step.onError() != null) {
                item.put("onError", step.onError());
            }
            if (step.subWorkflowId() != null) {
                item.put("subWorkflowId", step.subWorkflowId());
            }
            if (step.inputTemplate() != null) {
                item.put("inputTemplate", step.inputTemplate());
            }
            if (step.remoteAgentId() != null) {
                item.put("remoteAgentId", step.remoteAgentId());
            }
            out.add(item);
        }
        return Utils.stringify(out);
    }

    @Override
    public List<WorkflowPromptRef> listPromptReferences(long workspaceId, String templateKey) {
        if (templateKey == null || templateKey.isBlank()) {
            return List.of();
        }
        Pattern include = Pattern.compile("\\{\\{\\s*>\\s*" + Pattern.quote(templateKey) + "\\s*\\}\\}");
        List<WorkflowPromptRef> refs = new ArrayList<>();
        for (WorkflowDefinitionRow row : definitionMapper.listAllByWorkspace(workspaceId)) {
            List<Integer> indexes = new ArrayList<>();
            try {
                for (StepView step : parseSteps(row.stepsJson)) {
                    boolean referenced = (step.prompt() != null && include.matcher(step.prompt()).find())
                            || (step.inputTemplate() != null && include.matcher(step.inputTemplate()).find())
                            || (step.subSteps() != null && step.subSteps().stream()
                                    .anyMatch(sub -> sub.prompt() != null && include.matcher(sub.prompt()).find()));
                    if (referenced) {
                        indexes.add(step.index());
                    }
                }
            } catch (RuntimeException e) {
                continue; // 损坏的历史步骤配置不阻断提示词库引用查询
            }
            if (!indexes.isEmpty()) {
                refs.add(new WorkflowPromptRef(row.id, row.name, List.copyOf(indexes)));
            }
        }
        return refs;
    }

    static List<StepView> parseSteps(String json) {
        List<StepView> out = new ArrayList<>();
        if (json == null || json.isBlank()) {
            return out;
        }
        try {
            JsonNode root = Utils.jsonMapper().readTree(json);
            if (root == null || !root.isArray()) {
                return out;
            }
            int index = 0;
            for (JsonNode item : root) {
                Long agentId = item.has("agentProfileId") && item.get("agentProfileId").isNumber()
                        ? item.get("agentProfileId").asLong() : null;
                String condition = item.has("condition") && item.get("condition").isString()
                        ? item.get("condition").asText("") : null;
                Integer trueStep = item.has("trueStep") && item.get("trueStep").isNumber()
                        ? item.get("trueStep").asInt() : null;
                Integer falseStep = item.has("falseStep") && item.get("falseStep").isNumber()
                        ? item.get("falseStep").asInt() : null;
                String approvalMode = item.has("approvalMode") && item.get("approvalMode").isString()
                        ? item.get("approvalMode").asText("") : null;
                List<Long> approverIds = new ArrayList<>();
                if (item.has("approverUserIds") && item.get("approverUserIds").isArray()) {
                    for (JsonNode idNode : item.get("approverUserIds")) {
                        if (idNode.isNumber()) {
                            approverIds.add(idNode.asLong());
                        }
                    }
                }
                Integer timeoutMinutes = item.has("timeoutMinutes") && item.get("timeoutMinutes").isNumber()
                        ? item.get("timeoutMinutes").asInt() : null;
                Integer timeoutSeconds = item.has("timeoutSeconds") && item.get("timeoutSeconds").isNumber()
                        ? item.get("timeoutSeconds").asInt() : null;
                Integer maxRetries = item.has("maxRetries") && item.get("maxRetries").isNumber()
                        ? item.get("maxRetries").asInt() : null;
                Boolean notifyOnCreate = item.has("notifyOnCreate") && item.get("notifyOnCreate").isBoolean()
                        ? item.get("notifyOnCreate").asBoolean() : null;
                String notifyChannel = item.has("notifyChannel") && item.get("notifyChannel").isString()
                        ? item.get("notifyChannel").asText("") : null;
                List<Long> escalateUserIds = new ArrayList<>();
                if (item.has("escalateUserIds") && item.get("escalateUserIds").isArray()) {
                    for (JsonNode idNode : item.get("escalateUserIds")) {
                        if (idNode.isNumber()) {
                            escalateUserIds.add(idNode.asLong());
                        }
                    }
                }
                Integer escalateBeforeMinutes = item.has("escalateBeforeMinutes")
                        && item.get("escalateBeforeMinutes").isNumber()
                        ? item.get("escalateBeforeMinutes").asInt() : null;
                List<ParallelSubStep> subSteps = new ArrayList<>();
                if (item.has("subSteps") && item.get("subSteps").isArray()) {
                    for (JsonNode subNode : item.get("subSteps")) {
                        Long subAgentId = subNode.has("agentProfileId") && subNode.get("agentProfileId").isNumber()
                                ? subNode.get("agentProfileId").asLong() : null;
                        subSteps.add(new ParallelSubStep(subNode.path("name").asText(""), subAgentId,
                                subNode.path("prompt").asText("")));
                    }
                }
                String onError = item.has("onError") && item.get("onError").isString()
                        ? item.get("onError").asText("") : null;
                Long subWorkflowId = item.has("subWorkflowId") && item.get("subWorkflowId").isNumber()
                        ? item.get("subWorkflowId").asLong() : null;
                String inputTemplate = item.has("inputTemplate") && item.get("inputTemplate").isString()
                        ? item.get("inputTemplate").asText("") : null;
                Long remoteAgentId = item.has("remoteAgentId") && item.get("remoteAgentId").isNumber()
                        ? item.get("remoteAgentId").asLong() : null;
                out.add(new StepView(index++, item.path("name").asText(""), item.path("type").asText(""),
                        agentId, item.path("prompt").asText(""), condition, trueStep, falseStep,
                        approvalMode, List.copyOf(approverIds), timeoutMinutes, timeoutSeconds, maxRetries,
                        List.copyOf(subSteps), onError, subWorkflowId, inputTemplate,
                        notifyOnCreate, notifyChannel, List.copyOf(escalateUserIds), escalateBeforeMinutes,
                        remoteAgentId));
            }
        } catch (Exception e) {
            throw new IllegalStateException("工作流步骤配置损坏", e);
        }
        return out;
    }

    private static ApprovalState parseApproval(WorkflowRunStepRow step) {
        if (step == null || step.approvalJson == null || step.approvalJson.isBlank()) {
            return new ApprovalState();
        }
        try {
            ApprovalState state = Utils.jsonMapper().readValue(step.approvalJson, ApprovalState.class);
            return state == null ? new ApprovalState() : state;
        } catch (Exception e) {
            return new ApprovalState();
        }
    }

    private static ApprovalStateView toApprovalView(ApprovalState state) {
        List<ApprovalRecordView> records = new ArrayList<>();
        for (ApprovalState.ApprovalRecord record : state.safeRecords()) {
            Instant at = null;
            try {
                at = record.at == null ? null : Instant.parse(record.at);
            } catch (RuntimeException ignored) {
                // 历史/脏数据时间不可解析时返回 null
            }
            records.add(new ApprovalRecordView(record.userId == null ? 0L : record.userId, record.action,
                    record.toUserId, record.comment, at));
        }
        return new ApprovalStateView(state.mode == null ? APPROVAL_ANY : state.mode, state.safeApprovers(),
                state.timeoutMinutes, state.safePending(), state.safeApproved(), records);
    }

    private static String initialApprovalJson(StepView step) {
        ApprovalState state = new ApprovalState();
        state.mode = step.approvalMode() == null ? APPROVAL_ANY : step.approvalMode();
        state.approverUserIds = new ArrayList<>(step.approverUserIds() == null ? List.of() : step.approverUserIds());
        state.timeoutMinutes = step.timeoutMinutes();
        state.notifyOnCreate = step.notifyOnCreate();
        state.notifyChannel = step.notifyChannel();
        state.escalateUserIds = new ArrayList<>(step.escalateUserIds() == null ? List.of() : step.escalateUserIds());
        state.escalateBeforeMinutes = step.escalateBeforeMinutes();
        state.pendingApproverUserIds = new ArrayList<>(state.approverUserIds);
        return Utils.stringify(state);
    }

    private static String normalizeComment(String comment) {
        String text = comment == null ? "" : comment.trim();
        if (text.length() > MAX_COMMENT_CHARS) {
            throw new IllegalArgumentException("审批意见过长（最多 " + MAX_COMMENT_CHARS + " 字符）");
        }
        return text.isEmpty() ? null : text;
    }

    private static String normalizeApprovalMode(String mode, String prefix) {
        String value = mode == null || mode.isBlank() ? APPROVAL_ANY : mode.trim().toUpperCase(java.util.Locale.ROOT);
        if (!APPROVAL_ANY.equals(value) && !APPROVAL_ALL.equals(value)) {
            throw new IllegalArgumentException(prefix + "审批模式只支持 ANY（或签）或 ALL（会签）");
        }
        return value;
    }

    private List<Long> normalizeApprovers(long workspaceId, List<Long> ids, String prefix) {
        return normalizeUsers(workspaceId, ids, prefix + "的审批人");
    }

    private List<Long> normalizeUsers(long workspaceId, List<Long> ids, String label) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        java.util.LinkedHashSet<Long> unique = new java.util.LinkedHashSet<>();
        for (Long id : ids) {
            if (id == null || id <= 0) {
                throw new IllegalArgumentException(label + " ID 不合法");
            }
            unique.add(id);
        }
        if (unique.size() > MAX_APPROVERS) {
            throw new IllegalArgumentException(label + "数量过多（最多 " + MAX_APPROVERS + " 人）");
        }
        for (Long id : unique) {
            try {
                accountApi.getMemberDetail(workspaceId, id);
            } catch (RuntimeException e) {
                throw new IllegalArgumentException(label + "不存在：" + id);
            }
        }
        return List.copyOf(unique);
    }

    private static String normalizeNotifyChannel(String channel, String prefix) {
        String value = channel == null ? "" : channel.trim().toLowerCase(java.util.Locale.ROOT);
        if (value.isEmpty()) {
            return null;
        }
        if (!List.of("auto", "email", "wecom", "dingtalk", "feishu").contains(value)) {
            throw new IllegalArgumentException(prefix + "通知渠道只支持 auto、email、wecom、dingtalk 或 feishu");
        }
        return value;
    }

    private AccountApi.MemberDetail actor(long workspaceId, long userId) {
        try {
            return accountApi.getMemberDetail(workspaceId, userId);
        } catch (RuntimeException e) {
            throw new AccessDeniedException("非本工作区成员，无法审批");
        }
    }

    private static void ensureApprover(ApprovalState state, AccountApi.MemberDetail actor, long userId) {
        List<Long> waiting = state.safePending();
        if (waiting.isEmpty()) {
            if (!"ADMIN".equalsIgnoreCase(actor.role())) {
                throw new AccessDeniedException("该审批节点仅管理员可审批");
            }
            return;
        }
        if (!waiting.contains(userId)) {
            throw new AccessDeniedException("你不是该审批节点的审批人");
        }
    }

    private static Map<String, Object> stepAuditAfter(String status, int stepIndex, boolean approved, String comment,
            ApprovalState state) {
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("status", status);
        after.put("stepIndex", stepIndex);
        after.put("approved", approved);
        after.put("approvedCount", state.safeApproved().size());
        if (comment != null) {
            after.put("comment", comment);
        }
        return after;
    }

    private static Map<String, Object> snapshot(WorkflowView view) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("name", view.name());
        map.put("description", view.description());
        map.put("enabled", view.enabled());
        map.put("steps", view.steps().size());
        return map;
    }

    private static Integer validateBranchTarget(Integer target, int currentIndex, int stepCount, String label) {
        if (target == null) {
            return null;
        }
        if (target <= currentIndex || target > stepCount) {
            throw new IllegalArgumentException(label + "必须是当前步骤之后的有效步骤序号（" + (currentIndex + 2)
                    + "~" + stepCount + "，或 " + stepCount + " 表示结束）");
        }
        return target;
    }

    private static final class ConditionExpr {
        final boolean useInput;
        final String op;
        final String right;

        ConditionExpr(boolean useInput, String op, String right) {
            this.useInput = useInput;
            this.op = op;
            this.right = right;
        }
    }

    private static ConditionExpr parseCondition(String expression, String prefix) {
        Matcher matcher = CONDITION_PATTERN.matcher(expression == null ? "" : expression);
        if (!matcher.matches()) {
            throw new IllegalArgumentException(prefix + "条件格式应为：{{input}} 或 {{previous}} 后接 contains/notContains/equals/startsWith/endsWith 与比较文本");
        }
        String right = matcher.group(3).trim();
        if (right.length() >= 2 && ((right.startsWith("\"") && right.endsWith("\""))
                || (right.startsWith("'") && right.endsWith("'")))) {
            right = right.substring(1, right.length() - 1);
        }
        if (right.isEmpty()) {
            throw new IllegalArgumentException(prefix + "条件比较文本不能为空");
        }
        return new ConditionExpr("input".equals(matcher.group(1)), matcher.group(2), right);
    }

    private static void validateCondition(String expression, String prefix) {
        parseCondition(expression, prefix);
    }

    static boolean evaluateCondition(String expression, String input, String previous) {
        ConditionExpr cond = parseCondition(expression, "条件");
        String left = cond.useInput ? (input == null ? "" : input) : (previous == null ? "" : previous);
        return switch (cond.op) {
            case "contains" -> left.contains(cond.right);
            case "notContains" -> !left.contains(cond.right);
            case "equals" -> left.equals(cond.right);
            case "startsWith" -> left.startsWith(cond.right);
            case "endsWith" -> left.endsWith(cond.right);
            default -> false;
        };
    }

}
