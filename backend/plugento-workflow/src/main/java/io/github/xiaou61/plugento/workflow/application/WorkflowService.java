package io.github.xiaou61.plugento.workflow.application;

import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.common.util.Json;
import io.github.xiaou61.plugento.common.util.Texts;
import io.github.xiaou61.plugento.kernel.api.admin.AgentProfileApi;
import io.github.xiaou61.plugento.kernel.api.chat.ChatApi;
import io.github.xiaou61.plugento.kernel.api.chat.MessageView;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.chat.RunView;
import io.github.xiaou61.plugento.kernel.api.chat.SessionView;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.workflow.WorkflowApi;
import io.github.xiaou61.plugento.workflow.persistence.WorkflowDefinitionMapper;
import io.github.xiaou61.plugento.workflow.persistence.WorkflowDefinitionRow;
import io.github.xiaou61.plugento.workflow.persistence.WorkflowRunMapper;
import io.github.xiaou61.plugento.workflow.persistence.WorkflowRunRow;
import io.github.xiaou61.plugento.workflow.persistence.WorkflowRunStepMapper;
import io.github.xiaou61.plugento.workflow.persistence.WorkflowRunStepRow;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Service;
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
    private static final long CHILD_RUN_TIMEOUT_MS = 30 * 60 * 1000L;
    private static final String TYPE_AGENT = "agent";
    private static final String TYPE_APPROVAL = "approval";

    private final WorkflowDefinitionMapper definitionMapper;
    private final WorkflowRunMapper runMapper;
    private final WorkflowRunStepMapper stepMapper;
    private final ChatApi chatApi;
    private final AgentProfileApi agentProfileApi;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public WorkflowService(WorkflowDefinitionMapper definitionMapper, WorkflowRunMapper runMapper,
            WorkflowRunStepMapper stepMapper, ChatApi chatApi, AgentProfileApi agentProfileApi) {
        this.definitionMapper = definitionMapper;
        this.runMapper = runMapper;
        this.stepMapper = stepMapper;
        this.chatApi = chatApi;
        this.agentProfileApi = agentProfileApi;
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
        List<StepInput> steps = validate(workspaceId, input);
        Instant now = Instant.now();
        WorkflowDefinitionRow row = new WorkflowDefinitionRow();
        row.workspaceId = workspaceId;
        row.name = input.name().trim();
        row.description = trimToNull(input.description());
        row.stepsJson = serializeSteps(steps);
        row.enabled = input.enabled() == null || input.enabled();
        row.createdBy = userId;
        row.createdAt = now;
        row.updatedAt = now;
        definitionMapper.insert(row);
        WorkflowView view = toView(row);
        AuditChanges.record("workflow", null, snapshot(view));
        return view;
    }

    @Override
    public WorkflowView updateWorkflow(long workspaceId, long id, WorkflowInput input) {
        WorkflowDefinitionRow row = requireDefinition(workspaceId, id);
        WorkflowView before = toView(row);
        List<StepInput> steps = validate(workspaceId, input);
        row.name = input.name().trim();
        row.description = trimToNull(input.description());
        row.stepsJson = serializeSteps(steps);
        row.enabled = input.enabled() == null || input.enabled();
        row.updatedAt = Instant.now();
        definitionMapper.update(row);
        WorkflowView after = toView(row);
        AuditChanges.record("workflow", snapshot(before), snapshot(after));
        return after;
    }

    @Override
    public void deleteWorkflow(long workspaceId, long id) {
        WorkflowDefinitionRow row = requireDefinition(workspaceId, id);
        definitionMapper.delete(id, workspaceId);
        AuditChanges.record("workflow", snapshot(toView(row)), null);
    }

    // ---------- 运行 ----------

    @Override
    public WorkflowRunView startRun(long workspaceId, long userId, long workflowId, String input) {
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
        Instant now = Instant.now();
        WorkflowRunRow run = new WorkflowRunRow();
        run.workspaceId = workspaceId;
        run.workflowId = workflowId;
        run.workflowName = definition.name;
        run.triggeredBy = userId;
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
            row.status = "PENDING";
            stepMapper.insert(row);
        }
        submit(workspaceId, run.id);
        return toRunView(run, stepMapper.listByRun(run.id));
    }

    @Override
    public PageResult<WorkflowRunView> listRuns(long workspaceId, Long workflowId, PageQuery query) {
        List<WorkflowRunRow> rows = workflowId == null
                ? runMapper.list(workspaceId, query.offset(), query.size())
                : runMapper.listByWorkflow(workspaceId, workflowId, query.offset(), query.size());
        long total = workflowId == null
                ? runMapper.count(workspaceId)
                : runMapper.countByWorkflow(workspaceId, workflowId);
        List<WorkflowRunView> items = rows.stream().map(row -> toRunView(row, stepMapper.listByRun(row.id))).toList();
        return PageResult.of(items, total, query);
    }

    @Override
    public WorkflowRunView getRun(long workspaceId, long runId) {
        WorkflowRunRow run = requireRun(workspaceId, runId);
        return toRunView(run, stepMapper.listByRun(runId));
    }

    @Override
    public WorkflowRunView decideStep(long workspaceId, long userId, long runId, int stepIndex, boolean approve) {
        WorkflowRunRow run = requireRun(workspaceId, runId);
        if (!"WAITING_APPROVAL".equals(run.status) || run.currentStepIndex == null || run.currentStepIndex != stepIndex) {
            throw new IllegalArgumentException("当前没有等待审批的步骤");
        }
        WorkflowRunStepRow step = stepMapper.find(runId, stepIndex)
                .orElseThrow(() -> new NotFoundException("工作流步骤不存在"));
        if (!TYPE_APPROVAL.equals(step.stepType) || !"WAITING_APPROVAL".equals(step.status)) {
            throw new IllegalArgumentException("该步骤不是等待审批的审批节点");
        }
        Instant now = Instant.now();
        step.finishedAt = now;
        if (approve) {
            step.status = "COMPLETED";
            stepMapper.update(step);
            runMapper.updateStatus(runId, "RUNNING", stepIndex + 1, null, now, null);
            AuditChanges.record("workflow-run", Map.of("status", "WAITING_APPROVAL", "stepIndex", stepIndex),
                    Map.of("status", "RUNNING", "stepIndex", stepIndex, "approved", true));
            submit(workspaceId, runId);
        } else {
            step.status = "REJECTED";
            step.errorMessage = "审批被拒绝";
            stepMapper.update(step);
            runMapper.updateStatus(runId, "FAILED", stepIndex, "审批被拒绝：" + step.stepName, now, now);
            AuditChanges.record("workflow-run", Map.of("status", "WAITING_APPROVAL", "stepIndex", stepIndex),
                    Map.of("status", "FAILED", "stepIndex", stepIndex, "approved", false));
        }
        return getRun(workspaceId, runId);
    }

    @Override
    public WorkflowRunView cancelRun(long workspaceId, long userId, long runId) {
        WorkflowRunRow run = requireRun(workspaceId, runId);
        if (!List.of("PENDING", "RUNNING", "WAITING_APPROVAL").contains(run.status)) {
            throw new IllegalArgumentException("工作流运行已结束，无法取消");
        }
        Instant now = Instant.now();
        runMapper.updateStatus(runId, "CANCELLED", run.currentStepIndex == null ? 0 : run.currentStepIndex,
                "已取消", now, now);
        AuditChanges.record("workflow-run", Map.of("status", run.status), Map.of("status", "CANCELLED"));
        return getRun(workspaceId, runId);
    }

    private void submit(long workspaceId, long runId) {
        executor.submit(() -> executeSafely(workspaceId, runId));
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
            String message = Texts.truncate(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(), 900);
            Instant now = Instant.now();
            if (current.currentStepIndex != null) {
                stepMapper.find(runId, current.currentStepIndex).ifPresent(step -> {
                    if ("RUNNING".equals(step.status)) {
                        step.status = "FAILED";
                        step.errorMessage = message;
                        step.finishedAt = now;
                        stepMapper.update(step);
                    }
                });
            }
            runMapper.updateStatus(runId, "FAILED", current.currentStepIndex == null ? 0 : current.currentStepIndex,
                    message, now, now);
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
                runMapper.updateStatus(runId, "COMPLETED", steps.size(), null, now, now);
                return;
            }
            WorkflowRunStepRow step = steps.get(index);
            if (TYPE_APPROVAL.equals(step.stepType)) {
                step.status = "WAITING_APPROVAL";
                stepMapper.update(step);
                runMapper.updateStatus(runId, "WAITING_APPROVAL", index, null, Instant.now(), null);
                return;
            }
            executeAgentStep(run, step, steps);
        }
    }

    private void executeAgentStep(WorkflowRunRow run, WorkflowRunStepRow step, List<WorkflowRunStepRow> steps) {
        Instant now = Instant.now();
        step.status = "RUNNING";
        step.startedAt = now;
        step.errorMessage = null;
        stepMapper.update(step);
        runMapper.updateStatus(run.id, "RUNNING", step.stepIndex, null, now, null);

        Long agentId = step.agentProfileId;
        if (agentId == null) {
            throw new IllegalStateException("Agent 步骤缺少 agentProfileId");
        }
        AgentProfileApi.AgentProfileView agent = agentProfileApi.get(run.workspaceId, agentId);
        if (agent == null || !agent.enabled()) {
            throw new IllegalStateException("Agent 不存在或已停用：" + agentId);
        }
        String prompt = renderPrompt(step.promptText, run.inputText, previousOutput(steps, step.stepIndex));
        SessionView session = chatApi.createSession(run.workspaceId, run.triggeredBy,
                Texts.truncate("工作流「" + run.workflowName + "」· " + step.stepName, 120), agentId);
        step.sessionId = session.id();
        stepMapper.update(step);
        RunView started = chatApi.startRun(run.workspaceId, run.triggeredBy, session.id(), prompt, List.of(), null);
        step.childRunId = started.id();
        stepMapper.update(step);

        long deadline = System.currentTimeMillis() + CHILD_RUN_TIMEOUT_MS;
        while (true) {
            if (System.currentTimeMillis() > deadline) {
                cancelChildQuietly(run, started.id());
                step.status = "FAILED";
                step.errorMessage = "子运行超时（" + (CHILD_RUN_TIMEOUT_MS / 60_000) + " 分钟）";
                step.finishedAt = Instant.now();
                stepMapper.update(step);
                runMapper.updateStatus(run.id, "FAILED", step.stepIndex, step.errorMessage,
                        Instant.now(), Instant.now());
                return;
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
                stepMapper.update(step);
                return;
            }
            RunView current;
            try {
                current = chatApi.getRun(run.workspaceId, run.triggeredBy, started.id());
            } catch (RuntimeException e) {
                step.status = "FAILED";
                step.errorMessage = Texts.truncate("查询子运行失败：" + e.getMessage(), 900);
                step.finishedAt = Instant.now();
                stepMapper.update(step);
                runMapper.updateStatus(run.id, "FAILED", step.stepIndex, step.errorMessage,
                        Instant.now(), Instant.now());
                return;
            }
            String status = current.status();
            if ("COMPLETED".equals(status)) {
                step.status = "COMPLETED";
                step.outputText = lastAssistantMessage(run, session.id(), started.id());
                step.finishedAt = Instant.now();
                stepMapper.update(step);
                runMapper.updateStatus(run.id, "RUNNING", step.stepIndex + 1, null, Instant.now(), null);
                return;
            }
            if ("FAILED".equals(status) || "CANCELLED".equals(status)) {
                step.status = status;
                step.errorMessage = Texts.truncate(current.errorMessage() == null ? "子运行" + status
                        : current.errorMessage(), 900);
                step.finishedAt = Instant.now();
                stepMapper.update(step);
                runMapper.updateStatus(run.id, status, step.stepIndex, step.errorMessage,
                        Instant.now(), Instant.now());
                return;
            }
            // QUEUED / RUNNING / WAITING_CONFIRMATION：继续等待
        }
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
            if ("COMPLETED".equals(row.status) && row.outputText != null && !row.outputText.isBlank()) {
                return row.outputText;
            }
        }
        return "";
    }

    static String renderPrompt(String template, String input, String previous) {
        String text = template == null ? "" : template.trim();
        if (text.isEmpty()) {
            return input;
        }
        String rendered = text.replace("{{input}}", input == null ? "" : input)
                .replace("{{previous}}", previous == null ? "" : previous);
        return rendered.isBlank() ? (input == null ? "" : input) : rendered;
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
        executor.shutdownNow();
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

    private List<StepInput> validate(long workspaceId, WorkflowInput input) {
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
        String description = trimToNull(input.description());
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
            if (!TYPE_AGENT.equals(type) && !TYPE_APPROVAL.equals(type)) {
                throw new IllegalArgumentException(prefix + "类型只支持 agent 或 approval");
            }
            Long agentProfileId = step.agentProfileId();
            String prompt = step.prompt() == null ? "" : step.prompt().trim();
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
                if (prompt.length() > MAX_PROMPT_CHARS) {
                    throw new IllegalArgumentException(prefix + "提示词过长（最多 " + MAX_PROMPT_CHARS + " 字符）");
                }
            } else {
                agentProfileId = null;
                prompt = "";
            }
            cleaned.add(new StepInput(stepName, type, agentProfileId, prompt));
        }
        return cleaned;
    }

    private WorkflowView toView(WorkflowDefinitionRow row) {
        return new WorkflowView(row.id, row.name, row.description == null ? "" : row.description,
                parseSteps(row.stepsJson), Boolean.TRUE.equals(row.enabled),
                row.createdBy == null ? 0L : row.createdBy, row.createdAt, row.updatedAt);
    }

    private WorkflowRunView toRunView(WorkflowRunRow run, List<WorkflowRunStepRow> steps) {
        List<RunStepView> views = steps.stream().map(step -> new RunStepView(step.stepIndex, step.stepName,
                step.stepType, step.agentProfileId, step.promptText, step.status, step.sessionId, step.childRunId,
                step.outputText, step.errorMessage, step.startedAt, step.finishedAt)).toList();
        return new WorkflowRunView(run.id, run.workflowId, run.workflowName, run.triggeredBy, run.inputText,
                run.status, run.currentStepIndex == null ? 0 : run.currentStepIndex, run.errorMessage,
                run.createdAt, run.updatedAt, run.finishedAt, views);
    }

    private static String serializeSteps(List<StepInput> steps) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (StepInput step : steps) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", step.name());
            item.put("type", step.type());
            item.put("agentProfileId", step.agentProfileId());
            item.put("prompt", step.prompt());
            out.add(item);
        }
        return Json.stringify(out);
    }

    static List<StepView> parseSteps(String json) {
        List<StepView> out = new ArrayList<>();
        if (json == null || json.isBlank()) {
            return out;
        }
        try {
            JsonNode root = Json.mapper().readTree(json);
            if (root == null || !root.isArray()) {
                return out;
            }
            int index = 0;
            for (JsonNode item : root) {
                Long agentId = item.has("agentProfileId") && item.get("agentProfileId").isNumber()
                        ? item.get("agentProfileId").asLong() : null;
                out.add(new StepView(index++, item.path("name").asText(""), item.path("type").asText(""),
                        agentId, item.path("prompt").asText("")));
            }
        } catch (Exception e) {
            throw new IllegalStateException("工作流步骤配置损坏", e);
        }
        return out;
    }

    private static Map<String, Object> snapshot(WorkflowView view) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("name", view.name());
        map.put("description", view.description());
        map.put("enabled", view.enabled());
        map.put("steps", view.steps().size());
        return map;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
