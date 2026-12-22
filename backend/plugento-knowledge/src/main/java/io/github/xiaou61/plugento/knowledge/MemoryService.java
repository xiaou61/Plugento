package io.github.xiaou61.plugento.knowledge;

import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.kernel.api.chat.ChatApi;
import io.github.xiaou61.plugento.kernel.api.chat.MessageView;
import io.github.xiaou61.plugento.kernel.api.chat.SessionDetail;
import io.github.xiaou61.plugento.kernel.api.core.ChatMessage;
import io.github.xiaou61.plugento.kernel.api.knowledge.MemoryApi;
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
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 长期记忆（工作区共享/个人）与滚动会话摘要：显式写入、可查看可删除；超阈值会话异步摘要。 */
@Service
@ConditionalOnProperty(prefix = "plugento.knowledge", name = "enabled", havingValue = "true")
public class MemoryService implements MemoryApi {

    private static final Logger log = LoggerFactory.getLogger(MemoryService.class);
    private static final int SUMMARY_THRESHOLD_MESSAGES = 10;
    private static final int KEEP_RECENT_MESSAGES = 4;

    private final MemoryMapper memoryMapper;
    private final SessionSummaryMapper summaryMapper;
    private final ObjectProvider<ChatApi> chatApiProvider;
    private final ModelGateway modelGateway;

    public MemoryService(MemoryMapper memoryMapper, SessionSummaryMapper summaryMapper,
            ObjectProvider<ChatApi> chatApiProvider, ModelGateway modelGateway) {
        this.memoryMapper = memoryMapper;
        this.summaryMapper = summaryMapper;
        this.chatApiProvider = chatApiProvider;
        this.modelGateway = modelGateway;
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

    /** 会话消息超过阈值时，把较早消息（保留最近 4 条）异步压缩为摘要；失败不影响主流程。 */
    public void maybeSummarize(long workspaceId, long userId, long sessionId) {
        try {
            ChatApi chatApi = chatApiProvider.getIfAvailable();
            if (chatApi == null) {
                return;
            }
            SessionDetail detail = chatApi.getSession(workspaceId, userId, sessionId);
            List<MessageView> messages = detail.messages();
            if (messages.size() <= SUMMARY_THRESHOLD_MESSAGES) {
                return;
            }
            int olderCount = messages.size() - KEEP_RECENT_MESSAGES;
            long lastOlderId = messages.get(olderCount - 1).id();
            SessionSummaryRow existing = summaryMapper.find(sessionId).orElse(null);
            if (existing != null && existing.coveredUntilMessageId != null
                    && existing.coveredUntilMessageId >= lastOlderId) {
                return;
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
                return;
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
        } catch (RuntimeException e) {
            log.warn("生成会话摘要失败（session={}）：{}", sessionId, e.getMessage());
        }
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
