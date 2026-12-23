package io.github.xiaou61.plugento.kernel.application;

import io.github.xiaou61.plugento.common.util.Errors;
import io.github.xiaou61.plugento.common.util.Json;
import io.github.xiaou61.plugento.common.util.Texts;
import io.github.xiaou61.plugento.kernel.api.chat.ChatApi;
import io.github.xiaou61.plugento.kernel.api.chat.MessageView;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.chat.QuotaExceededException;
import io.github.xiaou61.plugento.kernel.api.chat.RunFeedbackView;
import io.github.xiaou61.plugento.kernel.api.chat.RunStreamEvent;
import io.github.xiaou61.plugento.kernel.api.chat.RunSubscription;
import io.github.xiaou61.plugento.kernel.api.chat.RunView;
import io.github.xiaou61.plugento.kernel.api.chat.SessionDetail;
import io.github.xiaou61.plugento.kernel.api.chat.SessionEventView;
import io.github.xiaou61.plugento.kernel.api.chat.SessionView;
import io.github.xiaou61.plugento.kernel.api.chat.SkillView;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.context.ContextAugmenter;
import io.github.xiaou61.plugento.kernel.api.context.ContextProvider;
import io.github.xiaou61.plugento.kernel.api.core.ChatMessage;
import io.github.xiaou61.plugento.kernel.api.core.ToolDescriptor;
import io.github.xiaou61.plugento.kernel.api.execution.AgentExecutionPort;
import io.github.xiaou61.plugento.kernel.api.execution.AgentExecutionRequest;
import io.github.xiaou61.plugento.kernel.api.harness.HarnessEngine;
import io.github.xiaou61.plugento.kernel.api.harness.HarnessEvent;
import io.github.xiaou61.plugento.kernel.api.harness.HarnessRequest;
import io.github.xiaou61.plugento.kernel.api.harness.HarnessRun;
import io.github.xiaou61.plugento.kernel.api.model.ModelGateway;
import io.github.xiaou61.plugento.kernel.api.model.ModelRequest;
import io.github.xiaou61.plugento.kernel.api.slot.SlotType;
import io.github.xiaou61.plugento.kernel.api.storage.FileStorage;
import io.github.xiaou61.plugento.kernel.api.telemetry.TelemetryExporter;
import io.github.xiaou61.plugento.kernel.api.tool.ToolGateway;
import io.github.xiaou61.plugento.kernel.api.trace.TraceRecorder;
import io.github.xiaou61.plugento.kernel.event.RunEventHub;
import io.github.xiaou61.plugento.kernel.extension.ExtensionManager;
import io.github.xiaou61.plugento.kernel.persistence.AgentProfileMapper;
import io.github.xiaou61.plugento.kernel.persistence.AgentProfileRow;
import io.github.xiaou61.plugento.kernel.persistence.AgentTokenQuotaMapper;
import io.github.xiaou61.plugento.kernel.persistence.AgentTokenQuotaRow;
import io.github.xiaou61.plugento.kernel.persistence.FileMapper;
import io.github.xiaou61.plugento.kernel.persistence.FileRow;
import io.github.xiaou61.plugento.kernel.persistence.LlmProfileMapper;
import io.github.xiaou61.plugento.kernel.persistence.LlmProfileRow;
import io.github.xiaou61.plugento.kernel.persistence.MessageMapper;
import io.github.xiaou61.plugento.kernel.persistence.MessageRow;
import io.github.xiaou61.plugento.kernel.persistence.RunFeedbackMapper;
import io.github.xiaou61.plugento.kernel.persistence.RunFeedbackRow;
import io.github.xiaou61.plugento.kernel.persistence.RunMapper;
import io.github.xiaou61.plugento.kernel.persistence.RunRow;
import io.github.xiaou61.plugento.kernel.persistence.SessionEventMapper;
import io.github.xiaou61.plugento.kernel.persistence.SessionEventRow;
import io.github.xiaou61.plugento.kernel.persistence.SessionMapper;
import io.github.xiaou61.plugento.kernel.persistence.SessionRow;
import io.github.xiaou61.plugento.kernel.persistence.SkillMapper;
import io.github.xiaou61.plugento.kernel.persistence.SkillRow;
import io.github.xiaou61.plugento.kernel.persistence.UsageRecordMapper;
import io.github.xiaou61.plugento.kernel.slot.SlotRegistry;
import io.github.xiaou61.plugento.kernel.tool.ConfirmationGate;
import io.github.xiaou61.plugento.kernel.tool.ToolRegistry;
import io.github.xiaou61.plugento.kernel.trace.TraceIds;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

