package io.github.xiaou61.plugento.knowledge;

import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.kernel.api.chat.ChatApi;
import io.github.xiaou61.plugento.kernel.api.chat.MessageView;
import io.github.xiaou61.plugento.kernel.api.chat.SessionDetail;
import io.github.xiaou61.plugento.kernel.api.chat.SessionRole;
import io.github.xiaou61.plugento.kernel.api.core.ChatMessage;
import io.github.xiaou61.plugento.kernel.api.knowledge.MemoryApi;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import io.github.xiaou61.plugento.kernel.api.model.ModelChunk;
import io.github.xiaou61.plugento.kernel.api.model.ModelGateway;
import io.github.xiaou61.plugento.kernel.api.model.ModelRequest;
import io.github.xiaou61.plugento.knowledge.persistence.MemoryMapper;
import io.github.xiaou61.plugento.knowledge.persistence.MemoryRow;
import io.github.xiaou61.plugento.knowledge.persistence.SessionSummaryMapper;
import io.github.xiaou61.plugento.knowledge.persistence.SessionSummaryRow;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 长期记忆（工作区共享/个人）与滚动会话摘要：显式写入、可查看可删除；超阈值会话异步摘要。 */
@Service
public class MemoryService implements MemoryApi {

    private static final Logger log = LoggerFactory.getLogger(MemoryService.class);

    private final MemoryMapper memoryMapper;
    private final SessionSummaryMapper summaryMapper;
    private final ObjectProvider<ChatApi> chatApiProvider;
    private final ModelGateway modelGateway;
    private final PlatformSettingsApi settingsApi;

    public MemoryService(MemoryMapper memoryMapper, SessionSummaryMapper summaryMapper,
            ObjectProvider<ChatApi> chatApiProvider, ModelGateway modelGateway, PlatformSettingsApi settingsApi) {
        this.memoryMapper = memoryMapper;
        this.summaryMapper = summaryMapper;
        this.chatApiProvider = chatApiProvider;
        this.modelGateway = modelGateway;
        this.settingsApi = settingsApi;
    }

    @Override
    public List<MemoryView> list(long workspaceId, long userId) {
        return memoryMapper.listVisible(workspaceId, userId).stream().map(this::toView).toList();
    }

    @Override
    @Transactional
    public MemoryView create(long workspaceId, long actorId, String title, String content, boolean shared,
            Long agentProfileId, boolean allowShared) {
        if (shared && !allowShared) {
            throw new IllegalArgumentException("仅管理员可以创建共享记忆");
        }
        String cleanTitle = requireText(title, "title", 200);
        String cleanContent = requireText(content, "content", 10000);
        Instant now = Instant.now();
        MemoryRow row = new MemoryRow();
        row.workspaceId = workspaceId;
        row.agentProfileId = agentProfileId;
        row.userId = shared ? null : actorId;
        row.title = cleanTitle;
        row.content = cleanContent;
        row.status = "ACTIVE";
        row.createdBy = actorId;
        row.createdAt = now;
        row.updatedAt = now;
        memoryMapper.insert(row);
        Map<String, Object> after = snapshot(row);
        after.put("id", row.id);
        AuditChanges.record(null, after);
        return toView(row);
    }

    @Override
    @Transactional
    public void delete(long workspaceId, long actorId, boolean admin, long id) {
        MemoryRow row = memoryMapper.find(id, workspaceId)
                .orElseThrow(() -> new IllegalArgumentException("记忆不存在：" + id));
        boolean personal = row.userId != null;
        if (personal ? (!row.userId.equals(actorId) && !admin) : !admin) {
            throw new IllegalArgumentException("无权删除该记忆");
        }
        Map<String, Object> before = snapshot(row);
        memoryMapper.softDelete(id, workspaceId, Instant.now());
        AuditChanges.record(before, null);
    }

    public List<MemoryRow> listForContext(long workspaceId, long userId, Long agentProfileId) {
        return memoryMapper.listForContext(workspaceId, userId, agentProfileId);
    }

    public SessionSummaryRow summary(long sessionId) {
        return summaryMapper.find(sessionId).orElse(null);
    }

    @Override
    public SessionSummaryView getSessionSummary(long workspaceId, long userId, long sessionId) {
        ChatApi chatApi = requireChatApi();
        // 只做可见性校验，不再拉取整份会话详情（消息/事件/反馈）来鉴权
        chatApi.requireSessionAccess(workspaceId, userId, sessionId, SessionRole.VIEWER);
        return toSummaryView(sessionId, summaryMapper.find(sessionId).orElse(null));
    }

    @Override
    public SessionSummaryView refreshSessionSummary(long workspaceId, long userId, long sessionId) {
        ChatApi chatApi = requireChatApi();
        SessionDetail detail = chatApi.getSession(workspaceId, userId, sessionId);
        int keepRecent = settingsApi.getInt(workspaceId, "memory.keepRecent");
        if (detail.messages().size() <= keepRecent) {
            throw new IllegalArgumentException("会话消息不足，无法生成会话纪要（至少需要 " + (keepRecent + 1) + " 条消息）");
        }
        boolean generated;
        try {
            generated = summarize(workspaceId, userId, sessionId, chatApi, 0, keepRecent, true);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("生成会话纪要失败：" + (e.getMessage() == null ? "模型调用失败" : e.getMessage()));
        }
        SessionSummaryRow latest = summaryMapper.find(sessionId).orElse(null);
        if (!generated && (latest == null || latest.summary == null || latest.summary.isBlank())) {
            throw new IllegalArgumentException("生成会话纪要失败，请检查模型配置");
        }
        return toSummaryView(sessionId, latest);
    }

