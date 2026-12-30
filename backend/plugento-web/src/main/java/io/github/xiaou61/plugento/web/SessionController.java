package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.chat.AccessDeniedException;
import io.github.xiaou61.plugento.kernel.api.chat.ChatApi;
import io.github.xiaou61.plugento.kernel.api.chat.BranchMergeResult;
import io.github.xiaou61.plugento.kernel.api.chat.ChatMention;
import io.github.xiaou61.plugento.kernel.api.chat.CreateShareLinkResult;
import io.github.xiaou61.plugento.kernel.api.chat.RunView;
import io.github.xiaou61.plugento.kernel.api.chat.SessionDetail;
import io.github.xiaou61.plugento.kernel.api.chat.SessionEventView;
import io.github.xiaou61.plugento.kernel.api.chat.SessionMemberResult;
import io.github.xiaou61.plugento.kernel.api.chat.SessionMembersView;
import io.github.xiaou61.plugento.kernel.api.chat.SessionRole;
import io.github.xiaou61.plugento.kernel.api.chat.SessionShareLinkView;
import io.github.xiaou61.plugento.kernel.api.chat.SessionStreamEvent;
import io.github.xiaou61.plugento.kernel.api.chat.SessionSubscription;
import io.github.xiaou61.plugento.kernel.api.chat.SessionView;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/v1/sessions")
public class SessionController {

    public record CreateSessionRequest(String title, Long agentProfileId) {}

    public record StartRunRequest(String content, java.util.List<Long> attachmentIds, String skillKey,
            List<MentionRequest> mentions) {}

    public record MentionRequest(String type, Long id, String label) {}

    public record ChatMessageRequest(String content, List<MentionRequest> mentions) {}

    public record EditChatMessageRequest(String content) {}

    public record ShareLinkRequest(Integer expiresInHours) {}

    public record RewindRequest(Long eventId) {}

    public record ForkRequest(Long throughEventId, String title, java.math.BigDecimal tokenLimitM) {}

    public record MergeBranchRequest(List<Long> cherryPickEventIds, String artifactConflictPolicy) {}

    public record BranchQuotaRequest(java.math.BigDecimal tokenLimitM) {}

    public record AddMemberRequest(Long userId, String role) {}

    public record UpdateMemberRequest(String role) {}

    public record TransferOwnerRequest(Long userId) {}