/** 会话与 Run 用例：状态机、步骤落库、会话事件流、Harness 调度与确认的组合层。 */
@Service
public class ChatService implements ChatApi {

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);

    private static final class ActiveRun {
        final AtomicBoolean cancelled = new AtomicBoolean();
        final AtomicInteger promptTokens = new AtomicInteger();
        final AtomicInteger completionTokens = new AtomicInteger();
        final AtomicInteger eventSeq = new AtomicInteger();
        volatile HarnessRun handle;
        volatile boolean finished;
        long workspaceId;
        Long sessionId;
        String traceId;
        int llmSeq;
        String llmSpanId;
        Instant llmStartedAt;
        String llmRequestJson;
        final StringBuffer partialText = new StringBuffer();
        final StringBuffer pendingThought = new StringBuffer();
        final Map<String, Integer> toolStepIds = new ConcurrentHashMap<>();
    }

    private final SessionMapper sessionMapper;
    private final MessageMapper messageMapper;
    private final RunMapper runMapper;
    private final SessionEventMapper sessionEventMapper;
    private final RunFeedbackMapper runFeedbackMapper;
    private final TraceRecorder traceRecorder;
    private final FileMapper fileMapper;
    private final SlotRegistry slotRegistry;
    private final ModelGateway modelGateway;
    private final ToolGateway toolGateway;
    private final ToolRegistry toolRegistry;
    private final ExtensionManager extensionManager;
    private final SkillMapper skillMapper;
    private final AgentProfileMapper agentProfileMapper;
    private final LlmProfileMapper llmProfileMapper;
    private final AgentTokenQuotaMapper agentTokenQuotaMapper;
    private final UsageRecordMapper usageRecordMapper;
    private final ConfirmationGate confirmationGate;
    private final ContextBuilder contextBuilder;
    private final RunEventHub runEventHub;
    private final List<AgentExecutionPort> executionPorts;
    private final List<ContextAugmenter> contextAugmenters;
    private final Map<Long, ActiveRun> activeRuns = new ConcurrentHashMap<>();
    private final Map<Long, Object> sessionLocks = new ConcurrentHashMap<>();

    public ChatService(SessionMapper sessionMapper,
            MessageMapper messageMapper,
            RunMapper runMapper,
            SessionEventMapper sessionEventMapper,
            RunFeedbackMapper runFeedbackMapper,
            TraceRecorder traceRecorder,
            FileMapper fileMapper,
            SlotRegistry slotRegistry,
            ModelGateway modelGateway,
            ToolGateway toolGateway,
            ToolRegistry toolRegistry,
            ExtensionManager extensionManager,
            SkillMapper skillMapper,
            AgentProfileMapper agentProfileMapper,
            LlmProfileMapper llmProfileMapper,
            AgentTokenQuotaMapper agentTokenQuotaMapper,
            UsageRecordMapper usageRecordMapper,
            ConfirmationGate confirmationGate,
            ContextBuilder contextBuilder,
            RunEventHub runEventHub,
            List<AgentExecutionPort> executionPorts,
            List<ContextAugmenter> contextAugmenters) {
        this.sessionMapper = sessionMapper;
        this.messageMapper = messageMapper;
        this.runMapper = runMapper;
        this.sessionEventMapper = sessionEventMapper;
        this.runFeedbackMapper = runFeedbackMapper;
        this.traceRecorder = traceRecorder;
        this.fileMapper = fileMapper;
        this.slotRegistry = slotRegistry;
        this.modelGateway = modelGateway;
        this.toolGateway = toolGateway;
        this.toolRegistry = toolRegistry;
        this.extensionManager = extensionManager;
        this.skillMapper = skillMapper;
        this.agentProfileMapper = agentProfileMapper;
        this.llmProfileMapper = llmProfileMapper;
        this.agentTokenQuotaMapper = agentTokenQuotaMapper;
        this.usageRecordMapper = usageRecordMapper;
        this.confirmationGate = confirmationGate;
        this.contextBuilder = contextBuilder;
        this.runEventHub = runEventHub;
        this.executionPorts = executionPorts == null ? List.of() : List.copyOf(executionPorts);
        this.contextAugmenters = contextAugmenters == null ? List.of() : List.copyOf(contextAugmenters);
    }

    @Override
    public SessionView createSession(long workspaceId, long userId, String title, Long agentProfileId) {
        String finalTitle = title == null || title.isBlank() ? "新会话" : title.trim();
        if (finalTitle.length() > 200) {
            finalTitle = finalTitle.substring(0, 200);
        }
        AgentProfileRow agent;
        if (agentProfileId != null) {
            agent = agentProfileMapper.findById(agentProfileId, workspaceId)
                    .orElseThrow(() -> new NotFoundException("Agent 不存在"));
            if (agent.enabled != null && !agent.enabled) {
                throw new IllegalArgumentException("Agent 已停用");
            }
        } else {
            agent = agentProfileMapper.findDefaultByWorkspace(workspaceId).orElse(null);
        }
        String runtimeKind = agent == null ? "NATIVE" : AgentProfileService.normalizeRuntimeKind(agent.runtimeKind);
        if (!"NATIVE".equals(runtimeKind)) {
            AgentExecutionPort port = findExecutionPort(runtimeKind);
            if (port == null || !port.isAvailable(workspaceId, runtimeKind)) {
                throw new IllegalArgumentException("运行底座未启用或不存在：" + runtimeKind);
            }
        }
        Instant now = Instant.now();
        SessionRow row = new SessionRow();
        row.workspaceId = workspaceId;
        row.userId = userId;
        row.agentProfileId = agent == null ? null : agent.id;
        row.agentKind = runtimeKind;
        row.externalRuntimeId = null;
        row.title = finalTitle;
        row.createdAt = now;
        row.updatedAt = now;
        sessionMapper.insert(row);
        return toView(row);
    }

    @Override
    public PageResult<SessionView> listSessions(long workspaceId, long userId, PageQuery query) {
        long total = sessionMapper.countOwned(workspaceId, userId);
        List<SessionView> items = sessionMapper
                .listOwnedPage(workspaceId, userId, query.size(), query.offset())
                .stream().map(this::toView).toList();
        return PageResult.of(items, total, query);
    }

    @Override
    public PageResult<SessionView> searchSessions(long workspaceId, long userId, String query, PageQuery pageQuery) {
        String q = query == null ? "" : query.trim();
        if (q.isEmpty()) {
            return PageResult.of(List.of(), 0, pageQuery);
        }
        long total = sessionMapper.countSearch(workspaceId, userId, q);
        List<SessionView> items = sessionMapper
                .searchPage(workspaceId, userId, q, pageQuery.size(), pageQuery.offset())
                .stream().map(this::toView).toList();
        return PageResult.of(items, total, pageQuery);
    }

    @Override
    public SessionDetail getSession(long workspaceId, long userId, long sessionId) {
        SessionRow session = requireOwnedSession(workspaceId, userId, sessionId);
        List<MessageView> messages = messageMapper.listBySession(sessionId).stream()
                .map(row -> new MessageView(row.id, row.role, row.content, row.runId, row.createdAt))
                .toList();
        List<SessionEventView> events = sessionEventMapper.listBySession(sessionId).stream()
                .map(row -> new SessionEventView(row.id, row.runId, row.seq == null ? 0 : row.seq,
                        row.type, row.payloadJson, row.createdAt))
                .toList();
        Long activeRunId = runMapper.findOpenBySession(sessionId).map(row -> row.id).orElse(null);
        Map<Long, String> feedbackByRun = new LinkedHashMap<>();
        for (RunFeedbackRow row : runFeedbackMapper.listRatingsBySession(sessionId, userId)) {
            if (row.runId != null && row.rating != null) {
                feedbackByRun.put(row.runId, row.rating);
            }
        }
        return new SessionDetail(toView(session), messages, events, activeRunId, feedbackByRun);
    }

    @Override
    public void deleteSession(long workspaceId, long userId, long sessionId) {
        SessionRow session = sessionMapper.findOwned(sessionId, workspaceId, userId)
                .orElseThrow(() -> new NotFoundException("会话不存在"));
        Instant now = Instant.now();
        for (RunRow run : runMapper.listOpenBySession(sessionId)) {
            ActiveRun active = activeRuns.remove(run.id);
            confirmationGate.rejectAllForRun(run.id);
            if (active != null) {
                synchronized (active) {
                    active.finished = true;
                    active.cancelled.set(true);
                }
                HarnessRun handle = active.handle;
                if (handle != null) {
                    try {
                        handle.cancel();
                    } catch (RuntimeException ignored) {
                        // 删除会话时取消运行是尽力而为
                    }
                }
            }
            runMapper.updateFinished(run.id, "CANCELLED", "CANCELLED", "会话已删除", null, null, now);
        }
        deleteRuntimeSession(workspaceId, session);
        sessionEventMapper.deleteBySession(sessionId);
        runFeedbackMapper.deleteBySession(sessionId);
        messageMapper.deleteBySession(sessionId);
        if (sessionMapper.deleteOwned(sessionId, workspaceId, userId) == 0) {
            throw new NotFoundException("会话不存在");
        }
    }

    @Override
    public SessionDetail resetContext(long workspaceId, long userId, long sessionId) {
        SessionRow session = requireOwnedSession(workspaceId, userId, sessionId);
        requireIdle(sessionId);
        Instant now = Instant.now();
        long maxMessageId = messageMapper.maxIdBySession(sessionId);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("reason", "clear");
        payload.put("messageId", maxMessageId);
        appendEvent(sessionId, null, 0, "CONTEXT_BOUNDARY", payload, now);
        sessionMapper.updateContextClear(sessionId, maxMessageId);
        resetRuntimeBinding(workspaceId, session);
        sessionMapper.touch(sessionId, now);
        return getSession(workspaceId, userId, sessionId);
    }

    @Override
    public SessionDetail compactSession(long workspaceId, long userId, long sessionId) {
        SessionRow session = requireOwnedSession(workspaceId, userId, sessionId);
        requireIdle(sessionId);
        String transcript = currentContextTranscript(sessionId);
        if (transcript.isBlank()) {
            throw new IllegalArgumentException("当前上下文暂无可压缩的对话");
        }
        String summary = summarizeContext(workspaceId, session, transcript);
        Instant now = Instant.now();
        long maxMessageId = messageMapper.maxIdBySession(sessionId);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("reason", "compact");
        payload.put("summary", summary);
        payload.put("messageId", maxMessageId);
        appendEvent(sessionId, null, 0, "CONTEXT_BOUNDARY", payload, now);
        sessionMapper.updateContextClear(sessionId, maxMessageId);
        MessageRow summaryMessage = new MessageRow();
        summaryMessage.sessionId = sessionId;
        summaryMessage.role = "ASSISTANT";
        summaryMessage.content = "【此前对话摘要】\n" + summary;
        summaryMessage.runId = null;
        summaryMessage.createdAt = now;
        messageMapper.insert(summaryMessage);
        resetRuntimeBinding(workspaceId, session);
        sessionMapper.touch(sessionId, now);
        return getSession(workspaceId, userId, sessionId);
    }

    @Override
    public SessionDetail rewindSession(long workspaceId, long userId, long sessionId, long throughEventId) {
        SessionRow session = requireOwnedSession(workspaceId, userId, sessionId);
        requireIdle(sessionId);
        sessionEventMapper.findByIdAndSession(throughEventId, sessionId)
                .orElseThrow(() -> new IllegalArgumentException("事件不存在或不属于当前会话"));
        List<SessionEventRow> all = sessionEventMapper.listBySession(sessionId);
        long boundaryMessageId = 0L;
        Long clearMessageId = null;
        List<Long> removedRunIds = new ArrayList<>();
        for (SessionEventRow event : all) {
            if (event.id == null || event.id > throughEventId) {
                // 被回退/重新生成删除的事件所属 Run 一并清理反馈，避免管理端统计残留
                if (event.runId != null && !removedRunIds.contains(event.runId)) {
                    removedRunIds.add(event.runId);
                }
                continue;
            }
            Map<String, Object> payload = readPayload(event.payloadJson);
            Object mid = payload.get("messageId");
            if (mid instanceof Number n && n.longValue() > boundaryMessageId) {
                boundaryMessageId = n.longValue();
            }
            if ("CONTEXT_BOUNDARY".equals(event.type)) {
                clearMessageId = mid instanceof Number n ? n.longValue() : null;
            }
        }
        sessionEventMapper.deleteAfter(sessionId, throughEventId);
        if (!removedRunIds.isEmpty()) {
            runFeedbackMapper.deleteByRunIds(sessionId, removedRunIds);
        }
        messageMapper.deleteAfter(sessionId, boundaryMessageId);
        sessionMapper.updateContextClear(sessionId, clearMessageId);
        resetRuntimeBinding(workspaceId, session);
        sessionMapper.touch(sessionId, Instant.now());
        return getSession(workspaceId, userId, sessionId);
    }

    @Override
    public SessionView forkSession(long workspaceId, long userId, long sessionId, Long throughEventId) {
        SessionRow source = requireOwnedSession(workspaceId, userId, sessionId);
        List<SessionEventRow> sourceEvents = sessionEventMapper.listBySession(sessionId);
        List<SessionEventRow> copyEvents = new ArrayList<>();
        boolean foundThrough = throughEventId == null;
        for (SessionEventRow event : sourceEvents) {
            if (throughEventId == null || (event.id != null && event.id <= throughEventId)) {
                copyEvents.add(event);
                if (throughEventId != null && event.id != null && event.id.longValue() == throughEventId) {
                    foundThrough = true;
                }
            }
        }
        if (!foundThrough) {
            throw new IllegalArgumentException("事件不存在或不属于当前会话");
        }
        long maxMessageId = 0L;
        for (SessionEventRow event : copyEvents) {
            Object mid = readPayload(event.payloadJson).get("messageId");
            if (mid instanceof Number n) {
                maxMessageId = Math.max(maxMessageId, n.longValue());
            }
        }
        Instant now = Instant.now();
        SessionRow target = new SessionRow();
        target.workspaceId = workspaceId;
        target.userId = userId;
        target.agentProfileId = source.agentProfileId;
        target.agentKind = source.agentKind;
        target.externalRuntimeId = null;
        String baseTitle = source.title == null || source.title.isBlank() ? "新会话" : source.title;
        target.title = Texts.truncate(baseTitle + " · 副本", 200);
        target.createdAt = now;
        target.updatedAt = now;
        sessionMapper.insert(target);

        Map<Long, Long> idMap = new HashMap<>();
        for (MessageRow message : messageMapper.listBySession(sessionId)) {
            if (message.id == null || message.id > maxMessageId) {
                continue;
            }
            MessageRow copy = new MessageRow();
            copy.sessionId = target.id;
            copy.role = message.role;
            copy.content = message.content;
            copy.runId = message.runId;
            copy.createdAt = message.createdAt;
            messageMapper.insert(copy);
            idMap.put(message.id, copy.id);
        }
        Long copyClear = null;
        for (SessionEventRow event : copyEvents) {
            Map<String, Object> payload = readPayload(event.payloadJson);
            boolean hasMessageId = payload.containsKey("messageId");
            Long mapped = null;
            if (payload.get("messageId") instanceof Number n) {
                mapped = idMap.get(n.longValue());
                if (mapped != null) {
                    payload.put("messageId", mapped);
                } else {
                    payload.remove("messageId");
                }
            }
            if ("CONTEXT_BOUNDARY".equals(event.type)) {
                copyClear = mapped;
            }
            String payloadJson = (hasMessageId && ("USER_MESSAGE".equals(event.type)
                    || "ASSISTANT_MESSAGE".equals(event.type) || "CONTEXT_BOUNDARY".equals(event.type)))
                    ? Json.stringifyOrFallback(payload, event.payloadJson)
                    : event.payloadJson;
            SessionEventRow copy = new SessionEventRow();
            copy.sessionId = target.id;
            copy.runId = event.runId;
            copy.seq = event.seq;
            copy.type = event.type;
            copy.payloadJson = payloadJson;
            copy.createdAt = event.createdAt;
            sessionEventMapper.insert(copy);
        }
        sessionMapper.updateContextClear(target.id, copyClear);
        return toView(target);
    }

    @Override
    public List<SkillView> listSkills(long workspaceId) {
        List<SkillView> out = new ArrayList<>();
        Set<String> keys = new java.util.HashSet<>();
        for (ExtensionManager.PluginSkill skill : extensionManager.skills()) {
            keys.add(skill.key());
            out.add(new SkillView(skill.key(), skill.name(), skill.description()));
        }
        for (SkillRow row : skillMapper.listEnabledByWorkspace(workspaceId)) {
            if (keys.add(row.skillKey)) {
                out.add(new SkillView(row.skillKey, row.name, row.description == null ? "" : row.description));
            }
        }
        return out;
    }

    @Override
    public RunView startRun(long workspaceId, long userId, long sessionId, String content,
            List<Long> attachmentIds, String skillKey) {
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("消息内容不能为空");
        }
        SessionRow session = requireOwnedSession(workspaceId, userId, sessionId);
        AgentProfileRow agentProfile = resolveAgentProfile(workspaceId, session);
        String agentKind = agentProfile == null ? "NATIVE"
                : AgentProfileService.normalizeRuntimeKind(agentProfile.runtimeKind);
        boolean nativeRun = "NATIVE".equals(agentKind);
        if (nativeRun) {
            // 先校验技能存在，避免入队后才发现非法技能
            buildSkillPrompt(workspaceId, agentProfile, skillKey);
        } else {
            AgentExecutionPort port = findExecutionPort(agentKind);
            if (port == null || !port.isAvailable(workspaceId, agentKind)) {
                throw new IllegalArgumentException("运行底座未启用或不存在：" + agentKind);
            }
        }
        ensureAgentQuota(workspaceId, session.userId, agentProfile);
        Instant now = Instant.now();
        RunRow run = new RunRow();
        run.sessionId = sessionId;
        run.agentProfileId = agentProfile == null ? null : agentProfile.id;
        run.agentKind = agentKind;
        run.externalRuntimeId = null;
        run.skillKey = nativeRun && skillKey != null && !skillKey.isBlank() ? skillKey.trim() : null;
        run.startedAt = now;
        synchronized (sessionLock(sessionId)) {
            boolean startNow = runMapper.findOpenBySession(sessionId).isEmpty();
            run.status = startNow ? "PENDING" : "QUEUED";
            runMapper.insert(run);
            try {
                attachFiles(workspaceId, sessionId, run.id, attachmentIds);
            } catch (RuntimeException e) {
                runMapper.updateFinished(run.id, "FAILED", "ATTACH_FAILED", Errors.message(e), null, null, now);
                throw e;
            }
            Map<String, Object> queuedPayload = new LinkedHashMap<>();
            queuedPayload.put("content", content);
            appendEvent(sessionId, run.id, 0, "QUEUED_MESSAGE", queuedPayload, now);
            sessionMapper.touch(sessionId, now);
            if (startNow) {
                executeRun(workspaceId, session, run, agentProfile);
            }
        }
        return toView(runMapper.findById(run.id).orElse(run));
    }

    @Override
    public RunView regenerateLast(long workspaceId, long userId, long sessionId) {
        SessionRow session = requireOwnedSession(workspaceId, userId, sessionId);
        synchronized (sessionLock(sessionId)) {
            if (runMapper.findOpenBySession(sessionId).isPresent()) {
                throw new IllegalArgumentException("会话正在运行或排队中，请先等待完成或取消");
            }
            AgentProfileRow agentProfile = resolveAgentProfile(workspaceId, session);
            ensureAgentQuota(workspaceId, session.userId, agentProfile);
            SessionEventRow lastUser = null;
            for (SessionEventRow event : sessionEventMapper.listBySession(sessionId)) {
                if ("USER_MESSAGE".equals(event.type)) {
                    lastUser = event;
                }
            }
            if (lastUser == null) {
                throw new IllegalArgumentException("没有可重新生成的提问");
            }
            Object rawContent = readPayload(lastUser.payloadJson).get("content");
            String content = rawContent == null ? "" : String.valueOf(rawContent);
            if (content.isBlank()) {
                throw new IllegalArgumentException("上一轮提问内容为空，无法重新生成");
            }
            // 取会话最新的 Run：USER_MESSAGE 事件保留首次 runId，再次重新生成时不能用它当上一轮 Run
            RunRow latestRun = runMapper.findLatestBySession(sessionId).orElse(null);
            Long previousRunId = latestRun != null ? latestRun.id : lastUser.runId;
            String skillKey = latestRun != null ? latestRun.skillKey : null;
            // 清理最后一条用户消息之后的助手/思考/工具/通知事件与消息，并重置外部运行底座绑定
            rewindSession(workspaceId, userId, sessionId, lastUser.id);
            if (previousRunId != null) {
                runFeedbackMapper.deleteByRunIds(sessionId, List.of(previousRunId));
            }
            SessionRow freshSession = requireOwnedSession(workspaceId, userId, sessionId);
            String agentKind = agentProfile == null ? "NATIVE"
                    : AgentProfileService.normalizeRuntimeKind(agentProfile.runtimeKind);
            boolean nativeRun = "NATIVE".equals(agentKind);
            if (nativeRun) {
                buildSkillPrompt(workspaceId, agentProfile, skillKey);
            } else {
                AgentExecutionPort port = findExecutionPort(agentKind);
                if (port == null || !port.isAvailable(workspaceId, agentKind)) {
                    throw new IllegalArgumentException("运行底座未启用或不存在：" + agentKind);
                }
            }
            Instant now = Instant.now();
            RunRow run = new RunRow();
            run.sessionId = sessionId;
            run.agentProfileId = agentProfile == null ? null : agentProfile.id;
            run.agentKind = agentKind;
            run.externalRuntimeId = null;
            run.skillKey = nativeRun && skillKey != null && !skillKey.isBlank() ? skillKey.trim() : null;
            run.startedAt = now;
            run.status = "PENDING";
            runMapper.insert(run);
            if (previousRunId != null) {
                fileMapper.reassignUploadsToRun(workspaceId, previousRunId, run.id);
            }
            sessionMapper.touch(sessionId, now);
            executeRun(workspaceId, freshSession, run, agentProfile, content);
            return toView(runMapper.findById(run.id).orElse(run));
        }
    }

    private void executeRun(long workspaceId, SessionRow session, RunRow run, AgentProfileRow agentProfile) {
        executeRun(workspaceId, session, run, agentProfile, null);
    }

    private void executeRun(long workspaceId, SessionRow session, RunRow run, AgentProfileRow agentProfile,
            String existingUserContent) {
        long sessionId = session.id;
        Instant now = Instant.now();
        ActiveRun active = new ActiveRun();
        active.workspaceId = workspaceId;
        active.sessionId = sessionId;
        active.llmStartedAt = now;
        activeRuns.put(run.id, active);
        try {
            doExecuteRun(workspaceId, session, run, agentProfile, existingUserContent, active, now);
        } catch (RuntimeException e) {
            log.warn("Run 准备或启动失败（run={}）：{}", run.id, Errors.message(e), e);
            if (!active.finished) {
                try {
                    finishFailed(run.id, active, "RUN_START_FAILED", Errors.message(e));
                    return;
                } catch (RuntimeException finishError) {
                    log.warn("Run 失败收尾异常（run={}）：{}", run.id, Errors.message(finishError));
                }
            }
            activeRuns.remove(run.id);
            try {
                runMapper.updateFinished(run.id, "FAILED", "RUN_START_FAILED",
                        Texts.truncate(Errors.message(e), 2000), null, null, Instant.now());
            } catch (RuntimeException ignored) {
                // 数据库已不可用时无法继续落库
            }
            try {
                runEventHub.publish(run.id, "run.finished", Map.of("runId", run.id, "status", "FAILED"));
            } catch (RuntimeException ignored) {
                // 事件推送失败不影响状态收尾
            }
        }
    }

    private void doExecuteRun(long workspaceId, SessionRow session, RunRow run, AgentProfileRow agentProfile,
            String existingUserContent, ActiveRun active, Instant now) {
        long sessionId = session.id;
        SessionEventRow queuedEvent = sessionEventMapper.findFirstByRunAndType(run.id, "QUEUED_MESSAGE").orElse(null);
        String content = "";
        if (queuedEvent != null) {
            Object raw = readPayload(queuedEvent.payloadJson).get("content");
            content = raw == null ? "" : String.valueOf(raw);
        } else if (existingUserContent != null) {
            // 重新生成：复用最后一条用户消息，不新增 USER_MESSAGE 事件与消息
            content = existingUserContent;
        } else {
            MessageRow existing = messageMapper.findUserMessageByRun(run.id);
            content = existing == null || existing.content == null ? "" : existing.content;
        }
        long userMessageId = 0L;
        if (queuedEvent != null) {
            sessionEventMapper.deleteById(queuedEvent.id);
            MessageRow userMessage = new MessageRow();
            userMessage.sessionId = sessionId;
            userMessage.role = "USER";
            userMessage.content = content;
            userMessage.runId = run.id;
            userMessage.createdAt = now;
            messageMapper.insert(userMessage);
            userMessageId = userMessage.id == null ? 0L : userMessage.id;
            Map<String, Object> userPayload = new LinkedHashMap<>();
            userPayload.put("content", content);
            userPayload.put("messageId", userMessageId);
            SessionEventRow event = new SessionEventRow();
            event.sessionId = sessionId;
            event.runId = run.id;
            event.seq = 0;
            event.type = "USER_MESSAGE";
            event.payloadJson = Json.stringifyOrFallback(userPayload, "{}");
            event.createdAt = now;
            sessionEventMapper.insert(event);
            sessionMapper.touch(sessionId, now);
        }
        runMapper.updateStatus(run.id, "RUNNING");
        boolean nativeRun = "NATIVE".equals(run.agentKind == null ? "NATIVE" : run.agentKind);
        String agentKind = nativeRun ? "NATIVE" : run.agentKind;
        String skillPrompt = nativeRun ? buildSkillPrompt(workspaceId, agentProfile, run.skillKey) : null;
        AttachedFiles attached = attachmentsForRun(workspaceId, run.id);
        List<String> attachmentLines = attached.lines();
        SessionRow fresh = sessionMapper.findById(sessionId).orElse(session);
        long afterMessageId = fresh.contextClearMessageId == null ? 0L : fresh.contextClearMessageId;
        List<ChatMessage> history = contextBuilder.toChatMessages(
                messageMapper.listBySessionAfter(sessionId, afterMessageId));
        String traceId = TraceIds.traceId(run.id);
        active.traceId = traceId;
        active.llmSeq = traceRecorder.nextSeq(run.id);
        active.llmSpanId = traceRecorder.newSpanId();
        active.llmStartedAt = now;
        long userId = session.userId == null ? 0L : session.userId;

        HarnessRequest nativeRequest = null;
        String fallbackPrompt = null;
        if (nativeRun) {
            ContextProvider contextProvider;
            try {
                contextProvider = slotRegistry.get(SlotType.CONTEXT, ContextProvider.class, workspaceId);
            } catch (RuntimeException e) {
                contextProvider = contextBuilder;
            }
            String basePrompt = agentProfile != null && agentProfile.systemPrompt != null
                    && !agentProfile.systemPrompt.isBlank()
                    ? agentProfile.systemPrompt
                    : contextProvider.systemPrompt();
            String modelProfileId = agentProfile != null && agentProfile.modelProfileId != null
                    ? String.valueOf(agentProfile.modelProfileId)
                    : null;
            int contextWindow = resolveContextWindow(workspaceId, agentProfile);
            String systemPrompt = contextProvider.buildSystemPrompt(basePrompt, skillPrompt, attachmentLines);
            if (!contextAugmenters.isEmpty()) {
                StringBuilder augmentedPrompt = new StringBuilder(systemPrompt);
                ContextAugmenter.ContextRequest augmentRequest = new ContextAugmenter.ContextRequest(
                        workspaceId, userId, sessionId, run.id,
                        agentProfile == null ? null : agentProfile.id, content, skillPrompt, attachmentLines,
                        contextWindow);
                for (ContextAugmenter augmenter : contextAugmenters) {
                    try {
                        ContextAugmenter.ContextAugmentation augmentation = augmenter.augment(augmentRequest);
                        if (augmentation == null) {
                            continue;
                        }
                        if (augmentation.promptBlock() != null && !augmentation.promptBlock().isBlank()) {
                            augmentedPrompt.append("\n\n").append(augmentation.promptBlock());
                        }
                        if (augmentation.attributes() != null && !augmentation.attributes().isEmpty()) {
                            traceRecorder.recordEvent(new TraceRecorder.Event(
                                    java.util.UUID.randomUUID().toString(), workspaceId, run.id, traceId,
                                    active.llmSpanId, active.llmSeq, "context.augmented", augmenter.name(),
                                    "SUCCESS", Json.stringifyOrFallback(augmentation.attributes(), "{}"), now));
                        }
                    } catch (RuntimeException e) {
                        log.warn("上下文增强失败（{}）：{}", augmenter.name(), e.getMessage());
                    }
                }
                systemPrompt = augmentedPrompt.toString();
            }
            List<String> allowedPlugins = agentProfile == null
                    ? null
                    : AgentProfileService.parsePluginKeys(agentProfile.pluginKeysJson);
            List<ToolDescriptor> tools = toolRegistry.listDescriptors(workspaceId, allowedPlugins);
            ContextBudget.Fit budgetFit = ContextBudget.fitHistory(history, systemPrompt, tools, contextWindow);
            history = budgetFit.history();
            traceRecorder.recordEvent(new TraceRecorder.Event(
                    java.util.UUID.randomUUID().toString(), workspaceId, run.id, traceId,
                    active.llmSpanId, active.llmSeq, "context.budget", "context budget", "SUCCESS",
                    Json.stringifyOrFallback(budgetFit.attributes(), "{}"), now));
            nativeRequest = new HarnessRequest(
                    String.valueOf(run.id),
                    String.valueOf(sessionId),
                    String.valueOf(session.workspaceId),
                    systemPrompt,
                    modelProfileId,
                    history,
                    tools,
                    modelGateway,
                    toolGateway,
                    contextWindow);
            Map<String, Object> requestPayload = new LinkedHashMap<>();
            requestPayload.put("systemPrompt", systemPrompt);
            requestPayload.put("messages", history);
            requestPayload.put("tools", tools.stream().map(ToolDescriptor::name).toList());
            requestPayload.put("contextBudget", budgetFit.attributes());
            active.llmRequestJson = Json.stringifyOrFallback(requestPayload, "{}");
        } else {
            fallbackPrompt = buildFallbackPrompt(sessionId, ContextBudget.DEFAULT_CONTEXT_WINDOW);
            Map<String, Object> requestPayload = new LinkedHashMap<>();
            requestPayload.put("agentKind", agentKind);
            requestPayload.put("refId", agentProfile == null ? null : agentProfile.id);
            requestPayload.put("messages", history);
            requestPayload.put("attachments", attached.attachments().stream()
                    .map(AgentExecutionRequest.Attachment::name).toList());
            active.llmRequestJson = Json.stringifyOrFallback(requestPayload, "{}");
        }

        traceRecorder.recordRun(new TraceRecorder.RunSummary(
                workspaceId, run.id, sessionId, traceId, "RUNNING", null, null, null, null,
                null, null, now, null, now, now));
        traceRecorder.recordEvent(new TraceRecorder.Event(
                java.util.UUID.randomUUID().toString(), workspaceId, run.id, traceId,
                active.llmSpanId, active.llmSeq, "run.started", "Run started", "RUNNING",
                Json.stringifyOrFallback(Map.of("sessionId", sessionId), "{}"), now));

        runEventHub.publish(run.id, "run.started",
                Map.of("runId", run.id, "sessionId", sessionId));

        HarnessEventSinkAdapter sink = new HarnessEventSinkAdapter(run.id, active);
        if (nativeRun) {
            try {
                HarnessEngine engine = slotRegistry.get(SlotType.HARNESS, HarnessEngine.class, workspaceId);
                HarnessRun handle = engine.start(nativeRequest, sink::onEvent);
                active.handle = handle;
                if (active.cancelled.get()) {
                    handle.cancel();
                }
            } catch (RuntimeException e) {
                finishFailed(run.id, active, "HARNESS_START_FAILED", Errors.message(e));
            }
        } else {
            AgentExecutionPort port = findExecutionPort(agentKind);
            if (port == null || !port.isAvailable(workspaceId, agentKind)) {
                finishFailed(run.id, active, "AGENT_RUNTIME_UNAVAILABLE", "运行底座未启用或不存在：" + agentKind);
            } else {
                try {
                    AgentExecutionRequest executionRequest = new AgentExecutionRequest(
                            workspaceId, sessionId, run.id, agentKind,
                            agentProfile == null ? 0L : agentProfile.id, history, attached.attachments(),
                            fallbackPrompt);
                    HarnessRun handle = port.start(executionRequest, sink::onEvent);
                    active.handle = handle;
                    if (active.cancelled.get()) {
                        handle.cancel();
                    }
                } catch (RuntimeException e) {
                    finishFailed(run.id, active, "AGENT_RUNTIME_START_FAILED", Errors.message(e));
                }
            }
        }
    }

    private void dispatchNextQueued(long sessionId) {
        synchronized (sessionLock(sessionId)) {
            if (runMapper.findRunningBySession(sessionId).isPresent()) {
                return;
            }
            RunRow next = runMapper.findNextQueued(sessionId).orElse(null);
            if (next == null) {
                return;
            }
            SessionRow session = sessionMapper.findById(sessionId).orElse(null);
            if (session == null) {
                runMapper.updateFinished(next.id, "CANCELLED", "CANCELLED", "会话不存在", null, null, Instant.now());
                return;
            }
            AgentProfileRow agentProfile = resolveAgentProfile(session.workspaceId, session);
            try {
                ensureAgentQuota(session.workspaceId, session.userId, agentProfile);
            } catch (QuotaExceededException e) {
                finishQueuedQuotaExceeded(session, next, e.getMessage());
                return;
            }
            executeRun(session.workspaceId, session, next, agentProfile);
        }
    }

    /**
     * 检查 Agent 的多窗口配额：共享额度按 Agent 全站累计，用户额度按当前用户累计；
     * 用户覆盖（scope=USER, user_id>0）替换该用户对应窗口的默认用户额度。任一窗口用尽即拒绝新 Run。
     */
    private void ensureAgentQuota(long workspaceId, Long userId, AgentProfileRow agentProfile) {
        if (agentProfile == null || agentProfile.id == null) {
            return;
        }
        List<AgentTokenQuotaRow> rows = agentTokenQuotaMapper.listByAgent(workspaceId, agentProfile.id);
        if (rows.isEmpty()) {
            return;
        }
        long uid = userId == null ? 0L : userId;
        Map<String, BigDecimal> shared = new HashMap<>();
        Map<String, BigDecimal> userDefault = new HashMap<>();
        Map<String, BigDecimal> userOverride = new HashMap<>();
        for (AgentTokenQuotaRow row : rows) {
            if (row.limitM == null || row.limitM.signum() <= 0 || row.windowType == null) {
                continue;
            }
            long rowUser = row.userId == null ? 0L : row.userId;
            if ("SHARED".equals(row.scope) && rowUser == 0L) {
                shared.put(row.windowType, row.limitM);
            } else if ("USER".equals(row.scope)) {
                if (rowUser == 0L) {
                    userDefault.put(row.windowType, row.limitM);
                } else if (rowUser == uid) {
                    userOverride.put(row.windowType, row.limitM);
                }
            }
        }
        Instant now = Instant.now();
        String[] windows = {"FIVE_HOUR", "WEEKLY", "MONTHLY"};
        for (String window : windows) {
            QuotaRange range = quotaWindowRange(window, now);
            BigDecimal sharedLimit = shared.get(window);
            if (sharedLimit != null) {
                long used = usageRecordMapper.sumTokensByAgentAndRange(
                        workspaceId, agentProfile.id, range.from(), range.to());
                checkQuota(agentProfile.name, "共享", window, used, sharedLimit);
            }
            BigDecimal userLimit = userOverride.getOrDefault(window, userDefault.get(window));
            if (userLimit != null && uid > 0L) {
                long used = usageRecordMapper.sumTokensByAgentAndUserAndRange(
                        workspaceId, agentProfile.id, uid, range.from(), range.to());
                checkQuota(agentProfile.name, "用户", window, used, userLimit);
            }
        }
    }

    private record QuotaRange(Instant from, Instant to) {}

    private static QuotaRange quotaWindowRange(String window, Instant now) {
        ZoneId zone = ZoneId.systemDefault();
        return switch (window) {
            case "FIVE_HOUR" -> new QuotaRange(now.minus(Duration.ofHours(5)), now.plusMillis(1));
            case "WEEKLY" -> {
                LocalDate monday = LocalDate.now(zone).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
                yield new QuotaRange(monday.atStartOfDay(zone).toInstant(),
                        monday.plusWeeks(1).atStartOfDay(zone).toInstant());
            }
            default -> {
                LocalDate firstDay = LocalDate.now(zone).withDayOfMonth(1);
                yield new QuotaRange(firstDay.atStartOfDay(zone).toInstant(),
                        firstDay.plusMonths(1).atStartOfDay(zone).toInstant());
            }
        };
    }

    private static void checkQuota(String agentName, String scopeLabel, String window, long usedTokens,
            BigDecimal limitM) {
        BigDecimal quotaTokens = limitM.movePointRight(6);
        if (BigDecimal.valueOf(usedTokens).compareTo(quotaTokens) >= 0) {
            String windowLabel = switch (window) {
                case "FIVE_HOUR" -> "5 小时";
                case "WEEKLY" -> "本周";
                default -> "本月";
            };
            throw new QuotaExceededException("Agent「" + agentName + "」" + windowLabel + scopeLabel
                    + " Token 限额已用尽（已用 " + millionText(usedTokens) + " M / 限额 "
                    + limitM.stripTrailingZeros().toPlainString() + " M），请稍后再试或联系管理员调整额度");
        }
    }

    private static String millionText(long tokens) {
        return BigDecimal.valueOf(tokens).movePointLeft(6).stripTrailingZeros().toPlainString();
    }

    private void finishQueuedQuotaExceeded(SessionRow session, RunRow run, String message) {
        Instant now = Instant.now();
        long sessionId = session.id;
        String truncated = Texts.truncate(message == null || message.isBlank() ? "Agent Token 限额已用尽" : message, 2000);
        sessionEventMapper.findFirstByRunAndType(run.id, "QUEUED_MESSAGE")
                .ifPresent(event -> sessionEventMapper.deleteById(event.id));
        appendEvent(sessionId, run.id, 0, "NOTICE", Map.of("kind", "error", "message", truncated), now);
        runMapper.updateFinished(run.id, "FAILED", "QUOTA_EXCEEDED", truncated, null, null, now);
        runEventHub.publish(run.id, "error", Map.of("message", truncated));
        runEventHub.publish(run.id, "run.finished", Map.of("runId", run.id, "status", "FAILED"));
        recordTelemetry(session.workspaceId, "run.failed", Map.of("runId", run.id, "errorCode", "QUOTA_EXCEEDED"));
        dispatchNextQueued(sessionId);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recoverInterruptedRuns() {
        try {
            List<RunRow> open = runMapper.listOpenRuns();
            if (open.isEmpty()) {
                return;
            }
            Set<Long> sessions = new LinkedHashSet<>();
            Instant now = Instant.now();
            for (RunRow run : open) {
                if ("QUEUED".equals(run.status)) {
                    sessions.add(run.sessionId);
                    continue;
                }
                runMapper.updateFinished(run.id, "FAILED", "INTERRUPTED", "服务重启，运行已中断", null, null, now);
                appendEvent(run.sessionId, run.id, 0, "NOTICE",
                        Map.of("kind", "interrupted", "message", "服务重启，运行已中断"), now);
                sessions.add(run.sessionId);
            }
            for (Long sessionId : sessions) {
                dispatchNextQueued(sessionId);
            }
        } catch (RuntimeException e) {
            log.warn("恢复中断运行失败：{}", e.getMessage());
        }
    }

    private int resolveContextWindow(long workspaceId, AgentProfileRow agentProfile) {
        try {
            LlmProfileRow profile = null;
            if (agentProfile != null && agentProfile.modelProfileId != null) {
                profile = llmProfileMapper.findByIdAndWorkspace(agentProfile.modelProfileId, workspaceId)
                        .orElse(null);
            }
            if (profile == null) {
                profile = llmProfileMapper.findDefaultByWorkspace(workspaceId).orElse(null);
            }
            Integer window = profile == null ? null : profile.contextWindow;
            return window == null || window < 1024 ? ContextBudget.DEFAULT_CONTEXT_WINDOW : window;
        } catch (RuntimeException e) {
            return ContextBudget.DEFAULT_CONTEXT_WINDOW;
        }
    }

    private record AttachedFiles(List<String> lines, List<AgentExecutionRequest.Attachment> attachments) {}

    private AttachedFiles attachFiles(long workspaceId, long sessionId, long runId, List<Long> attachmentIds) {
        if (attachmentIds == null || attachmentIds.isEmpty()) {
            return new AttachedFiles(List.of(), List.of());
        }
        List<Long> ids = attachmentIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return new AttachedFiles(List.of(), List.of());
        }
        List<FileRow> rows = fileMapper.findByIdsAndWorkspace(workspaceId, ids);
        if (rows.size() != ids.size()) {
            throw new IllegalArgumentException("附件不存在或不属于当前工作区");
        }
        for (FileRow row : rows) {
            if (!"UPLOAD".equals(row.kind)) {
                throw new IllegalArgumentException("只能附加已上传的文件");
            }
            fileMapper.attachToRun(row.id, workspaceId, sessionId, runId);
        }
        return attachmentsForRun(workspaceId, runId);
    }

    private AttachedFiles attachmentsForRun(long workspaceId, long runId) {
        List<FileRow> rows = fileMapper.listUploadsByRun(runId, workspaceId);
        if (rows.isEmpty()) {
            return new AttachedFiles(List.of(), List.of());
        }
        FileStorage storage;
        try {
            storage = slotRegistry.get(SlotType.FILE_STORAGE, FileStorage.class, workspaceId);
        } catch (RuntimeException e) {
            storage = null;
        }
        List<String> lines = new ArrayList<>();
        List<AgentExecutionRequest.Attachment> attachments = new ArrayList<>();
        for (FileRow row : rows) {
            String path;
            try {
                path = storage == null ? row.storageKey : storage.pathOf(row.storageKey).toString();
            } catch (RuntimeException e) {
                path = row.storageKey;
            }
            lines.add(row.name + " → " + path);
            attachments.add(new AgentExecutionRequest.Attachment(row.name, path));
        }
        return new AttachedFiles(lines, attachments);
    }

    @Override
    public RunView getRun(long workspaceId, long userId, long runId) {
        RunRow run = requireOwnedRun(workspaceId, userId, runId);
        return toView(run);
    }

    @Override
    public RunFeedbackView setRunFeedback(long workspaceId, long userId, long runId, String rating) {
        requireOwnedRun(workspaceId, userId, runId);
        String normalized = rating == null ? "" : rating.trim().toUpperCase(Locale.ROOT);
        if (!"UP".equals(normalized) && !"DOWN".equals(normalized)) {
            throw new IllegalArgumentException("反馈类型只能是 UP 或 DOWN");
        }
        Instant now = Instant.now();
        RunFeedbackRow row = new RunFeedbackRow();
        row.workspaceId = workspaceId;
        row.runId = runId;
        row.userId = userId;
        row.rating = normalized;
        row.createdAt = now;
        row.updatedAt = now;
        runFeedbackMapper.upsert(row);
        RunFeedbackRow saved = runFeedbackMapper.findByRunAndUser(runId, userId).orElse(row);
        return new RunFeedbackView(runId, saved.rating, saved.updatedAt);
    }

    @Override
    public void clearRunFeedback(long workspaceId, long userId, long runId) {
        requireOwnedRun(workspaceId, userId, runId);
        runFeedbackMapper.deleteByRunAndUser(runId, userId);
    }

    @Override
    public RunFeedbackView getRunFeedback(long workspaceId, long userId, long runId) {
        requireOwnedRun(workspaceId, userId, runId);
        return runFeedbackMapper.findByRunAndUser(runId, userId)
                .map(row -> new RunFeedbackView(runId, row.rating, row.updatedAt))
                .orElse(new RunFeedbackView(runId, null, null));
    }

    @Override
    public void cancelRun(long workspaceId, long userId, long runId) {
        RunRow run = requireOwnedRun(workspaceId, userId, runId);
        if (isTerminal(run.status)) {
            return;
        }
        ActiveRun active = activeRuns.remove(runId);
        if (active != null) {
            synchronized (active) {
                if (active.finished) {
                    return;
                }
                active.finished = true;
                active.cancelled.set(true);
            }
            confirmationGate.rejectAllForRun(runId);
            // 先终止执行句柄（外部容器销毁），再收尾并调度下一条排队消息
            HarnessRun handle = active.handle;
            if (handle != null) {
                try {
                    handle.cancel();
                } catch (RuntimeException ignored) {
                    // 取消是尽力而为
                }
            }
            finishCancelled(runId, active);
        } else {
            confirmationGate.rejectAllForRun(runId);
            finishCancelledFromDb(runId);
        }
    }

    @Override
    public void confirmRun(long workspaceId, long userId, long runId, long stepId, boolean approve) {
        requireOwnedRun(workspaceId, userId, runId);
        confirmationGate.decide(runId, stepId, approve);
    }

    @Override
    public RunSubscription subscribeRun(long workspaceId, long userId, long runId, long afterSeq,
            Consumer<RunStreamEvent> listener) {
        requireOwnedRun(workspaceId, userId, runId);
        return runEventHub.subscribe(runId, afterSeq, listener);
    }

    private final class HarnessEventSinkAdapter {
        private final long runId;
        private final ActiveRun active;

        private HarnessEventSinkAdapter(long runId, ActiveRun active) {
            this.runId = runId;
            this.active = active;
        }

        void onEvent(HarnessEvent event) {
            if (active.cancelled.get() || active.finished) {
                return;
            }
            switch (event) {
                case HarnessEvent.TextDelta delta -> {
                    String text = delta.text() == null ? "" : delta.text();
                    if (!text.isEmpty()) {
                        flushThought(active.sessionId, runId, active, Instant.now());
                        active.partialText.append(text);
                    }
                    runEventHub.publish(runId, "message.delta", Map.of("text", text));
                }
                case HarnessEvent.ThoughtDelta thought -> {
                    String text = thought.text() == null ? "" : thought.text();
                    if (!text.isEmpty()) {
                        synchronized (active.pendingThought) {
                            active.pendingThought.append(text);
                        }
                        runEventHub.publish(runId, "thought.delta", Map.of("text", text));
                    }
                }
                case HarnessEvent.PlanUpdated plan -> {
                    flushThought(active.sessionId, runId, active, Instant.now());
                    List<Map<String, Object>> entries = new ArrayList<>();
                    for (HarnessEvent.PlanEntry entry : plan.entries()) {
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("content", entry.content() == null ? "" : entry.content());
                        item.put("priority", entry.priority() == null ? "" : entry.priority());
                        item.put("status", entry.status() == null ? "" : entry.status());
                        entries.add(item);
                    }
                    appendEvent(active.sessionId, runId, nextEventSeq(active), "PLAN",
                            Map.of("entries", entries), Instant.now());
                    runEventHub.publish(runId, "plan.updated", Map.of("entries", entries));
                }
                case HarnessEvent.Notice notice -> {
                    flushThought(active.sessionId, runId, active, Instant.now());
                    String kind = notice.kind() == null || notice.kind().isBlank() ? "info" : notice.kind();
                    String message = notice.message() == null ? "" : notice.message();
                    appendEvent(active.sessionId, runId, nextEventSeq(active), "NOTICE",
                            Map.of("kind", kind, "message", message), Instant.now());
                    runEventHub.publish(runId, "notice", Map.of("kind", kind, "message", message));
                }
                case HarnessEvent.Usage usage -> {
                    active.promptTokens.addAndGet(usage.promptTokens());
                    active.completionTokens.addAndGet(usage.completionTokens());
                }
                case HarnessEvent.MessageDone ignored -> {
                    // 最终消息在 RunCompleted 统一落库并推 message.done
                }
                case HarnessEvent.RunCompleted completed ->
                        finishCompleted(runId, active, completed.finalText());
                case HarnessEvent.RunFailed failed ->
                        finishFailed(runId, active, "HARNESS_ERROR", failed.errorMessage());
                case HarnessEvent.ToolRequested requested -> {
                    Instant now = Instant.now();
                    flushThought(active.sessionId, runId, active, now);
                    int stepId = traceRecorder.nextSeq(runId);
                    if (requested.toolCallId() != null) {
                        active.toolStepIds.put(requested.toolCallId(), stepId);
                    }
                    String toolName = requested.toolName() == null ? "外部工具" : requested.toolName();
                    String argumentsJson = requested.argumentsJson() == null ? "{}" : requested.argumentsJson();
                    Map<String, Object> payload = new LinkedHashMap<>();
                    payload.put("stepId", stepId);
                    payload.put("toolCallId", requested.toolCallId());
                    payload.put("toolName", toolName);
                    payload.put("argumentsJson", argumentsJson);
                    appendEvent(active.sessionId, runId, nextEventSeq(active), "TOOL_CALL", payload, now);
                    runEventHub.publish(runId, "tool.started", payload);
                }
                case HarnessEvent.ToolFinished finished -> {
                    Integer stepId = finished.toolCallId() == null
                            ? null : active.toolStepIds.remove(finished.toolCallId());
                    if (stepId != null) {
                        Instant now = Instant.now();
                        flushThought(active.sessionId, runId, active, now);
                        String output = Texts.truncate(finished.output() == null ? "" : finished.output(), 4000);
                        Map<String, Object> payload = new LinkedHashMap<>();
                        payload.put("stepId", stepId);
                        payload.put("toolCallId", finished.toolCallId());
                        payload.put("error", finished.error());
                        payload.put("output", output);
                        appendEvent(active.sessionId, runId, nextEventSeq(active), "TOOL_RESULT", payload, now);
                        runEventHub.publish(runId, "tool.finished", payload);
                    }
                }
            }
        }
    }

    private int nextEventSeq(ActiveRun active) {
        return active.eventSeq.incrementAndGet();
    }

    private SessionEventRow appendEvent(long sessionId, Long runId, int seq, String type,
            Map<String, Object> payload, Instant now) {
        SessionEventRow row = new SessionEventRow();
        row.sessionId = sessionId;
        row.runId = runId;
        row.seq = seq;
        row.type = type;
        row.payloadJson = Json.stringifyOrFallback(payload, "{}");
        row.createdAt = now;
        sessionEventMapper.insert(row);
        return row;
    }

    private void flushThought(Long sessionId, long runId, ActiveRun active, Instant now) {
        if (sessionId == null) {
            return;
        }
        String text;
        synchronized (active.pendingThought) {
            text = active.pendingThought.toString().strip();
            active.pendingThought.setLength(0);
        }
        if (!text.isEmpty()) {
            appendEvent(sessionId, runId, nextEventSeq(active), "THOUGHT", Map.of("text", text), now);
        }
    }

    private void finishCompleted(long runId, ActiveRun active, String finalText) {
        synchronized (active) {
            if (active.finished) {
                return;
            }
            active.finished = true;
        }
        Instant now = Instant.now();
        long sessionId = active.sessionId;
        flushThought(sessionId, runId, active, now);
        String text = finalText == null ? "" : finalText;
        if (!text.isEmpty()) {
            MessageRow assistant = new MessageRow();
            assistant.sessionId = sessionId;
            assistant.role = "ASSISTANT";
            assistant.content = text;
            assistant.runId = runId;
            assistant.createdAt = now;
            messageMapper.insert(assistant);
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("content", text);
            payload.put("messageId", assistant.id == null ? 0L : assistant.id);
            appendEvent(sessionId, runId, nextEventSeq(active), "ASSISTANT_MESSAGE", payload, now);
        }
        runMapper.updateFinished(runId, "COMPLETED", null, null,
                active.promptTokens.get(), active.completionTokens.get(), now);
        finishLlmSpan(runId, active, "SUCCESS", Map.of(
                "text", text,
                "promptTokens", active.promptTokens.get(),
                "completionTokens", active.completionTokens.get()), null, now);
        finishTraceRun(runId, active, "COMPLETED", null, null, now);
        activeRuns.remove(runId);
        dispatchNextQueued(sessionId);
        runEventHub.publish(runId, "message.done", Map.of("text", text));
        runEventHub.publish(runId, "run.finished", Map.of("runId", runId, "status", "COMPLETED"));
        recordTelemetry(active.workspaceId, "run.completed", Map.of("runId", runId, "promptTokens", active.promptTokens.get(),
                "completionTokens", active.completionTokens.get()));
    }

    private void finishFailed(long runId, ActiveRun active, String errorCode, String errorMessage) {
        synchronized (active) {
            if (active.finished) {
                return;
            }
            active.finished = true;
        }
        Instant now = Instant.now();
        long sessionId = active.sessionId;
        flushThought(sessionId, runId, active, now);
        // 失败也要保留已流出的部分回答，否则用户和下一轮上下文都丢失这次运行做过的事
        MessageRow partial = savePartialAssistantMessage(runId, active, now);
        if (partial != null) {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("content", partial.content);
            payload.put("messageId", partial.id == null ? 0L : partial.id);
            payload.put("partial", true);
            appendEvent(sessionId, runId, nextEventSeq(active), "ASSISTANT_MESSAGE", payload, now);
        }
        String message = errorMessage == null || errorMessage.isBlank() ? "运行失败" : errorMessage;
        String truncated = Texts.truncate(message, 2000);
        appendEvent(sessionId, runId, nextEventSeq(active), "NOTICE",
                Map.of("kind", "error", "message", truncated), now);
        runMapper.updateFinished(runId, "FAILED", errorCode, truncated,
                active.promptTokens.get(), active.completionTokens.get(), now);
        finishLlmSpan(runId, active, "FAILED", null, truncated, now);
        finishTraceRun(runId, active, "FAILED", errorCode, truncated, now);
        activeRuns.remove(runId);
        dispatchNextQueued(sessionId);
        runEventHub.publish(runId, "error", Map.of("message", truncated));
        runEventHub.publish(runId, "run.finished", Map.of("runId", runId, "status", "FAILED"));
        recordTelemetry(active.workspaceId, "run.failed", Map.of("runId", runId, "errorCode", String.valueOf(errorCode)));
    }

    private void finishCancelled(long runId, ActiveRun active) {
        Instant now = Instant.now();
        long sessionId = active.sessionId;
        flushThought(sessionId, runId, active, now);
        MessageRow partial = savePartialAssistantMessage(runId, active, now);
        if (partial != null) {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("content", partial.content);
            payload.put("messageId", partial.id == null ? 0L : partial.id);
            payload.put("partial", true);
            appendEvent(sessionId, runId, nextEventSeq(active), "ASSISTANT_MESSAGE", payload, now);
        }
        appendEvent(sessionId, runId, nextEventSeq(active), "NOTICE",
                Map.of("kind", "cancelled", "message", "用户取消"), now);
        runMapper.updateFinished(runId, "CANCELLED", "CANCELLED", "用户取消",
                active.promptTokens.get(), active.completionTokens.get(), now);
        finishLlmSpan(runId, active, "CANCELLED", null, "用户取消", now);
        finishTraceRun(runId, active, "CANCELLED", "CANCELLED", "用户取消", now);
        activeRuns.remove(runId);
        dispatchNextQueued(sessionId);
        runEventHub.publish(runId, "run.finished", Map.of("runId", runId, "status", "CANCELLED"));
        recordTelemetry(active.workspaceId, "run.cancelled", Map.of("runId", runId));
    }

    private void finishCancelledFromDb(long runId) {
        Instant now = Instant.now();
        RunRow run = runMapper.findById(runId).orElse(null);
        sessionEventMapper.findFirstByRunAndType(runId, "QUEUED_MESSAGE")
                .ifPresent(event -> sessionEventMapper.deleteById(event.id));
        if (run != null) {
            appendEvent(run.sessionId, runId, 0, "NOTICE",
                    Map.of("kind", "cancelled", "message", "已取消排队消息"), now);
        }
        runMapper.updateFinished(runId, "CANCELLED", "CANCELLED", "用户取消", null, null, now);
        runEventHub.publish(runId, "run.finished", Map.of("runId", runId, "status", "CANCELLED"));
        if (run != null) {
            dispatchNextQueued(run.sessionId);
        }
    }

    private MessageRow savePartialAssistantMessage(long runId, ActiveRun active, Instant now) {
        String partial = active.partialText.toString().strip();
        if (partial.isEmpty()) {
            return null;
        }
        MessageRow assistant = new MessageRow();
        assistant.sessionId = active.sessionId;
        assistant.role = "ASSISTANT";
        assistant.content = partial;
        assistant.runId = runId;
        assistant.createdAt = now;
        messageMapper.insert(assistant);
        return assistant;
    }

    private void requireIdle(long sessionId) {
        if (runMapper.findOpenBySession(sessionId).isPresent()) {
            throw new IllegalArgumentException("会话正在运行或排队中，请先等待完成或取消");
        }
    }

    private void resetRuntimeBinding(long workspaceId, SessionRow session) {
        if (session.agentKind == null || "NATIVE".equals(session.agentKind)) {
            return;
        }
        AgentExecutionPort port = findExecutionPort(session.agentKind);
        if (port == null) {
            return;
        }
        try {
            port.resetSession(workspaceId, session.id);
        } catch (RuntimeException e) {
            log.warn("重置外部会话绑定失败（session={}）：{}", session.id, e.getMessage());
        }
    }

    private void deleteRuntimeSession(long workspaceId, SessionRow session) {
        if (session.agentKind == null || "NATIVE".equals(session.agentKind)) {
            return;
        }
        AgentExecutionPort port = findExecutionPort(session.agentKind);
        if (port == null) {
            return;
        }
        try {
            port.deleteSession(workspaceId, session.id);
        } catch (RuntimeException e) {
            log.warn("清理外部会话失败（session={}）：{}", session.id, e.getMessage());
        }
    }

    private static Map<String, Object> readPayload(String payloadJson) {
        try {
            Object value = Json.mapper().readValue(
                    payloadJson == null || payloadJson.isBlank() ? "{}" : payloadJson, Object.class);
            if (value instanceof Map<?, ?> map) {
                Map<String, Object> copy = new LinkedHashMap<>();
                map.forEach((key, item) -> copy.put(String.valueOf(key), item));
                return copy;
            }
        } catch (Exception ignored) {
            // 损坏的事件载荷按空对象处理
        }
        return new LinkedHashMap<>();
    }

    /** 外部底座无法恢复 ACP 会话时的降级 prompt：从会话事件流重建最近上下文并按上下文预算裁剪。 */
    private String buildFallbackPrompt(long sessionId, int contextWindow) {
        List<SessionEventRow> events = sessionEventMapper.listBySession(sessionId);
        List<ChatMessage> transcript = new ArrayList<>();
        for (SessionEventRow event : events) {
            if (event.type == null) {
                continue;
            }
            Map<String, Object> payload = readPayload(event.payloadJson);
            switch (event.type) {
                case "CONTEXT_BOUNDARY" -> {
                    transcript.clear();
                    Object summary = payload.get("summary");
                    if (summary != null && !String.valueOf(summary).isBlank()) {
                        transcript.add(new ChatMessage("assistant", "【此前对话摘要】\n" + summary));
                    }
                }
                case "USER_MESSAGE" -> addTranscript(transcript, "user", payload.get("content"));
                case "ASSISTANT_MESSAGE" -> addTranscript(transcript, "assistant", payload.get("content"));
                case "TOOL_CALL" -> {
                    Object toolName = payload.get("toolName");
                    Object args = payload.get("argumentsJson");
                    String line = "（调用工具 " + (toolName == null ? "工具" : toolName)
                            + (args == null || String.valueOf(args).isBlank() ? ""
                                    : "：" + Texts.truncate(String.valueOf(args), 300)) + "）";
                    transcript.add(new ChatMessage("assistant", line));
                }
                case "TOOL_RESULT" -> {
                    boolean error = Boolean.TRUE.equals(payload.get("error"));
                    Object output = payload.get("output");
                    String line = "（工具" + (error ? "执行失败" : "执行完成")
                            + (output == null || String.valueOf(output).isBlank() ? ""
                                    : "：" + Texts.truncate(String.valueOf(output), 600)) + "）";
                    transcript.add(new ChatMessage("assistant", line));
                }
                default -> {
                    // 思考/计划/通知不进入降级 prompt
                }
            }
        }
        if (transcript.isEmpty()) {
            return null;
        }
        ContextBudget.Fit fit = ContextBudget.fitHistory(transcript, "", List.of(), contextWindow);
        if (fit.history().size() == 1 && "user".equals(fit.history().get(0).role())) {
            String single = Texts.truncate(fit.history().get(0).content(), 6000).strip();
            return single.isEmpty() ? null : single;
        }
        StringBuilder builder = new StringBuilder();
        for (ChatMessage message : fit.history()) {
            if (builder.length() > 0) {
                builder.append("\n\n");
            }
            builder.append("user".equals(message.role()) ? "用户：" : "助手：")
                    .append(Texts.truncate(message.content(), 6000));
        }
        String prompt = builder.toString().strip();
        return prompt.isEmpty() ? null : prompt;
    }

    private static void addTranscript(List<ChatMessage> transcript, String role, Object content) {
        if (content == null) {
            return;
        }
        String text = String.valueOf(content).strip();
        if (!text.isEmpty()) {
            transcript.add(new ChatMessage(role, text));
        }
    }

    private String currentContextTranscript(long sessionId) {
        StringBuilder transcript = new StringBuilder();
        for (SessionEventRow event : sessionEventMapper.listBySession(sessionId)) {
            if ("CONTEXT_BOUNDARY".equals(event.type)) {
                transcript.setLength(0);
                continue;
            }
            Map<String, Object> payload = readPayload(event.payloadJson);
            switch (event.type == null ? "" : event.type) {
                case "USER_MESSAGE" -> transcript.append("用户：")
                        .append(Texts.truncate(String.valueOf(payload.getOrDefault("content", "")), 2000)).append('\n');
                case "ASSISTANT_MESSAGE" -> transcript.append("助手：")
                        .append(Texts.truncate(String.valueOf(payload.getOrDefault("content", "")), 2000)).append('\n');
                case "TOOL_CALL" -> transcript.append("工具调用：")
                        .append(payload.getOrDefault("toolName", "工具")).append('\n');
                default -> {
                }
            }
        }
        return transcript.toString().strip();
    }

    private String summarizeContext(long workspaceId, SessionRow session, String transcript) {
        AgentProfileRow agent = resolveAgentProfile(workspaceId, session);
        String modelProfileId = agent != null && agent.modelProfileId != null
                ? String.valueOf(agent.modelProfileId) : null;
        List<ChatMessage> messages = List.of(
                new ChatMessage("system",
                        "你是会话压缩助手。请把下面的对话压缩为结构化摘要：用户目标、已确认事实与口径、"
                                + "关键文件/改动、未决事项。只输出摘要正文，400 字以内。"),
                new ChatMessage("user", Texts.truncate(transcript, 12000)));
        StringBuilder summary = new StringBuilder();
        try {
            modelGateway.stream(new ModelRequest(modelProfileId, String.valueOf(workspaceId), null,
                    messages, List.of()), chunk -> {
                        if (chunk.textDelta() != null) {
                            summary.append(chunk.textDelta());
                        }
                    });
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("生成会话摘要失败：" + Errors.message(e));
        }
        String text = summary.toString().strip();
        if (text.isEmpty()) {
            throw new IllegalArgumentException("生成会话摘要失败，请检查模型配置");
        }
        return Texts.truncate(text, 4000);
    }

    private Object sessionLock(long sessionId) {
        return sessionLocks.computeIfAbsent(sessionId, key -> new Object());
    }

    private void recordTelemetry(long workspaceId, String event, Map<String, Object> attributes) {
        try {
            slotRegistry.get(SlotType.TELEMETRY, TelemetryExporter.class, workspaceId).record(event, attributes);
        } catch (RuntimeException ignored) {
            // 遥测失败不影响主流程
        }
    }

    private void finishLlmSpan(long runId, ActiveRun active, String status, Object response,
            String errorMessage, Instant finishedAt) {
        if (active.llmSpanId == null) {
            return;
        }
        long durationMs = active.llmStartedAt == null ? 0
                : Math.max(0, Duration.between(active.llmStartedAt, finishedAt).toMillis());
        traceRecorder.recordSpan(new TraceRecorder.Span(
                active.workspaceId, runId, active.sessionId, active.traceId,
                active.llmSpanId, null, active.llmSeq, "LLM_CALL", "LLM_CALL", status,
                null, null, active.promptTokens.get(), active.completionTokens.get(),
                active.llmStartedAt, finishedAt, durationMs, errorMessage,
                active.llmRequestJson,
                response == null ? null : Json.stringifyOrFallback(response, "{}"),
                null));
    }

    private void finishTraceRun(long runId, ActiveRun active, String status, String errorCode,
            String errorMessage, Instant finishedAt) {
        if (active.traceId == null) {
            return;
        }
        long durationMs = active.llmStartedAt == null ? 0
                : Math.max(0, Duration.between(active.llmStartedAt, finishedAt).toMillis());
        traceRecorder.recordRun(new TraceRecorder.RunSummary(
                active.workspaceId, runId, active.sessionId, active.traceId, status, null,
                active.promptTokens.get(), active.completionTokens.get(), durationMs,
                errorCode, errorMessage, active.llmStartedAt, finishedAt,
                active.llmStartedAt, finishedAt));
        traceRecorder.recordEvent(new TraceRecorder.Event(
                java.util.UUID.randomUUID().toString(), active.workspaceId, runId, active.traceId,
                active.llmSpanId, active.llmSeq, "run.finished", "Run finished", status,
                Json.stringifyOrFallback(Map.of(
                        "promptTokens", active.promptTokens.get(),
                        "completionTokens", active.completionTokens.get()), "{}"), finishedAt));
        traceRecorder.clearSeq(runId);
    }

    private AgentExecutionPort findExecutionPort(String kind) {
        for (AgentExecutionPort port : executionPorts) {
            if (port.supports(kind)) {
                return port;
            }
        }
        return null;
    }

    private SessionRow requireOwnedSession(long workspaceId, long userId, long sessionId) {
        return sessionMapper.findOwned(sessionId, workspaceId, userId)
                .orElseThrow(() -> new NotFoundException("会话不存在"));
    }

    private AgentProfileRow resolveAgentProfile(long workspaceId, SessionRow session) {
        AgentProfileRow agent = session.agentProfileId == null ? null
                : agentProfileMapper.findById(session.agentProfileId, workspaceId).orElse(null);
        if (agent != null && (agent.enabled == null || agent.enabled)) {
            return agent;
        }
        return agentProfileMapper.findDefaultByWorkspace(workspaceId).orElse(null);
    }

    /** Agent 绑定的技能组合 + 本次对话临时选择的技能，合并为系统提示词中的技能段。 */
    private String buildSkillPrompt(long workspaceId, AgentProfileRow agentProfile, String requestedSkillKey) {
        List<String> parts = new ArrayList<>();
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        if (agentProfile != null) {
            for (String key : AgentProfileService.parseSkillKeys(agentProfile.skillKeysJson)) {
                appendSkillPrompt(workspaceId, key, false, seen, parts);
            }
        }
        if (requestedSkillKey != null && !requestedSkillKey.isBlank()) {
            appendSkillPrompt(workspaceId, requestedSkillKey.trim(), true, seen, parts);
        }
        return parts.isEmpty() ? null : String.join("\n\n", parts);
    }

    private void appendSkillPrompt(long workspaceId, String key, boolean strict,
            LinkedHashSet<String> seen, List<String> parts) {
        if (key == null || key.isBlank() || !seen.add(key)) {
            return;
        }
        ExtensionManager.PluginSkill pluginSkill = extensionManager.findSkill(key).orElse(null);
        if (pluginSkill != null) {
            parts.add("### 技能：" + pluginSkill.name() + "\n" + pluginSkill.prompt().strip());
            return;
        }
        SkillRow row = skillMapper.findByKey(workspaceId, key)
                .filter(item -> item.enabled == null || item.enabled)
                .orElse(null);
        if (row != null) {
            parts.add("### 技能：" + row.name + "\n" + row.promptMd.strip());
            return;
        }
        if (strict) {
            throw new IllegalArgumentException("未知技能：" + key);
        }
    }

    private RunRow requireOwnedRun(long workspaceId, long userId, long runId) {
        RunRow run = runMapper.findById(runId).orElseThrow(() -> new NotFoundException("Run 不存在"));
        sessionMapper.findOwned(run.sessionId, workspaceId, userId)
                .orElseThrow(() -> new NotFoundException("Run 不存在"));
        return run;
    }

    private static boolean isTerminal(String status) {
        return "COMPLETED".equals(status) || "FAILED".equals(status) || "CANCELLED".equals(status);
    }

    private SessionView toView(SessionRow row) {
        return new SessionView(row.id, row.title, row.createdAt, row.updatedAt, row.agentProfileId,
                row.agentKind == null ? "NATIVE" : row.agentKind);
    }

    private RunView toView(RunRow row) {
        return new RunView(row.id, row.sessionId, row.status,
                row.promptTokens == null ? null : row.promptTokens.longValue(),
                row.completionTokens == null ? null : row.completionTokens.longValue(),
                row.errorCode, row.errorMessage, row.startedAt, row.finishedAt);
    }
}