    private ChatApi requireChatApi() {
        ChatApi chatApi = chatApiProvider.getIfAvailable();
        if (chatApi == null) {
            throw new IllegalStateException("会话服务不可用");
        }
        return chatApi;
    }

    private static SessionSummaryView toSummaryView(long sessionId, SessionSummaryRow row) {
        if (row == null) {
            return new SessionSummaryView(sessionId, null, null, null);
        }
        return new SessionSummaryView(sessionId, row.summary, row.coveredUntilMessageId, row.updatedAt);
    }

    /** 会话消息超过阈值时，把较早消息（保留最近若干条）异步压缩为摘要；失败不影响主流程。 */
    public void maybeSummarize(long workspaceId, long userId, long sessionId) {
        try {
            if (!settingsApi.getBoolean(workspaceId, "memory.autoSummarize")) {
                return;
            }
            ChatApi chatApi = chatApiProvider.getIfAvailable();
            if (chatApi == null) {
                return;
            }
            int threshold = settingsApi.getInt(workspaceId, "memory.summaryThreshold");
            int keepRecent = settingsApi.getInt(workspaceId, "memory.keepRecent");
            summarize(workspaceId, userId, sessionId, chatApi, threshold, keepRecent, false);
        } catch (RuntimeException e) {
            log.warn("生成会话摘要失败（session={}）：{}", sessionId, e.getMessage());
        }
    }

    private final java.util.concurrent.ConcurrentHashMap<Long, Object> summaryLocks =
            new java.util.concurrent.ConcurrentHashMap<>();

    private boolean summarize(long workspaceId, long userId, long sessionId, ChatApi chatApi, int threshold,
            int keepRecent, boolean force) {
        Object lock = summaryLocks.computeIfAbsent(sessionId, id -> new Object());
        synchronized (lock) {
            return summarizeLocked(workspaceId, userId, sessionId, chatApi, threshold, keepRecent, force);
        }
    }

    private boolean summarizeLocked(long workspaceId, long userId, long sessionId, ChatApi chatApi, int threshold,
            int keepRecent, boolean force) {
        SessionDetail detail = chatApi.getSession(workspaceId, userId, sessionId);
        List<MessageView> messages = detail.messages();
        if (!force && messages.size() <= threshold) {
            return false;
        }
        int olderCount = messages.size() - keepRecent;
        if (olderCount <= 0) {
            return false;
        }
        long lastOlderId = messages.get(olderCount - 1).id();
        SessionSummaryRow existing = summaryMapper.find(sessionId).orElse(null);
        if (!force && existing != null && existing.coveredUntilMessageId != null
                && existing.coveredUntilMessageId >= lastOlderId) {
            return false;
        }
        StringBuilder transcript = new StringBuilder();
        if (existing != null && existing.summary != null && !existing.summary.isBlank()) {
            transcript.append("已有摘要：").append(existing.summary).append("\n\n");
        }
        for (int i = 0; i < olderCount && transcript.length() < 4000; i++) {
            MessageView message = messages.get(i);
            transcript.append(message.role()).append("：")
                    .append(truncate(message.content(), 400)).append('\n');
        }
        ModelRequest request = new ModelRequest(null, String.valueOf(workspaceId), null, List.of(
                new ChatMessage("system",
                        "你是会话摘要助手。请把下面的对话压缩为结构化摘要：用户目标、已确认事实与口径、"
                                + "未决事项、关键文件/产物。只输出摘要正文，200 字以内。"),
                new ChatMessage("user", transcript.toString())), List.of());
        StringBuilder summary = new StringBuilder();
        modelGateway.stream(request, chunk -> {
            if (chunk.textDelta() != null) {
                summary.append(chunk.textDelta());
            }
        });
        String text = summary.toString().trim();
        if (text.isEmpty()) {
            return false;
        }
        Instant now = Instant.now();
        SessionSummaryRow row = new SessionSummaryRow();
        row.sessionId = sessionId;
        row.workspaceId = workspaceId;
        row.summary = truncate(text, 4000);
        row.coveredUntilMessageId = lastOlderId;
        row.createdAt = now;
        row.updatedAt = now;
        summaryMapper.upsert(row);
        return true;
    }

    private MemoryView toView(MemoryRow row) {
        return new MemoryView(row.id, row.title, row.content, row.userId == null, row.agentProfileId, row.userId,
                row.createdAt, row.updatedAt);
    }

    private static Map<String, Object> snapshot(MemoryRow row) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("title", row.title);
        out.put("content", row.content);
        out.put("shared", row.userId == null);
        out.put("agentProfileId", row.agentProfileId);
        return out;
    }

    private static String requireText(String value, String field, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " 不能为空");
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new IllegalArgumentException(field + " 长度不能超过 " + maxLength);
        }
        return trimmed;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
