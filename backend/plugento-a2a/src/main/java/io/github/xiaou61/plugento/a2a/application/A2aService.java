package io.github.xiaou61.plugento.a2a.application;

import io.github.xiaou61.plugento.a2a.persistence.A2aTaskMapper;
import io.github.xiaou61.plugento.a2a.persistence.A2aTaskRow;
import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.a2a.A2aApi;
import io.github.xiaou61.plugento.kernel.api.a2a.A2aException;
import io.github.xiaou61.plugento.kernel.api.acl.AclApi;
import io.github.xiaou61.plugento.kernel.api.admin.AgentProfileApi;
import io.github.xiaou61.plugento.kernel.api.chat.AccessDeniedException;
import io.github.xiaou61.plugento.kernel.api.chat.ChatApi;
import io.github.xiaou61.plugento.kernel.api.chat.MessageView;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.chat.QuotaExceededException;
import io.github.xiaou61.plugento.kernel.api.chat.RunStreamEvent;
import io.github.xiaou61.plugento.kernel.api.chat.RunSubscription;
import io.github.xiaou61.plugento.kernel.api.chat.RunView;
import io.github.xiaou61.plugento.kernel.api.chat.SessionDetail;
import io.github.xiaou61.plugento.kernel.api.chat.SessionView;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.common.RateLimitExceededException;
import io.github.xiaou61.plugento.kernel.api.files.FileApi;
import io.github.xiaou61.plugento.kernel.api.files.FileView;
import io.github.xiaou61.plugento.kernel.api.files.StoredFile;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import io.github.xiaou61.plugento.kernel.api.workflow.WorkflowApi;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * A2A v1.0 服务端与任务编排（ADR-0099）：
 * 出站暴露工作区启用中的 Agent / 工作流（Agent Card 含 JWS 签名与 JWKS），HTTP+JSON 操作
 * SendMessage / SendStreamingMessage / GetTask / ListTasks / CancelTask / SubscribeToTask；
 * Task 映射普通 Run（agent-{id}）或工作流运行（workflow-{id}），Artifact 映射最终回答与 Run 产物文件。
 */
@Service
public class A2aService implements A2aApi {

    public static final String TASK_STATE_SUBMITTED = "TASK_STATE_SUBMITTED";
    public static final String TASK_STATE_WORKING = "TASK_STATE_WORKING";
    public static final String TASK_STATE_COMPLETED = "TASK_STATE_COMPLETED";
    public static final String TASK_STATE_FAILED = "TASK_STATE_FAILED";
    public static final String TASK_STATE_CANCELED = "TASK_STATE_CANCELED";
    public static final String TASK_STATE_INPUT_REQUIRED = "TASK_STATE_INPUT_REQUIRED";
    public static final String TASK_STATE_AUTH_REQUIRED = "TASK_STATE_AUTH_REQUIRED";
    public static final String TASK_STATE_REJECTED = "TASK_STATE_REJECTED";

    private static final Set<String> ALL_STATES = Set.of(TASK_STATE_SUBMITTED, TASK_STATE_WORKING,
            TASK_STATE_COMPLETED, TASK_STATE_FAILED, TASK_STATE_CANCELED, TASK_STATE_INPUT_REQUIRED,
            TASK_STATE_AUTH_REQUIRED, TASK_STATE_REJECTED);
    private static final Set<String> TERMINAL_STATES = Set.of(TASK_STATE_COMPLETED, TASK_STATE_FAILED,
            TASK_STATE_CANCELED, TASK_STATE_REJECTED);
    private static final Set<String> INTERRUPTED_STATES = Set.of(TASK_STATE_INPUT_REQUIRED,
            TASK_STATE_AUTH_REQUIRED);
    private static final int MAX_MESSAGE_CHARS = 32000;
    private static final int DEFAULT_HISTORY_LIMIT = 20;
    private static final long MAX_INLINE_ARTIFACT_BYTES = 1024 * 1024;
    private static final String TYPE_AGENT = "AGENT";
    private static final String TYPE_WORKFLOW = "WORKFLOW";

    private record Target(String key, String type, long id, String name, String description, List<String> tags) {}

    private final A2aTaskMapper taskMapper;
    private final A2aRemoteAgentService remoteAgentService;
    private final A2aCardSignatureService signatureService;
    private final ChatApi chatApi;
    private final AgentProfileApi agentProfileApi;
    private final AclApi aclApi;
    private final FileApi fileApi;
    private final PlatformSettingsApi settingsApi;
    private final ObjectProvider<WorkflowApi> workflowApiProvider;

    public A2aService(A2aTaskMapper taskMapper, A2aRemoteAgentService remoteAgentService,
            A2aCardSignatureService signatureService, ChatApi chatApi, AgentProfileApi agentProfileApi,
            AclApi aclApi, FileApi fileApi, PlatformSettingsApi settingsApi,
            ObjectProvider<WorkflowApi> workflowApiProvider) {
        this.taskMapper = taskMapper;
        this.remoteAgentService = remoteAgentService;
        this.signatureService = signatureService;
        this.chatApi = chatApi;
        this.agentProfileApi = agentProfileApi;
        this.aclApi = aclApi;
        this.fileApi = fileApi;
        this.settingsApi = settingsApi;
        this.workflowApiProvider = workflowApiProvider;
    }

    // ---------- Agent Card ----------

    @Override
    public Map<String, Object> defaultAgentCard(long workspaceId, String baseUrl) {
        Target target = defaultTarget(workspaceId);
        if (target == null) {
            throw new NotFoundException("没有可暴露的 A2A Agent（请先启用至少一个 Agent）");
        }
        return signatureService.sign(buildCard(target, baseUrl), baseUrl);
    }

    @Override
    public Map<String, Object> agentCard(long workspaceId, String targetKey, String baseUrl) {
        Target target = requireTarget(workspaceId, targetKey);
        return signatureService.sign(buildCard(target, baseUrl), baseUrl);
    }

    @Override
    public Map<String, Object> jwks() {
        return signatureService.jwks();
    }

    @Override
    public List<ExposedTargetView> listExposedTargets(long workspaceId) {
        String defaultKey = defaultTarget(workspaceId) == null ? null : defaultTarget(workspaceId).key();
        List<ExposedTargetView> out = new ArrayList<>();
        for (Target target : exposedTargets(workspaceId)) {
            out.add(new ExposedTargetView(target.key(), target.type(), target.id(), target.name(),
                    target.description(), target.key().equals(defaultKey),
                    "/api/v1/a2a/agent-cards/" + target.key()));
        }
        return out;
    }

    @Override
    public void requireSupportedVersion(String version) {
        String value = version == null ? "" : version.trim();
        if (!PROTOCOL_VERSION.equals(value)) {
            throw new A2aException(400, "VERSION_NOT_SUPPORTED",
                    "不支持的 A2A 协议版本：" + (value.isEmpty() ? "（空，按 0.3 不支持处理）" : value)
                            + "；本服务仅支持 " + PROTOCOL_VERSION);
        }
    }

