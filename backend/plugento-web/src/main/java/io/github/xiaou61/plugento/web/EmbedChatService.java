package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AccountApi;
import io.github.xiaou61.plugento.kernel.api.chat.ChatApi;
import io.github.xiaou61.plugento.kernel.api.chat.MessageView;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.chat.RunView;
import io.github.xiaou61.plugento.kernel.api.chat.SessionDetail;
import io.github.xiaou61.plugento.kernel.api.common.RateLimitExceededException;
import io.github.xiaou61.plugento.web.persistence.EmbedConversationMapper;
import io.github.xiaou61.plugento.web.persistence.EmbedConversationRow;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/**
 * 网页嵌入对话（ADR-0085）：以嵌入应用创建者身份为匿名访客维护独立会话并发起 Run，
 * 返回绑定 Agent 的回复文本；访客只能访问自己 visitorId 对应的会话（按 app+visitor 串行执行）。
 */
@Service
public class EmbedChatService {

    static final int MAX_MESSAGE_LENGTH = 4000;
    private static final Pattern VISITOR_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{8,64}$");
    private static final Set<String> TERMINAL_STATUSES = Set.of("COMPLETED", "FAILED", "CANCELLED", "INTERRUPTED");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int LOCK_STRIPES = 64;
    private static final long RUN_POLL_INTERVAL_MS = 200L;
    private static final int RUN_POLL_ATTEMPTS = 300;

    public record EmbedReply(String reply, String status, String visitorId) {}

    private final EmbedConversationMapper conversationMapper;
    private final ChatApi chatApi;
    private final AccountApi accountApi;
    private final EmbedRateLimiter rateLimiter;
    private final Object[] locks = new Object[LOCK_STRIPES];

    public EmbedChatService(EmbedConversationMapper conversationMapper, ChatApi chatApi, AccountApi accountApi,
            EmbedRateLimiter rateLimiter) {
        this.conversationMapper = conversationMapper;
        this.chatApi = chatApi;
        this.accountApi = accountApi;
        this.rateLimiter = rateLimiter;
        for (int i = 0; i < LOCK_STRIPES; i++) {
            locks[i] = new Object();
        }
    }

    public EmbedReply send(EmbedAppService.PublicEmbedApp app, String rawVisitorId, String rawMessage) {
        String message = rawMessage == null ? "" : rawMessage.trim();
        if (message.isEmpty() || message.length() > MAX_MESSAGE_LENGTH) {
            throw new IllegalArgumentException("消息内容不能为空且不超过 " + MAX_MESSAGE_LENGTH + " 字符");
        }
        String visitorId;
        if (rawVisitorId == null || rawVisitorId.isBlank()) {
            byte[] bytes = new byte[8];
            RANDOM.nextBytes(bytes);
            visitorId = "v_" + HexFormat.of().formatHex(bytes);
        } else {
            visitorId = rawVisitorId.trim();
            if (!VISITOR_PATTERN.matcher(visitorId).matches()) {
                throw new IllegalArgumentException("visitorId 不合法（8~64 位字母、数字、下划线或连字符）");
            }
        }
        if (!rateLimiter.tryAcquire("embed:" + app.id() + ":" + visitorId, System.currentTimeMillis())) {
            throw new RateLimitExceededException("请求过于频繁，请稍后再试");
        }
        AccountApi.MemberDetail serviceUser = requireServiceUser(app);
        Object lock = locks[Math.floorMod((app.id() + ":" + visitorId).hashCode(), LOCK_STRIPES)];
        synchronized (lock) {
            long sessionId = resolveSession(app, visitorId, serviceUser.userId());
            RunView run = chatApi.startRun(app.workspaceId(), serviceUser.userId(), sessionId, message, List.of(), null);
            run = awaitTerminal(app, serviceUser.userId(), run);
            SessionDetail detail = chatApi.getSession(app.workspaceId(), serviceUser.userId(), sessionId);
            String reply = assistantReply(detail, run.id());
            String status = run.status() == null ? "UNKNOWN" : run.status();
            if (reply == null || reply.isBlank()) {
                reply = "COMPLETED".equals(status) ? "（空回复）" : "抱歉，消息处理失败，请稍后重试";
            }
            return new EmbedReply(reply, status, visitorId);
        }
    }

    private AccountApi.MemberDetail requireServiceUser(EmbedAppService.PublicEmbedApp app) {
        AccountApi.MemberDetail detail;
        try {
            detail = accountApi.getMemberDetail(app.workspaceId(), app.createdBy());
        } catch (NotFoundException e) {
            throw new NotFoundException("嵌入应用不可用");
        }
        if (!"ACTIVE".equals(detail.status())) {
            throw new NotFoundException("嵌入应用不可用");
        }
        return detail;
    }

    private long resolveSession(EmbedAppService.PublicEmbedApp app, String visitorId, long serviceUserId) {
        EmbedConversationRow conversation = conversationMapper.findByVisitor(app.id(), visitorId).orElse(null);
        if (conversation != null && sessionReusable(app, conversation.sessionId, serviceUserId)) {
            return conversation.sessionId;
        }
        long sessionId = chatApi.createSession(app.workspaceId(), serviceUserId, "网页嵌入：" + app.name(),
                app.agentProfileId()).id();
        Instant now = Instant.now();
        if (conversation == null) {
            EmbedConversationRow row = new EmbedConversationRow();
            row.embedAppId = app.id();
            row.workspaceId = app.workspaceId();
            row.visitorId = visitorId;
            row.sessionId = sessionId;
            row.createdAt = now;
            row.updatedAt = now;
            conversationMapper.insert(row);
        } else {
            conversationMapper.updateSession(conversation.id, sessionId, now);
        }
        return sessionId;
    }

    private boolean sessionReusable(EmbedAppService.PublicEmbedApp app, long sessionId, long serviceUserId) {
        try {
            SessionDetail detail = chatApi.getSession(app.workspaceId(), serviceUserId, sessionId);
            if (detail.session() == null) {
                return false;
            }
            Long boundAgent = detail.session().agentProfileId();
            return boundAgent != null && boundAgent == app.agentProfileId();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private RunView awaitTerminal(EmbedAppService.PublicEmbedApp app, long serviceUserId, RunView run) {
        RunView current = run;
        for (int i = 0; i < RUN_POLL_ATTEMPTS && !TERMINAL_STATUSES.contains(current.status()); i++) {
            try {
                Thread.sleep(RUN_POLL_INTERVAL_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            current = chatApi.getRun(app.workspaceId(), serviceUserId, run.id());
        }
        return current;
    }

    private static String assistantReply(SessionDetail detail, long runId) {
        String fallback = null;
        for (MessageView message : detail.messages()) {
            if (!"ASSISTANT".equals(message.role()) || message.content() == null) {
                continue;
            }
            fallback = message.content();
            if (message.runId() != null && message.runId() == runId) {
                return message.content();
            }
        }
        return fallback;
    }
}