    private final ChatApi chatApi;
    /** 会话 SSE 心跳（每 15s 发 comment `: ping` 防代理空闲断开）；daemon 线程，单实例内存态。 */
    private final ScheduledExecutorService pingScheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "session-sse-ping");
        thread.setDaemon(true);
        return thread;
    });

    public SessionController(ChatApi chatApi) {
        this.chatApi = chatApi;
    }

    @PreDestroy
    void shutdownPingScheduler() {
        pingScheduler.shutdownNow();
    }

    @AuditAction(action = "session.create", description = "新建会话", targetType = "session")
    @PostMapping
    public SessionView create(@RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody(required = false) CreateSessionRequest request, HttpServletRequest http) {
        Long agentProfileId = request == null ? null : request.agentProfileId();
        Long boundAgentId = boundAgentId(http);
        if (boundAgentId != null) {
            if (agentProfileId != null && !agentProfileId.equals(boundAgentId)) {
                throw new AccessDeniedException("该 API Key 仅可访问绑定的 Agent");
            }
            agentProfileId = boundAgentId;
        }
        return chatApi.createSession(user.workspaceId(), user.userId(),
                request == null ? null : request.title(), agentProfileId);
    }

    @GetMapping
    public PageResult<SessionView> list(@RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return chatApi.listSessions(user.workspaceId(), user.userId(), PageQuery.of(page, size));
    }

    @GetMapping("/search")
    public PageResult<SessionView> search(@RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(defaultValue = "") String q,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return chatApi.searchSessions(user.workspaceId(), user.userId(), q, PageQuery.of(page, size));
    }

    @GetMapping("/{sessionId}")
    public SessionDetail get(@RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long sessionId) {
        return chatApi.getSession(user.workspaceId(), user.userId(), sessionId);
    }

    @AuditAction(action = "session.context.reset", description = "清空会话上下文", targetType = "session")
    @PostMapping("/{sessionId}/context/reset")
    public SessionDetail resetContext(@RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long sessionId) {
        return chatApi.resetContext(user.workspaceId(), user.userId(), sessionId);
    }

    @AuditAction(action = "session.compact", description = "压缩会话上下文", targetType = "session")
    @PostMapping("/{sessionId}/compact")
    public SessionDetail compact(@RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long sessionId) {
        return chatApi.compactSession(user.workspaceId(), user.userId(), sessionId);
    }

    @AuditAction(action = "session.rewind", description = "回退会话到指定事件", targetType = "session")
    @PostMapping("/{sessionId}/rewind")
    public SessionDetail rewind(@RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long sessionId,
            @RequestBody(required = false) RewindRequest request) {
        if (request == null || request.eventId() == null) {
            throw new IllegalArgumentException("缺少 eventId");
        }
        return chatApi.rewindSession(user.workspaceId(), user.userId(), sessionId, request.eventId());
    }

    @AuditAction(action = "session.fork", description = "创建分支会话", targetType = "session")
    @PostMapping("/{sessionId}/fork")
    public SessionView fork(@RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long sessionId,
            @RequestBody(required = false) ForkRequest request) {
        return chatApi.createBranch(user.workspaceId(), user.userId(), sessionId,
                request == null ? null : request.throughEventId(),
                request == null ? null : request.title(),
                request == null ? null : request.tokenLimitM());
    }

    @AuditAction(action = "session.branch.merge", description = "采纳分支到主线", targetType = "session")
    @PostMapping("/{sessionId}/merge")
    public BranchMergeResult merge(@RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long sessionId,
            @RequestBody(required = false) MergeBranchRequest request) {
        return chatApi.mergeBranch(user.workspaceId(), user.userId(), sessionId,
                request == null ? null : request.cherryPickEventIds(),
                request == null ? null : request.artifactConflictPolicy());
    }

    @AuditAction(action = "session.branch.update", description = "修改分支配额", targetType = "session")
    @PatchMapping("/{sessionId}/branch")
    public SessionView updateBranch(@RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long sessionId,
            @RequestBody(required = false) BranchQuotaRequest request) {
        return chatApi.updateBranchQuota(user.workspaceId(), user.userId(), sessionId,
                request == null ? null : request.tokenLimitM());
    }

    @AuditAction(action = "session.delete", description = "删除会话", targetType = "session")
    @DeleteMapping("/{sessionId}")
    public ResponseEntity<Void> delete(@RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long sessionId) {
        chatApi.deleteSession(user.workspaceId(), user.userId(), sessionId);
        return ResponseEntity.noContent().build();
    }

    @AuditAction(action = "run.start", description = "发起 Agent 运行", targetType = "run")
    @PostMapping("/{sessionId}/runs")
    public RunView startRun(@RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long sessionId,
            @RequestBody StartRunRequest request,
            HttpServletRequest http) {
        requireBoundAgentSession(user, sessionId, http);
        RunView run = chatApi.startRun(user.workspaceId(), user.userId(), sessionId,
                request == null ? null : request.content(),
                request == null ? null : request.attachmentIds(),
                request == null ? null : request.skillKey(),
                mapMentions(request == null ? null : request.mentions()));
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(run.id()));
        return run;
    }

    @GetMapping("/{sessionId}/members")
    public SessionMembersView members(@RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long sessionId) {
        return chatApi.getSessionMembers(user.workspaceId(), user.userId(), sessionId);
    }

    @AuditAction(action = "session.member.add", description = "添加会话成员", targetType = "session")
    @PostMapping("/{sessionId}/members")
    public SessionMembersView addMember(@RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long sessionId,
            @RequestBody(required = false) AddMemberRequest request,
            HttpServletRequest http) {
        if (request == null || request.userId() == null) {
            throw new IllegalArgumentException("缺少 userId");
        }
        SessionMemberResult result = chatApi.addSessionMember(user.workspaceId(), user.userId(), sessionId,
                request.userId(), request.role());
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(sessionId));
        if (!result.created()) {
            // 已存在该成员时按改角色处理（ADR-0034）
            http.setAttribute(WebAuditSupport.ACTION_ATTRIBUTE, "session.member.update");
            http.setAttribute(WebAuditSupport.DESCRIPTION_ATTRIBUTE, "修改会话成员角色");
        }
        return result.members();
    }

    @AuditAction(action = "session.member.update", description = "修改会话成员角色", targetType = "session")
    @PatchMapping("/{sessionId}/members/{userId}")
    public SessionMembersView updateMember(@RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long sessionId,
            @PathVariable long userId,
            @RequestBody(required = false) UpdateMemberRequest request,
            HttpServletRequest http) {
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(sessionId));
        return chatApi.updateSessionMemberRole(user.workspaceId(), user.userId(), sessionId, userId,
                request == null ? null : request.role());
    }

    @AuditAction(action = "session.member.remove", description = "移除会话成员", targetType = "session")
    @DeleteMapping("/{sessionId}/members/{userId}")
    public ResponseEntity<Void> removeMember(@RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long sessionId,
            @PathVariable long userId,
            HttpServletRequest http) {
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(sessionId));
        chatApi.removeSessionMember(user.workspaceId(), user.userId(), sessionId, userId);
        return ResponseEntity.noContent().build();
    }

    /** 转移会话所有者（仅 Owner，目标须已是成员；原所有者降为编辑者）。 */
    @AuditAction(action = "session.owner.transfer", description = "转移会话所有者", targetType = "session")
    @PostMapping("/{sessionId}/owner")
    public SessionMembersView transferOwner(@RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long sessionId,
            @RequestBody(required = false) TransferOwnerRequest request,
            HttpServletRequest http) {
        if (request == null || request.userId() == null) {
            throw new IllegalArgumentException("缺少 userId");
        }
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(sessionId));
        return chatApi.transferSessionOwner(user.workspaceId(), user.userId(), sessionId, request.userId());
    }

    /** 成员主动退出会话（非 Owner；Owner 需先转让）。 */
    @AuditAction(action = "session.member.leave", description = "退出会话", targetType = "session")
    @DeleteMapping("/{sessionId}/members/me")
    public ResponseEntity<Void> leaveSession(@RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long sessionId,
            HttpServletRequest http) {
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(sessionId));
        chatApi.leaveSession(user.workspaceId(), user.userId(), sessionId);
        return ResponseEntity.noContent().build();
    }

    /**
     * 发送人类聊天消息（Phase B，Participant+）：只写 session_events(CHAT_MESSAGE) 并广播会话 SSE，
     * 不建 Run、不写 messages、不记审计（纯展示写入，ADR-0034；ArchitectureGuardTest 白名单放行）。
     */
    @PostMapping("/{sessionId}/chat-messages")
    public SessionEventView sendChatMessage(@RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long sessionId,
            @RequestBody(required = false) ChatMessageRequest request) {
        return chatApi.sendChatMessage(user.workspaceId(), user.userId(), sessionId,
                request == null ? null : request.content(),
                mapMentions(request == null ? null : request.mentions()));
    }

    /** 编辑自己的聊天消息（纯展示写入，不记审计；ArchitectureGuardTest 白名单放行）。 */
    @PatchMapping("/{sessionId}/chat-messages/{eventId}")
    public SessionEventView editChatMessage(@RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long sessionId,
            @PathVariable long eventId,
            @RequestBody(required = false) EditChatMessageRequest request) {
        return chatApi.editChatMessage(user.workspaceId(), user.userId(), sessionId, eventId,
                request == null ? null : request.content());
    }

    /** 撤回聊天消息（发送人本人或 Editor+；纯展示写入，不记审计）。 */
    @DeleteMapping("/{sessionId}/chat-messages/{eventId}")
    public SessionEventView recallChatMessage(@RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long sessionId,
            @PathVariable long eventId) {
        return chatApi.recallChatMessage(user.workspaceId(), user.userId(), sessionId, eventId);
    }

    /** 创建免登录公开分享链接（仅 Owner；token 明文只在本次返回）。 */
    @AuditAction(action = "session.share-link.create", description = "创建会话公开分享链接", targetType = "session")
    @PostMapping("/{sessionId}/share-links")
    public CreateShareLinkResult createShareLink(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long sessionId,
            @RequestBody(required = false) ShareLinkRequest request,
            HttpServletRequest http) {
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(sessionId));
        CreateShareLinkResult result = chatApi.createShareLink(user.workspaceId(), user.userId(), sessionId,
                request == null ? null : request.expiresInHours());
        return result;
    }

    @GetMapping("/{sessionId}/share-links")
    public List<SessionShareLinkView> listShareLinks(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long sessionId) {
        return chatApi.listShareLinks(user.workspaceId(), user.userId(), sessionId);
    }

    @AuditAction(action = "session.share-link.revoke", description = "撤销会话公开分享链接", targetType = "session")
    @DeleteMapping("/{sessionId}/share-links/{linkId}")
    public ResponseEntity<Void> revokeShareLink(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long sessionId,
            @PathVariable long linkId,
            HttpServletRequest http) {
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(sessionId));
        chatApi.revokeShareLink(user.workspaceId(), user.userId(), sessionId, linkId);
        return ResponseEntity.noContent().build();
    }

    /** 会话级 SSE（Phase B）：回放 id > afterId 的持久化事件 + 实时 session.event / presence.updated。 */
    @GetMapping(value = "/{sessionId}/events/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter sessionEvents(@RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long sessionId,
            @RequestParam(defaultValue = "0") long afterId) {
        // 先校验成员身份（Viewer+），非成员 404、角色不足 403；不存在时由统一异常处理转 404
        chatApi.requireSessionAccess(user.workspaceId(), user.userId(), sessionId, SessionRole.VIEWER);
        SseEmitter emitter = new SseEmitter(0L);
        ScheduledFuture<?>[] pinger = new ScheduledFuture<?>[1];
        java.util.concurrent.atomic.AtomicReference<Runnable> cleanupRef = new java.util.concurrent.atomic.AtomicReference<>();
        SessionSubscription subscription = chatApi.subscribeSessionEvents(user.workspaceId(), user.userId(), sessionId,
                afterId, event -> sendSessionEvent(emitter, event));
        Runnable cleanup = () -> {
            if (pinger[0] != null) {
                pinger[0].cancel(false);
            }
            subscription.close();
        };
        cleanupRef.set(cleanup);
        pinger[0] = pingScheduler.scheduleAtFixedRate(() -> {
            try {
                emitter.send(SseEmitter.event().comment("ping"));
            } catch (IOException | RuntimeException e) {
                // 心跳写入失败说明连接已断开：取消心跳并注销订阅（离开在场）
                Runnable close = cleanupRef.get();
                if (close != null) {
                    close.run();
                }
            }
        }, 15, 15, TimeUnit.SECONDS);
        emitter.onCompletion(cleanup);
        emitter.onTimeout(cleanup);
        emitter.onError(error -> cleanup.run());
        return emitter;
    }

    private static List<ChatMention> mapMentions(List<MentionRequest> mentions) {
        if (mentions == null || mentions.isEmpty()) {
            return List.of();
        }
        return mentions.stream()
                .filter(item -> item != null)
                .map(item -> new ChatMention(item.type(), item.id(), item.label()))
                .toList();
    }

    private static void sendSessionEvent(SseEmitter emitter, SessionStreamEvent event) {
        try {
            if (SessionStreamEvent.TYPE_CLOSED.equals(event.type())) {
                emitter.complete();
                return;
            }
            SseEmitter.SseEventBuilder builder = SseEmitter.event()
                    .name(event.type())
                    .data(Utils.stringify(event.data()));
            if (event.id() != null) {
                builder.id(String.valueOf(event.id()));
            }
            emitter.send(builder);
        } catch (IOException | RuntimeException e) {
            try {
                emitter.completeWithError(e);
            } catch (RuntimeException ignored) {
                // 连接已经被关闭
            }
        }
    }

    @AuditAction(action = "run.regenerate", description = "重新生成回答", targetType = "run")
    @PostMapping("/{sessionId}/regenerate")
    public RunView regenerate(@RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long sessionId,
            HttpServletRequest http) {
        requireBoundAgentSession(user, sessionId, http);
        RunView run = chatApi.regenerateLast(user.workspaceId(), user.userId(), sessionId);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(run.id()));
        return run;
    }

    private void requireBoundAgentSession(AuthenticatedUser user, long sessionId, HttpServletRequest http) {
        Long boundAgentId = boundAgentId(http);
        if (boundAgentId == null) {
            return;
        }
        SessionDetail detail = chatApi.getSession(user.workspaceId(), user.userId(), sessionId);
        Long agentId = detail.session() == null ? null : detail.session().agentProfileId();
        if (agentId == null || !agentId.equals(boundAgentId)) {
            throw new AccessDeniedException("该 API Key 仅可访问绑定的 Agent");
        }
    }

    private static Long boundAgentId(HttpServletRequest http) {
        Object value = http.getAttribute(AuthFilter.API_KEY_AGENT_ATTRIBUTE);
        return value instanceof Number number ? number.longValue() : null;
    }
}