    // ---------- 协议操作 ----------

    @Override
    public Map<String, Object> sendMessage(long workspaceId, long userId, String userRole,
            Map<String, Object> request, long waitMillis, String baseUrl) {
        if (request == null) {
            throw new A2aException(400, "INVALID_ARGUMENT", "请求体不能为空");
        }
        Map<String, Object> message = A2aJson.map(request.get("message"));
        if (message == null) {
            throw new A2aException(400, "INVALID_ARGUMENT", "缺少 message");
        }
        String role = A2aJson.textOrEmpty(message, "role");
        if (!role.isEmpty() && !"ROLE_USER".equals(role)) {
            throw new A2aException(400, "INVALID_ARGUMENT", "message.role 必须为 ROLE_USER");
        }
        String messageId = Utils.trimToNull(A2aJson.text(message, "messageId"));
        if (messageId == null) {
            messageId = UUID.randomUUID().toString();
        }
        if (messageId.length() > 128) {
            throw new A2aException(400, "INVALID_ARGUMENT", "message.messageId 过长（最多 128 字符）");
        }
        String text = extractMessageText(message);
        String tenant = Utils.trimToNull(A2aJson.text(request, "tenant"));
        String taskId = Utils.trimToNull(A2aJson.text(message, "taskId"));
        String contextId = Utils.trimToNull(A2aJson.text(message, "contextId"));
        if (contextId != null && contextId.length() > 64) {
            throw new A2aException(400, "INVALID_ARGUMENT", "message.contextId 过长（最多 64 字符）");
        }
        if (tenant != null && tenant.length() > 200) {
            throw new A2aException(400, "INVALID_ARGUMENT", "tenant 过长（最多 200 字符）");
        }
        Map<String, Object> configuration = A2aJson.map(request.get("configuration"));
        boolean returnImmediately = Boolean.TRUE.equals(A2aJson.bool(configuration, "returnImmediately"));
        Integer configuredHistory = configuration == null ? null : A2aJson.intValue(configuration.get("historyLength"));
        if (configuredHistory != null && configuredHistory < 0) {
            throw new A2aException(400, "INVALID_ARGUMENT", "configuration.historyLength 不能为负数");
        }
        int responseHistory = configuredHistory == null ? 0 : configuredHistory;

        // 幂等：同一 messageId 重复发送（无 taskId）返回已创建的任务
        if (taskId == null) {
            Optional<A2aTaskRow> existing = taskMapper.findByMessageId(workspaceId, messageId);
            if (existing.isPresent()) {
                if (existing.get().createdBy == null || existing.get().createdBy != userId) {
                    throw new A2aException(400, "INVALID_ARGUMENT", "messageId 已被占用，请更换 messageId");
                }
                A2aTaskRow synced = syncTask(existing.get());
                return Map.of("task", buildTaskJson(synced, responseHistory, true, baseUrl));
            }
        }

        A2aTaskRow row;
        if (taskId != null) {
            row = continueTask(workspaceId, userId, userRole, tenant, contextId, taskId, text);
        } else {
            row = createTask(workspaceId, userId, userRole, tenant, contextId, messageId, text);
        }
        long deadline = waitMillis > 0 && !returnImmediately ? System.currentTimeMillis() + waitMillis : 0L;
        if (deadline > 0) {
            while (System.currentTimeMillis() < deadline) {
                syncTask(row);
                if (isTerminal(row.status) || isInterrupted(row.status)) {
                    break;
                }
                sleepQuietly(150);
            }
            syncTask(row);
        }
        return Map.of("task", buildTaskJson(row, responseHistory, true, baseUrl));
    }

    private A2aTaskRow continueTask(long workspaceId, long userId, String userRole, String tenant, String contextId,
            String taskId, String text) {
        A2aTaskRow row = requireUserTask(workspaceId, userId, taskId);
        syncTask(row);
        if (isTerminal(row.status)) {
            throw new A2aException(400, "UNSUPPORTED_OPERATION", "任务已结束，不能继续发送消息");
        }
        if (tenant != null && !tenant.equals(row.targetKey())) {
            throw new A2aException(400, "INVALID_ARGUMENT", "tenant 与任务目标不一致");
        }
        if (contextId != null && !contextId.equals(row.contextId)) {
            throw new A2aException(400, "INVALID_ARGUMENT", "contextId 与任务上下文不一致");
        }
        if (TYPE_WORKFLOW.equals(row.targetType)) {
            throw new A2aException(400, "UNSUPPORTED_OPERATION", "工作流目标不支持多轮任务");
        }
        Target target = requireTarget(workspaceId, row.targetKey());
        requireAgentAccess(workspaceId, userId, userRole, target);
        if (row.sessionId == null) {
            throw new A2aException(500, "INTERNAL", "任务缺少会话映射");
        }
        RunView run;
        try {
            run = chatApi.startRun(workspaceId, userId, row.sessionId, text, List.of(), null);
        } catch (RuntimeException e) {
            throw mapStartFailure(workspaceId, row.sessionId, e);
        }
        row.runId = run.id();
        row.status = mapRunStatus(run.status());
        row.outputText = null;
        row.errorMessage = null;
        row.updatedAt = Instant.now();
        taskMapper.update(row);
        return row;
    }

    private A2aTaskRow createTask(long workspaceId, long userId, String userRole, String tenant, String contextId,
            String messageId, String text) {
        Target target;
        if (tenant != null) {
            target = requireTarget(workspaceId, tenant);
        } else if (contextId != null) {
            A2aTaskRow ctxTask = taskMapper.findLatestByContext(workspaceId, userId, contextId).orElse(null);
            target = ctxTask != null ? requireTarget(workspaceId, ctxTask.targetKey()) : requireDefaultTarget(workspaceId);
        } else {
            target = requireDefaultTarget(workspaceId);
        }
        if (TYPE_AGENT.equals(target.type())) {
            requireAgentAccess(workspaceId, userId, userRole, target);
        }
        A2aTaskRow ctxTask = contextId == null ? null
                : taskMapper.findLatestByContext(workspaceId, userId, contextId).orElse(null);
        String resolvedContext = contextId != null ? contextId : UUID.randomUUID().toString();
        Instant now = Instant.now();
        A2aTaskRow row = new A2aTaskRow();
        row.workspaceId = workspaceId;
        row.taskId = UUID.randomUUID().toString();
        row.contextId = resolvedContext;
        row.messageId = messageId;
        row.targetType = target.type();
        row.targetId = target.id();
        row.status = TASK_STATE_SUBMITTED;
        row.inputText = text;
        row.createdBy = userId;
        row.createdAt = now;
        row.updatedAt = now;
        boolean createdSession = false;
        Long sessionId = null;
        if (TYPE_AGENT.equals(target.type())) {
            if (ctxTask != null && TYPE_AGENT.equals(ctxTask.targetType) && ctxTask.sessionId != null
                    && target.id() == ctxTask.targetId) {
                sessionId = ctxTask.sessionId;
            } else {
                SessionView session = chatApi.createSession(workspaceId, userId,
                        Utils.truncate("A2A · " + target.name(), 200), target.id());
                sessionId = session.id();
                createdSession = true;
            }
            row.sessionId = sessionId;
        }
        try {
            taskMapper.insert(row);
        } catch (RuntimeException e) {
            if (createdSession && sessionId != null) {
                deleteSessionQuietly(workspaceId, userId, sessionId);
            }
            Optional<A2aTaskRow> existing = taskMapper.findByMessageId(workspaceId, messageId);
            if (existing.isPresent() && existing.get().createdBy != null && existing.get().createdBy == userId) {
                return syncTask(existing.get());
            }
            throw new A2aException(500, "INTERNAL", "保存 A2A 任务失败：" + Utils.errorMessage(e, 200));
        }
        try {
            if (TYPE_AGENT.equals(target.type())) {
                RunView run = chatApi.startRun(workspaceId, userId, sessionId, text, List.of(), null);
                row.runId = run.id();
                row.status = mapRunStatus(run.status());
            } else {
                WorkflowApi workflowApi = workflowApiProvider.getIfAvailable();
                if (workflowApi == null) {
                    throw new IllegalStateException("工作流模块未启用");
                }
                WorkflowApi.WorkflowRunView run = workflowApi.startRun(workspaceId, userId, target.id(), text);
                row.workflowRunId = run.id();
                row.status = mapWorkflowStatus(run.status());
            }
            row.updatedAt = Instant.now();
            taskMapper.update(row);
            return row;
        } catch (RuntimeException e) {
            taskMapper.deleteById(row.id);
            if (createdSession && sessionId != null) {
                deleteSessionQuietly(workspaceId, userId, sessionId);
            }
            throw mapStartFailure(workspaceId, sessionId, e);
        }
    }

    private void deleteSessionQuietly(long workspaceId, long userId, long sessionId) {
        try {
            chatApi.deleteSession(workspaceId, userId, sessionId);
        } catch (RuntimeException ignored) {
            // 清理失败不影响错误返回
        }
    }

    private A2aException mapStartFailure(long workspaceId, Long sessionId, RuntimeException e) {
        if (e instanceof A2aException a2a) {
            return a2a;
        }
        if (e instanceof QuotaExceededException || e instanceof RateLimitExceededException) {
            return new A2aException(429, "RESOURCE_EXHAUSTED", Utils.errorMessage(e, 400));
        }
        if (e instanceof NotFoundException) {
            return new A2aException(404, "NOT_FOUND", Utils.errorMessage(e, 400));
        }
        if (e instanceof AccessDeniedException) {
            return new A2aException(403, "PERMISSION_DENIED", Utils.errorMessage(e, 400));
        }
        if (e instanceof IllegalArgumentException) {
            return new A2aException(400, "INVALID_ARGUMENT", Utils.errorMessage(e, 400));
        }
        return new A2aException(500, "INTERNAL", "启动任务失败：" + Utils.errorMessage(e, 300));
    }

    private String extractMessageText(Map<String, Object> message) {
        List<Object> parts = A2aJson.list(message.get("parts"));
        if (parts == null || parts.isEmpty()) {
            throw new A2aException(400, "INVALID_ARGUMENT", "message.parts 不能为空");
        }
        List<String> texts = new ArrayList<>();
        for (Object item : parts) {
            Map<String, Object> part = A2aJson.map(item);
            if (part == null) {
                throw new A2aException(400, "INVALID_ARGUMENT", "message.parts 中的元素必须是对象");
            }
            int contentFields = 0;
            if (part.containsKey("text")) {
                contentFields++;
            }
            if (part.containsKey("raw")) {
                contentFields++;
            }
            if (part.containsKey("url")) {
                contentFields++;
            }
            if (part.containsKey("data")) {
                contentFields++;
            }
            if (contentFields != 1) {
                throw new A2aException(400, "INVALID_ARGUMENT",
                        "Part 必须且只能包含 text/raw/url/data 之一");
            }
            if (part.containsKey("text")) {
                Object value = part.get("text");
                if (!(value instanceof String s)) {
                    throw new A2aException(400, "INVALID_ARGUMENT", "Part.text 必须是字符串");
                }
                if (!s.isEmpty()) {
                    texts.add(s);
                }
            } else if (part.containsKey("data")) {
                texts.add(Utils.stringify(part.get("data")));
            } else {
                throw new A2aException(400, "CONTENT_TYPE_NOT_SUPPORTED",
                        "当前仅支持 text 或 data 消息部分（不支持 raw/url 输入）");
            }
        }
        String text = String.join("\n", texts).trim();
        if (text.isEmpty()) {
            throw new A2aException(400, "INVALID_ARGUMENT", "消息内容不能为空");
        }
        if (text.length() > MAX_MESSAGE_CHARS) {
            throw new A2aException(400, "INVALID_ARGUMENT", "消息内容过长（最多 " + MAX_MESSAGE_CHARS + " 字符）");
        }
        return text;
    }

    @Override
    public Map<String, Object> getTask(long workspaceId, long userId, String taskId, Integer historyLength,
            String baseUrl) {
        if (historyLength != null && historyLength < 0) {
            throw new A2aException(400, "INVALID_ARGUMENT", "historyLength 不能为负数");
        }
        A2aTaskRow row = requireUserTask(workspaceId, userId, taskId);
        syncTask(row);
        int history = historyLength == null ? DEFAULT_HISTORY_LIMIT : historyLength;
        return buildTaskJson(row, history, true, baseUrl);
    }

    @Override
    public Map<String, Object> listTasks(long workspaceId, long userId, Map<String, String> params,
            String baseUrl) {
        Map<String, String> query = params == null ? Map.of() : params;
        String contextId = Utils.trimToNull(query.get("contextId"));
        String status = Utils.trimToNull(query.get("status"));
        if (status != null && !ALL_STATES.contains(status)) {
            throw new A2aException(400, "INVALID_ARGUMENT", "status 不合法：" + status);
        }
        Integer pageSize = parseIntParam(query.get("pageSize"), "pageSize");
        if (pageSize != null && (pageSize < 1 || pageSize > 100)) {
            throw new A2aException(400, "INVALID_ARGUMENT", "pageSize 需在 1~100 之间");
        }
        int limit = pageSize == null ? 50 : pageSize;
        Integer historyLength = parseIntParam(query.get("historyLength"), "historyLength");
        if (historyLength != null && historyLength < 0) {
            throw new A2aException(400, "INVALID_ARGUMENT", "historyLength 不能为负数");
        }
        Instant updatedAfter = null;
        String statusAfter = Utils.trimToNull(query.get("statusTimestampAfter"));
        if (statusAfter != null) {
            try {
                updatedAfter = Instant.parse(statusAfter);
            } catch (DateTimeParseException e) {
                throw new A2aException(400, "INVALID_ARGUMENT", "statusTimestampAfter 需为 ISO-8601 时间");
            }
        }
        boolean includeArtifacts = "true".equalsIgnoreCase(Utils.trimToNull(query.get("includeArtifacts")));
        Instant cursorUpdatedAt = null;
        Long cursorId = null;
        String token = Utils.trimToNull(query.get("pageToken"));
        if (token != null) {
            long[] cursor = decodeCursor(token);
            cursorUpdatedAt = Instant.ofEpochMilli(cursor[0]);
            cursorId = cursor[1];
        }
        for (A2aTaskRow active : taskMapper.listNonTerminalByUser(workspaceId, userId)) {
            syncTask(active);
        }
        List<A2aTaskRow> rows = taskMapper.listForUser(workspaceId, userId, contextId, status, updatedAfter,
                cursorUpdatedAt, cursorId, limit + 1);
        boolean hasMore = rows.size() > limit;
        List<A2aTaskRow> page = hasMore ? rows.subList(0, limit) : rows;
        long total = taskMapper.countForUser(workspaceId, userId, contextId, status, updatedAfter);
        String nextPageToken = "";
        if (hasMore && !page.isEmpty()) {
            A2aTaskRow last = page.get(page.size() - 1);
            nextPageToken = encodeCursor(last.updatedAt == null ? Instant.EPOCH : last.updatedAt, last.id);
        }
        int history = historyLength == null ? 0 : historyLength;
        List<Object> tasks = new ArrayList<>();
        for (A2aTaskRow row : page) {
            tasks.add(buildTaskJson(row, history, includeArtifacts, baseUrl));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tasks", tasks);
        out.put("nextPageToken", nextPageToken);
        out.put("pageSize", limit);
        out.put("totalSize", total);
        return out;
    }

    @Override
    public Map<String, Object> cancelTask(long workspaceId, long userId, String taskId, String baseUrl) {
        A2aTaskRow row = requireUserTask(workspaceId, userId, taskId);
        syncTask(row);
        if (isTerminal(row.status)) {
            throw new A2aException(400, "TASK_NOT_CANCELABLE", "任务已处于终态，无法取消：" + row.status);
        }
        try {
            if (TYPE_AGENT.equals(row.targetType)) {
                if (row.runId != null) {
                    chatApi.cancelRun(workspaceId, row.createdBy, row.runId);
                }
            } else if (TYPE_WORKFLOW.equals(row.targetType) && row.workflowRunId != null) {
                WorkflowApi workflowApi = workflowApiProvider.getIfAvailable();
                if (workflowApi != null) {
                    workflowApi.cancelRun(workspaceId, row.createdBy, row.workflowRunId);
                }
            }
        } catch (NotFoundException e) {
            // 底层运行已不存在：按当前状态返回
        } catch (AccessDeniedException e) {
            throw new A2aException(403, "PERMISSION_DENIED", Utils.errorMessage(e, 300));
        }
        syncTask(row);
        return buildTaskJson(row, 0, true, baseUrl);
    }

    @Override
    public Map<String, Object> prepareTaskSubscription(long workspaceId, long userId, String taskId,
            String baseUrl) {
        A2aTaskRow row = requireUserTask(workspaceId, userId, taskId);
        syncTask(row);
        if (isTerminal(row.status)) {
            throw new A2aException(400, "UNSUPPORTED_OPERATION", "任务已处于终态，无法订阅更新：" + row.status);
        }
        return buildTaskJson(row, 0, true, baseUrl);
    }

    @Override
    public void streamTaskUpdates(long workspaceId, long userId, String taskId, String baseUrl,
            Consumer<Map<String, Object>> onEvent, BooleanSupplier cancelled) {
        A2aTaskRow row = requireUserTask(workspaceId, userId, taskId);
        syncTask(row);
        if (isTerminal(row.status) || isInterrupted(row.status)) {
            emitTerminal(row, baseUrl, onEvent);
            return;
        }
        if (TYPE_AGENT.equals(row.targetType) && row.runId != null) {
            streamAgentRun(row, baseUrl, onEvent, cancelled);
        } else {
            streamByPolling(row, baseUrl, onEvent, cancelled);
        }
    }

    private void streamAgentRun(A2aTaskRow row, String baseUrl, Consumer<Map<String, Object>> onEvent,
            BooleanSupplier cancelled) {
        long runId = row.runId;
        RunView first;
        try {
            first = chatApi.getRun(row.workspaceId, row.createdBy, runId);
        } catch (RuntimeException e) {
            syncTask(row);
            emitTerminal(row, baseUrl, onEvent);
            return;
        }
        String initialState = mapRunStatus(first.status());
        if (isTerminal(initialState) || TASK_STATE_INPUT_REQUIRED.equals(initialState)) {
            syncTask(row);
            emitTerminal(row, baseUrl, onEvent);
            return;
        }
        CountDownLatch finished = new CountDownLatch(1);
        AtomicReference<RunSubscription> subscriptionRef = new AtomicReference<>();
        try {
            RunSubscription subscription = chatApi.subscribeRun(row.workspaceId, row.createdBy, runId, 0, event -> {
                handleRunStreamEvent(row, event, onEvent, finished);
            });
            subscriptionRef.set(subscription);
            int pollCount = 0;
            while (true) {
                if (cancelled != null && cancelled.getAsBoolean()) {
                    return;
                }
                if (finished.await(150, TimeUnit.MILLISECONDS)) {
                    break;
                }
                pollCount++;
                if (pollCount % 3 == 0) {
                    try {
                        RunView current = chatApi.getRun(row.workspaceId, row.createdBy, runId);
                        if (TASK_STATE_INPUT_REQUIRED.equals(mapRunStatus(current.status()))) {
                            syncTask(row);
                            emitTerminal(row, baseUrl, onEvent);
                            return;
                        }
                    } catch (RuntimeException ignored) {
                        // 查询失败继续等待事件
                    }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        } finally {
            RunSubscription subscription = subscriptionRef.get();
            if (subscription != null) {
                try {
                    subscription.close();
                } catch (RuntimeException ignored) {
                    // ignore
                }
            }
        }
        syncTask(row);
        emitTerminal(row, baseUrl, onEvent);
    }

    private void handleRunStreamEvent(A2aTaskRow row, RunStreamEvent event, Consumer<Map<String, Object>> onEvent,
            CountDownLatch finished) {
        if (event == null || event.type() == null) {
            return;
        }
        if ("message.delta".equals(event.type())) {
            String delta = A2aJson.text(event.data(), "text");
            if (delta != null && !delta.isEmpty()) {
                onEvent.accept(Map.of("artifactUpdate",
                        artifactUpdateEvent(row, row.taskId + ":answer", "answer", delta, true, false)));
            }
            return;
        }
        if ("run.finished".equals(event.type())) {
            finished.countDown();
        }
    }

    private void streamByPolling(A2aTaskRow row, String baseUrl, Consumer<Map<String, Object>> onEvent,
            BooleanSupplier cancelled) {
        String lastEmitted = null;
        while (true) {
            if (cancelled != null && cancelled.getAsBoolean()) {
                return;
            }
            syncTask(row);
            String state = row.status;
            if (!state.equals(lastEmitted)) {
                Map<String, Object> statusUpdate = statusUpdateEvent(row, state, statusMessage(row));
                onEvent.accept(Map.of("statusUpdate", statusUpdate));
                lastEmitted = state;
            }
            if (isTerminal(state) || isInterrupted(state)) {
                onEvent.accept(Map.of("task", buildTaskJson(row, 0, true, baseUrl)));
                return;
            }
            sleepQuietly(400);
        }
    }

    private void emitTerminal(A2aTaskRow row, String baseUrl, Consumer<Map<String, Object>> onEvent) {
        Map<String, Object> statusUpdate = statusUpdateEvent(row, row.status, statusMessage(row));
        onEvent.accept(Map.of("statusUpdate", statusUpdate));
        onEvent.accept(Map.of("task", buildTaskJson(row, 0, true, baseUrl)));
    }

    // ---------- 任务同步与视图 ----------

    private A2aTaskRow requireUserTask(long workspaceId, long userId, String taskId) {
        if (taskId == null || taskId.isBlank()) {
            throw new A2aException(400, "INVALID_ARGUMENT", "缺少任务 ID");
        }
        A2aTaskRow row = taskMapper.findByTaskId(workspaceId, taskId).orElse(null);
        if (row == null || row.createdBy == null || row.createdBy != userId) {
            throw new A2aException(404, "TASK_NOT_FOUND", "任务不存在或无权访问：" + taskId);
        }
        return row;
    }

    private A2aTaskRow syncTask(A2aTaskRow row) {
        if (row == null) {
            return null;
        }
        if (isTerminal(row.status)) {
            return row;
        }
        String nextState = row.status;
        String output = row.outputText;
        String error = row.errorMessage;
        if (TYPE_AGENT.equals(row.targetType)) {
            if (row.runId == null) {
                nextState = TASK_STATE_SUBMITTED;
            } else {
                try {
                    RunView run = chatApi.getRun(row.workspaceId, row.createdBy, row.runId);
                    nextState = mapRunStatus(run.status());
                    if (TASK_STATE_COMPLETED.equals(nextState)) {
                        String fetched = lastAssistantForRun(row);
                        if (fetched != null) {
                            output = fetched;
                        }
                        error = null;
                    } else if (isTerminal(nextState)) {
                        output = null;
                        error = run.errorMessage();
                    } else if (TASK_STATE_INPUT_REQUIRED.equals(nextState)) {
                        error = "任务等待人工确认：请在 Plugento 工作台处理工具确认后继续";
                    } else {
                        error = null;
                    }
                } catch (RuntimeException e) {
                    nextState = TASK_STATE_FAILED;
                    output = null;
                    error = "查询运行失败：" + Utils.errorMessage(e, 300);
                }
            }
        } else {
            if (row.workflowRunId == null) {
                nextState = TASK_STATE_SUBMITTED;
            } else {
                WorkflowApi workflowApi = workflowApiProvider.getIfAvailable();
                if (workflowApi == null) {
                    nextState = TASK_STATE_FAILED;
                    error = "工作流模块未启用";
                } else {
                    try {
                        WorkflowApi.WorkflowRunView run = workflowApi.getRun(row.workspaceId, row.workflowRunId);
                        nextState = mapWorkflowStatus(run.status());
                        if (TASK_STATE_COMPLETED.equals(nextState)) {
                            output = lastWorkflowOutput(run);
                            error = null;
                        } else if (isTerminal(nextState)) {
                            output = null;
                            error = run.errorMessage();
                        } else if (TASK_STATE_INPUT_REQUIRED.equals(nextState)) {
                            error = "工作流等待人工审批：请在 Plugento 管理端工作流运行页处理审批后继续";
                        } else {
                            error = null;
                        }
                    } catch (RuntimeException e) {
                        nextState = TASK_STATE_FAILED;
                        output = null;
                        error = "查询工作流运行失败：" + Utils.errorMessage(e, 300);
                    }
                }
            }
        }
        String cleanError = error == null ? null : Utils.truncate(error, 1000);
        if (!nextState.equals(row.status) || !java.util.Objects.equals(output, row.outputText)
                || !java.util.Objects.equals(cleanError, row.errorMessage)) {
            row.status = nextState;
            row.outputText = output;
            row.errorMessage = cleanError;
            row.updatedAt = Instant.now();
            taskMapper.update(row);
        }
        return row;
    }

    private String lastAssistantForRun(A2aTaskRow row) {
        if (row.sessionId == null) {
            return null;
        }
        try {
            SessionDetail detail = chatApi.getSession(row.workspaceId, row.createdBy, row.sessionId);
            String last = null;
            for (MessageView message : detail.messages()) {
                if ("ASSISTANT".equals(message.role())
                        && (message.runId() == null || message.runId().equals(row.runId))) {
                    if (message.content() != null) {
                        last = message.content();
                    }
                }
            }
            return last;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String lastWorkflowOutput(WorkflowApi.WorkflowRunView run) {
        if (run == null || run.steps() == null) {
            return "";
        }
        List<WorkflowApi.RunStepView> steps = run.steps();
        for (int i = steps.size() - 1; i >= 0; i--) {
            WorkflowApi.RunStepView step = steps.get(i);
            if ("COMPLETED".equals(step.status()) && step.output() != null && !step.output().isBlank()) {
                return step.output();
            }
        }
        return "";
    }

    private Map<String, Object> buildTaskJson(A2aTaskRow row, int historyLimit, boolean includeArtifacts,
            String baseUrl) {
        Map<String, Object> task = new LinkedHashMap<>();
        task.put("id", row.taskId);
        task.put("contextId", row.contextId);
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("state", row.status);
        String messageText = statusMessage(row);
        if (messageText != null) {
            status.put("message", message(row.taskId + ":status", "ROLE_AGENT", row.contextId, row.taskId,
                    messageText));
        }
        if (row.updatedAt != null) {
            status.put("timestamp", row.updatedAt.toString());
        }
        task.put("status", status);
        if (includeArtifacts) {
            task.put("artifacts", buildArtifacts(row, baseUrl));
        }
        if (historyLimit > 0) {
            List<Object> history = buildHistory(row, historyLimit);
            if (!history.isEmpty()) {
                task.put("history", history);
            }
        }
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("targetKey", row.targetKey());
        metadata.put("targetType", row.targetType);
        metadata.put("targetId", row.targetId);
        metadata.put("runId", row.runId);
        metadata.put("workflowRunId", row.workflowRunId);
        metadata.put("sessionId", row.sessionId);
        task.put("metadata", A2aJson.withoutNulls(metadata));
        return task;
    }

    private String statusMessage(A2aTaskRow row) {
        if (TASK_STATE_INPUT_REQUIRED.equals(row.status) || TASK_STATE_AUTH_REQUIRED.equals(row.status)) {
            return row.errorMessage == null || row.errorMessage.isBlank() ? "任务需要人工输入后继续" : row.errorMessage;
        }
        if (TASK_STATE_FAILED.equals(row.status)) {
            return row.errorMessage == null || row.errorMessage.isBlank() ? "任务失败" : row.errorMessage;
        }
        if (TASK_STATE_CANCELED.equals(row.status)) {
            return row.errorMessage == null || row.errorMessage.isBlank() ? "任务已取消" : row.errorMessage;
        }
        if (TASK_STATE_REJECTED.equals(row.status)) {
            return row.errorMessage == null || row.errorMessage.isBlank() ? "任务被拒绝" : row.errorMessage;
        }
        return null;
    }

    private Map<String, Object> statusUpdateEvent(A2aTaskRow row, String state, String messageText) {
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("state", state);
        if (messageText != null) {
            status.put("message", message(row.taskId + ":status", "ROLE_AGENT", row.contextId, row.taskId,
                    messageText));
        }
        if (row.updatedAt != null) {
            status.put("timestamp", row.updatedAt.toString());
        }
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("taskId", row.taskId);
        event.put("contextId", row.contextId);
        event.put("status", status);
        return event;
    }

    private Map<String, Object> artifactUpdateEvent(A2aTaskRow row, String artifactId, String name, String text,
            boolean append, boolean lastChunk) {
        Map<String, Object> artifact = new LinkedHashMap<>();
        artifact.put("artifactId", artifactId);
        artifact.put("name", name);
        artifact.put("parts", List.of(Map.of("text", text)));
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("taskId", row.taskId);
        event.put("contextId", row.contextId);
        event.put("artifact", artifact);
        event.put("append", append);
        event.put("lastChunk", lastChunk);
        return event;
    }

    private List<Object> buildArtifacts(A2aTaskRow row, String baseUrl) {
        List<Object> artifacts = new ArrayList<>();
        if (TASK_STATE_COMPLETED.equals(row.status) && row.outputText != null && !row.outputText.isBlank()) {
            Map<String, Object> artifact = new LinkedHashMap<>();
            artifact.put("artifactId", row.taskId + ":answer");
            artifact.put("name", "answer");
            artifact.put("parts", List.of(Map.of("text", row.outputText)));
            artifacts.add(artifact);
        }
        for (Long runId : collectRunIds(row)) {
            List<FileView> files;
            try {
                files = chatApi.listRunArtifacts(row.workspaceId, row.createdBy, runId);
            } catch (RuntimeException e) {
                continue;
            }
            for (FileView file : files) {
                Map<String, Object> part = new LinkedHashMap<>();
                if (file.size() <= MAX_INLINE_ARTIFACT_BYTES) {
                    try {
                        StoredFile stored = fileApi.download(row.workspaceId, row.createdBy, file.id());
                        part.put("raw", Base64.getEncoder().encodeToString(stored.content()));
                    } catch (RuntimeException e) {
                        part.put("text", "[产物文件无法读取：" + file.name() + "]");
                    }
                } else if (baseUrl != null && !baseUrl.isBlank()) {
                    part.put("url", trimTrailingSlash(baseUrl) + "/api/v1/files/" + file.id() + "/content");
                } else {
                    part.put("text", "[产物文件过大（" + file.size() + " 字节）：" + file.name() + "]");
                }
                if (file.mimeType() != null && !file.mimeType().isBlank()) {
                    part.put("mediaType", file.mimeType());
                }
                if (file.name() != null && !file.name().isBlank()) {
                    part.put("filename", file.name());
                }
                Map<String, Object> artifact = new LinkedHashMap<>();
                artifact.put("artifactId", row.taskId + ":file:" + file.id());
                artifact.put("name", file.name() == null ? "file" : file.name());
                artifact.put("parts", List.of(part));
                Map<String, Object> metadata = new LinkedHashMap<>();
                metadata.put("fileId", file.id());
                metadata.put("size", file.size());
                metadata.put("mimeType", file.mimeType());
                artifact.put("metadata", A2aJson.withoutNulls(metadata));
                artifacts.add(artifact);
            }
        }
        return artifacts;
    }

    private List<Long> collectRunIds(A2aTaskRow row) {
        Set<Long> ids = new LinkedHashSet<>();
        if (TYPE_AGENT.equals(row.targetType)) {
            if (row.runId != null) {
                ids.add(row.runId);
            }
            return new ArrayList<>(ids);
        }
        if (row.workflowRunId != null) {
            WorkflowApi workflowApi = workflowApiProvider.getIfAvailable();
            if (workflowApi != null) {
                try {
                    WorkflowApi.WorkflowRunView run = workflowApi.getRun(row.workspaceId, row.workflowRunId);
                    if (run != null && run.steps() != null) {
                        for (WorkflowApi.RunStepView step : run.steps()) {
                            if ("COMPLETED".equals(step.status()) && step.childRunId() != null
                                    && "agent".equals(step.type())) {
                                ids.add(step.childRunId());
                            }
                            if (step.subSteps() != null) {
                                for (WorkflowApi.RunSubStepView sub : step.subSteps()) {
                                    if ("COMPLETED".equals(sub.status()) && sub.childRunId() != null) {
                                        ids.add(sub.childRunId());
                                    }
                                }
                            }
                        }
                    }
                } catch (RuntimeException ignored) {
                    // 工作流运行不可读时忽略产物收集
                }
            }
        }
        return new ArrayList<>(ids);
    }

    private List<Object> buildHistory(A2aTaskRow row, int limit) {
        List<Map<String, Object>> messages = new ArrayList<>();
        boolean fromSession = false;
        if (TYPE_AGENT.equals(row.targetType) && row.sessionId != null) {
            try {
                SessionDetail detail = chatApi.getSession(row.workspaceId, row.createdBy, row.sessionId);
                for (MessageView message : detail.messages()) {
                    String role;
                    if ("USER".equals(message.role())) {
                        role = "ROLE_USER";
                    } else if ("ASSISTANT".equals(message.role())) {
                        role = "ROLE_AGENT";
                    } else {
                        continue;
                    }
                    if (message.content() == null || message.content().isEmpty()) {
                        continue;
                    }
                    messages.add(message("m-" + message.id(), role, row.contextId, null, message.content()));
                }
                fromSession = !messages.isEmpty();
            } catch (RuntimeException ignored) {
                // 会话不可读时退回输入/输出
            }
        }
        if (!fromSession) {
            if (row.inputText != null && !row.inputText.isBlank()) {
                String messageId = row.messageId == null || row.messageId.isBlank()
                        ? "input-" + row.taskId : row.messageId;
                messages.add(message(messageId, "ROLE_USER", row.contextId, row.taskId, row.inputText));
            }
            if (row.outputText != null && !row.outputText.isBlank()) {
                messages.add(message("output-" + row.taskId, "ROLE_AGENT", row.contextId, row.taskId,
                        row.outputText));
            }
        }
        if (messages.size() > limit) {
            messages = new ArrayList<>(messages.subList(messages.size() - limit, messages.size()));
        }
        return new ArrayList<>(messages);
    }

    private static Map<String, Object> message(String messageId, String role, String contextId, String taskId,
            String text) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("messageId", messageId);
        message.put("role", role);
        if (contextId != null) {
            message.put("contextId", contextId);
        }
        if (taskId != null) {
            message.put("taskId", taskId);
        }
        message.put("parts", List.of(Map.of("text", text)));
        return message;
    }

    // ---------- 目标解析 ----------

    private List<Target> exposedTargets(long workspaceId) {
        List<Target> out = new ArrayList<>();
        for (AgentProfileApi.AgentProfileView agent : agentProfileApi.listEnabled(workspaceId)) {
            if (agent.enabled()) {
                out.add(agentTarget(agent));
            }
        }
        WorkflowApi workflowApi = workflowApiProvider.getIfAvailable();
        if (workflowApi != null && settingsApi.isFeatureEnabled(workspaceId, "workflow")) {
            int page = 1;
            while (true) {
                PageResult<WorkflowApi.WorkflowView> result = workflowApi.listWorkflows(workspaceId,
                        new PageQuery(page, 100));
                for (WorkflowApi.WorkflowView workflow : result.items()) {
                    if (workflow.enabled()) {
                        out.add(workflowTarget(workflow));
                    }
                }
                if ((long) page * 100 >= result.total() || result.items().isEmpty()) {
                    break;
                }
                page++;
            }
        }
        return out;
    }

    private Target defaultTarget(long workspaceId) {
        int configured = settingsApi.getInt(workspaceId, "a2a.defaultAgentProfileId");
        if (configured > 0) {
            try {
                AgentProfileApi.AgentProfileView agent = agentProfileApi.get(workspaceId, configured);
                if (agent != null && agent.enabled()) {
                    return agentTarget(agent);
                }
            } catch (RuntimeException ignored) {
                // 配置的 Agent 不存在时回退默认 Agent
            }
        }
        List<AgentProfileApi.AgentProfileView> agents = agentProfileApi.listEnabled(workspaceId);
        AgentProfileApi.AgentProfileView fallback = null;
        for (AgentProfileApi.AgentProfileView agent : agents) {
            if (!agent.enabled()) {
                continue;
            }
            if (agent.isDefault()) {
                return agentTarget(agent);
            }
            if (fallback == null) {
                fallback = agent;
            }
        }
        return fallback == null ? null : agentTarget(fallback);
    }

    private Target requireDefaultTarget(long workspaceId) {
        Target target = defaultTarget(workspaceId);
        if (target == null) {
            throw new A2aException(404, "NOT_FOUND", "没有可用的 A2A Agent 目标（请先启用至少一个 Agent）");
        }
        return target;
    }

    private Target requireTarget(long workspaceId, String targetKey) {
        if (targetKey == null || targetKey.isBlank()) {
            throw new A2aException(400, "INVALID_ARGUMENT", "缺少 A2A 目标（tenant）");
        }
        int sep = targetKey.indexOf('-');
        if (sep <= 0) {
            throw new A2aException(400, "INVALID_ARGUMENT", "A2A 目标格式无效：" + targetKey);
        }
        String prefix = targetKey.substring(0, sep);
        long id;
        try {
            id = Long.parseLong(targetKey.substring(sep + 1));
        } catch (NumberFormatException e) {
            throw new A2aException(400, "INVALID_ARGUMENT", "A2A 目标格式无效：" + targetKey);
        }
        if ("agent".equals(prefix)) {
            try {
                AgentProfileApi.AgentProfileView agent = agentProfileApi.get(workspaceId, id);
                if (agent == null || !agent.enabled()) {
                    throw new A2aException(404, "NOT_FOUND", "A2A 目标不存在或已停用：" + targetKey);
                }
                return agentTarget(agent);
            } catch (NotFoundException e) {
                throw new A2aException(404, "NOT_FOUND", "A2A 目标不存在或已停用：" + targetKey);
            }
        }
        if ("workflow".equals(prefix)) {
            WorkflowApi workflowApi = workflowApiProvider.getIfAvailable();
            if (workflowApi == null || !settingsApi.isFeatureEnabled(workspaceId, "workflow")) {
                throw new A2aException(404, "NOT_FOUND", "A2A 目标不存在或已停用：" + targetKey);
            }
            try {
                WorkflowApi.WorkflowView workflow = workflowApi.getWorkflow(workspaceId, id);
                if (workflow == null || !workflow.enabled()) {
                    throw new A2aException(404, "NOT_FOUND", "A2A 目标不存在或已停用：" + targetKey);
                }
                return workflowTarget(workflow);
            } catch (NotFoundException e) {
                throw new A2aException(404, "NOT_FOUND", "A2A 目标不存在或已停用：" + targetKey);
            }
        }
        throw new A2aException(400, "INVALID_ARGUMENT", "A2A 目标格式无效：" + targetKey);
    }

    private Target agentTarget(AgentProfileApi.AgentProfileView agent) {
        String description = agent.description() == null || agent.description().isBlank()
                ? "Plugento Agent：" + agent.name() : agent.description();
        List<String> tags = new ArrayList<>();
        tags.add("agent");
        if (agent.category() != null && !agent.category().isBlank()) {
            tags.add(agent.category());
        }
        return new Target("agent-" + agent.id(), TYPE_AGENT, agent.id(), agent.name(),
                Utils.truncate(description, 1000), tags);
    }

    private Target workflowTarget(WorkflowApi.WorkflowView workflow) {
        String description = workflow.description() == null || workflow.description().isBlank()
                ? "Plugento 工作流：" + workflow.name() : workflow.description();
        return new Target("workflow-" + workflow.id(), TYPE_WORKFLOW, workflow.id(), workflow.name(),
                Utils.truncate(description, 1000), List.of("workflow"));
    }

    private void requireAgentAccess(long workspaceId, long userId, String userRole, Target target) {
        if (!TYPE_AGENT.equals(target.type())) {
            return;
        }
        if (!aclApi.isAllowed(workspaceId, "agent", target.id(), userId, userRole, "USE")) {
            throw new A2aException(403, "PERMISSION_DENIED", "无权访问该 A2A Agent 目标");
        }
    }

    private Map<String, Object> buildCard(Target target, String baseUrl) {
        String base = trimTrailingSlash(baseUrl == null ? "" : baseUrl);
        String providerUrl = base.isEmpty() ? "https://plugento.local" : base;
        Map<String, Object> card = new LinkedHashMap<>();
        card.put("name", target.name());
        card.put("description", target.description());
        Map<String, Object> iface = new LinkedHashMap<>();
        iface.put("url", base + "/api/v1/a2a");
        iface.put("protocolBinding", BINDING_HTTP_JSON);
        iface.put("protocolVersion", PROTOCOL_VERSION);
        iface.put("tenant", target.key());
        card.put("supportedInterfaces", List.of(iface));
        Map<String, Object> provider = new LinkedHashMap<>();
        provider.put("organization", "Plugento");
        provider.put("url", providerUrl);
        card.put("provider", provider);
        card.put("version", "1.0.0");
        Map<String, Object> capabilities = new LinkedHashMap<>();
        capabilities.put("streaming", true);
        capabilities.put("pushNotifications", false);
        card.put("capabilities", capabilities);
        Map<String, Object> scheme = new LinkedHashMap<>();
        Map<String, Object> oauth = new LinkedHashMap<>();
        oauth.put("description", "Plugento 开放平台 OAuth2 客户端凭证（grant_type=client_credentials，scope=a2a）");
        Map<String, Object> flows = new LinkedHashMap<>();
        Map<String, Object> clientCredentials = new LinkedHashMap<>();
        clientCredentials.put("tokenUrl", base + "/api/v1/oauth/token");
        clientCredentials.put("scopes", Map.of("a2a", "调用 A2A Agent 协议端点（SendMessage / GetTask 等）"));
        flows.put("clientCredentials", clientCredentials);
        oauth.put("flows", flows);
        scheme.put("oauth2SecurityScheme", oauth);
        card.put("securitySchemes", Map.of("oauth2", scheme));
        Map<String, Object> requirement = new LinkedHashMap<>();
        requirement.put("schemes", Map.of("oauth2", Map.of("list", List.of("a2a"))));
        card.put("securityRequirements", List.of(requirement));
        card.put("defaultInputModes", List.of("text/plain"));
        card.put("defaultOutputModes", List.of("text/plain"));
        Map<String, Object> skill = new LinkedHashMap<>();
        skill.put("id", target.key());
        skill.put("name", target.name());
        skill.put("description", target.description());
        skill.put("tags", target.tags().isEmpty() ? List.of("plugento") : target.tags());
        card.put("skills", List.of(skill));
        return card;
    }

    // ---------- 管理端 ----------

    @Override
    public PageResult<RemoteAgentView> listRemoteAgents(long workspaceId, PageQuery query) {
        return remoteAgentService.list(workspaceId, query);
    }

    @Override
    public RemoteAgentView createRemoteAgent(long workspaceId, long actorId, RemoteAgentInput input) {
        return remoteAgentService.create(workspaceId, actorId, input);
    }

    @Override
    public RemoteAgentView updateRemoteAgent(long workspaceId, long id, RemoteAgentInput input) {
        return remoteAgentService.update(workspaceId, id, input);
    }

    @Override
    public void deleteRemoteAgent(long workspaceId, long id) {
        remoteAgentService.delete(workspaceId, id);
    }

    @Override
    public RemoteAgentView refreshRemoteAgent(long workspaceId, long id) {
        return remoteAgentService.refresh(workspaceId, id);
    }

    @Override
    public PageResult<TaskSummaryView> listAllTasks(long workspaceId, PageQuery query) {
        List<A2aTaskRow> rows = taskMapper.listPage(workspaceId, query.offset(), query.size());
        long total = taskMapper.count(workspaceId);
        List<TaskSummaryView> items = new ArrayList<>();
        for (A2aTaskRow row : rows) {
            if (!isTerminal(row.status)) {
                syncTask(row);
            }
            items.add(new TaskSummaryView(row.taskId, row.contextId, row.targetKey(), row.targetType, row.targetId,
                    row.status, row.errorMessage, row.runId, row.workflowRunId, row.sessionId,
                    row.createdBy == null ? 0L : row.createdBy, row.createdAt, row.updatedAt));
        }
        return PageResult.of(items, total, query);
    }

    // ---------- 工具方法 ----------

    public static boolean isTerminal(String state) {
        return TERMINAL_STATES.contains(state);
    }

    public static boolean isInterrupted(String state) {
        return INTERRUPTED_STATES.contains(state);
    }

    public static String mapRunStatus(String runStatus) {
        if (runStatus == null) {
            return TASK_STATE_SUBMITTED;
        }
        return switch (runStatus) {
            case "PENDING", "QUEUED" -> TASK_STATE_SUBMITTED;
            case "RUNNING" -> TASK_STATE_WORKING;
            case "WAITING_CONFIRMATION" -> TASK_STATE_INPUT_REQUIRED;
            case "COMPLETED" -> TASK_STATE_COMPLETED;
            case "FAILED" -> TASK_STATE_FAILED;
            case "CANCELLED" -> TASK_STATE_CANCELED;
            default -> TASK_STATE_SUBMITTED;
        };
    }

    public static String mapWorkflowStatus(String status) {
        if (status == null) {
            return TASK_STATE_SUBMITTED;
        }
        return switch (status) {
            case "PENDING" -> TASK_STATE_SUBMITTED;
            case "RUNNING" -> TASK_STATE_WORKING;
            case "WAITING_APPROVAL" -> TASK_STATE_INPUT_REQUIRED;
            case "COMPLETED" -> TASK_STATE_COMPLETED;
            case "FAILED" -> TASK_STATE_FAILED;
            case "CANCELLED" -> TASK_STATE_CANCELED;
            default -> TASK_STATE_SUBMITTED;
        };
    }

    private static Integer parseIntParam(String value, String name) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            throw new A2aException(400, "INVALID_ARGUMENT", name + " 需为整数");
        }
    }

    private static String encodeCursor(Instant updatedAt, Long id) {
        String raw = updatedAt.toEpochMilli() + ":" + id;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    private static long[] decodeCursor(String token) {
        try {
            String raw = new String(Base64.getUrlDecoder().decode(token.trim()), StandardCharsets.UTF_8);
            int sep = raw.indexOf(':');
            if (sep <= 0) {
                throw new IllegalArgumentException("bad cursor");
            }
            return new long[] {Long.parseLong(raw.substring(0, sep)), Long.parseLong(raw.substring(sep + 1))};
        } catch (RuntimeException e) {
            throw new A2aException(400, "INVALID_ARGUMENT", "pageToken 不合法");
        }
    }

    private static String trimTrailingSlash(String value) {
        String out = value == null ? "" : value.trim();
        while (out.endsWith("/")) {
            out = out.substring(0, out.length() - 1);
        }
        return out;
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
