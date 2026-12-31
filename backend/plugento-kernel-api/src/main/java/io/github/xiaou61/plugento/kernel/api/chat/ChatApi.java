package io.github.xiaou61.plugento.kernel.api.chat;

import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.files.FileView;
import java.util.List;
import java.util.function.Consumer;

/** 内核提供给 Web 层的会话与运行端口。 */
public interface ChatApi {

    SessionView createSession(long workspaceId, long userId, String title, Long agentProfileId);

    PageResult<SessionView> listSessions(long workspaceId, long userId, PageQuery query);

    PageResult<SessionView> searchSessions(long workspaceId, long userId, String keyword, PageQuery query);

    SessionDetail getSession(long workspaceId, long userId, long sessionId);

    void deleteSession(long workspaceId, long userId, long sessionId);

    /** 清空会话上下文（历史记录与事件保留，下一轮从空上下文开始）。 */
    SessionDetail resetContext(long workspaceId, long userId, long sessionId);

    /** 压缩会话上下文：生成摘要并重置运行底座绑定，后续上下文只带摘要。 */
    SessionDetail compactSession(long workspaceId, long userId, long sessionId);

    /** 回退会话到指定事件：删除其后的事件/消息并重置运行底座绑定。 */
    SessionDetail rewindSession(long workspaceId, long userId, long sessionId, long throughEventId);

    /** 从主线会话创建分支（ADR-0054/0055）：title/tokenLimitM 可空；复制到 baseEventId 为止的历史并继承父会话成员。 */
    default SessionView createBranch(long workspaceId, long userId, long parentSessionId, Long baseEventId, String title,
            java.math.BigDecimal tokenLimitM) {
        return createBranch(workspaceId, userId, parentSessionId, baseEventId, title, tokenLimitM, null);
    }

    /** 同上；agentProfileId 非空时分支改用指定 Agent（工作流步骤等场景，ADR-0055）。 */
    SessionView createBranch(long workspaceId, long userId, long parentSessionId, Long baseEventId, String title,
            java.math.BigDecimal tokenLimitM, Long agentProfileId);

    /** 兼容旧入口：从会话（可选的某个事件处）创建分支会话。 */
    default SessionView forkSession(long workspaceId, long userId, long sessionId, Long throughEventId) {
        return createBranch(workspaceId, userId, sessionId, throughEventId, null, null);
    }

    /**
     * 把分支会话的成果采纳到所属主线（ADR-0054/0055）：主线追加 branch-merged NOTICE，分支标记 MERGED；
     * 自动合并分支产物（冲突策略 RENAME/SKIP/REPLACE），可选 cherry-pick 分支的用户/助手消息事件。
     */
    BranchMergeResult mergeBranch(long workspaceId, long userId, long sessionId, java.util.List<Long> cherryPickEventIds,
            String artifactConflictPolicy);

    /** 设置/清空分支独立 Token 配额（单位 M，null 或 <=0 表示不限；ADR-0055）。 */
    SessionView updateBranchQuota(long workspaceId, long userId, long sessionId, java.math.BigDecimal tokenLimitM);

    /** 可用技能（来自已装插件贡献的技能文件）。 */
    List<SkillView> listSkills(long workspaceId);

    default RunView startRun(long workspaceId, long userId, long sessionId, String content,
            List<Long> attachmentIds, String skillKey) {
        return startRun(workspaceId, userId, sessionId, content, attachmentIds, skillKey, List.of());
    }

    /** 发起 Run；mentions 为「对 Agent」模式下记录的 @成员 提及（只存事件载荷，不通知）。 */
    RunView startRun(long workspaceId, long userId, long sessionId, String content,
            List<Long> attachmentIds, String skillKey, List<ChatMention> mentions);

    /**
     * 发送人类聊天消息（Phase B，Participant+）：只写 session_events(CHAT_MESSAGE) 并广播会话 SSE，
     * 不建 Run、不写 messages、不进入排队；content trim 非空且 ≤4000 字符。
     */
    SessionEventView sendChatMessage(long workspaceId, long userId, long sessionId, String content,
            List<ChatMention> mentions);

    /** 编辑自己发送的聊天消息（CHAT_MESSAGE，Participant+；广播更新帧，不写审计）。 */
    SessionEventView editChatMessage(long workspaceId, long userId, long sessionId, long eventId, String content);

    /** 撤回聊天消息（发送人本人或 Editor+）：payload 标记 recalled 并替换内容，广播更新帧，不写审计。 */
    SessionEventView recallChatMessage(long workspaceId, long userId, long sessionId, long eventId);

    /**
     * 订阅会话级事件流（Viewer+）：在同一把会话锁内回放 {@code id > afterId} 的持久化事件并接入实时广播，
     * 帧类型见 {@link SessionStreamEvent}；被移除成员或会话删除时服务端发送 closed 帧。
     */
    SessionSubscription subscribeSessionEvents(long workspaceId, long userId, long sessionId, long afterId,
            Consumer<SessionStreamEvent> listener);

    /**
     * 重新生成会话最后一条用户提问的回答：清理该提问之后的助手/思考/工具/通知事件与消息（保留用户消息、
     * 附件与技能选择），重置外部运行底座绑定后以同一提问重新发起 Run；会话需空闲。
     */
    RunView regenerateLast(long workspaceId, long userId, long sessionId);

    RunView getRun(long workspaceId, long userId, long runId);

    /** 某次 Run 产出的产物文件（会话成员可见；用于 A2A Artifact 等外部投影，ADR-0099）。 */
    List<FileView> listRunArtifacts(long workspaceId, long userId, long runId);

    /** 设置当前用户对 Run 的反馈（UP / DOWN，幂等覆盖）。 */
    RunFeedbackView setRunFeedback(long workspaceId, long userId, long runId, String rating);

    /** 清除当前用户对 Run 的反馈。 */
    void clearRunFeedback(long workspaceId, long userId, long runId);

    /** 当前用户对 Run 的反馈（未反馈时 rating 为 null）。 */
    RunFeedbackView getRunFeedback(long workspaceId, long userId, long runId);

    void cancelRun(long workspaceId, long userId, long runId);

    /** 答复一次等待中的工具确认；接口幂等：已处理或不存在时静默返回。 */
    void confirmRun(long workspaceId, long userId, long runId, long stepId, boolean approve);

    /**
     * 订阅一次 Run 的事件流：先回放 {@code afterSeq} 之后的历史事件，再接实时事件。
     * 收到 {@code run.finished} 后订阅自动结束；调用方也可以主动 close。
     */
    RunSubscription subscribeRun(long workspaceId, long userId, long runId, long afterSeq,
            Consumer<RunStreamEvent> listener);

    /**
     * 校验当前用户对会话的最低角色权限（ADR-0034）：非成员/不存在抛 {@code NotFoundException("会话不存在")}，
     * 成员角色不足抛 {@code AccessDeniedException}；返回当前用户角色。
     */
    SessionRole requireSessionAccess(long workspaceId, long userId, long sessionId, SessionRole minRole);

    /** 校验当前用户对 Run 的操作权限：非会话成员 404 {@code Run 不存在}，角色不足 403。 */
    void requireRunAccess(long workspaceId, long userId, long runId, RunOperation operation);

    /** 会话成员视图（Viewer+）：所有者、共享成员与当前用户角色。 */
    SessionMembersView getSessionMembers(long workspaceId, long userId, long sessionId);

    /** 分享/添加成员（仅 Owner）：角色为 EDITOR/PARTICIPANT/VIEWER；已存在则按改角色处理。 */
    SessionMemberResult addSessionMember(long workspaceId, long actorUserId, long sessionId,
            long targetUserId, String role);

    /** 修改成员角色（仅 Owner）。 */
    SessionMembersView updateSessionMemberRole(long workspaceId, long actorUserId, long sessionId,
            long targetUserId, String role);

    /** 移除成员（仅 Owner）：取消其未终态 Run 并清理排队消息。 */
    void removeSessionMember(long workspaceId, long actorUserId, long sessionId, long targetUserId);

    /** 转移会话所有者（仅 Owner）：目标必须已是会话成员；原所有者降为 EDITOR 并留在成员表。 */
    SessionMembersView transferSessionOwner(long workspaceId, long actorUserId, long sessionId, long targetUserId);

    /** 成员主动退出会话（非 Owner 成员）：失去访问、断开会话 SSE 并取消其未终态 Run。 */
    void leaveSession(long workspaceId, long userId, long sessionId);

    /** 创建免登录公开分享链接（仅 Owner；expiresInHours 为空表示永久有效）。 */
    CreateShareLinkResult createShareLink(long workspaceId, long userId, long sessionId, Integer expiresInHours);

    /** 列出会话当前有效的公开分享链接（仅 Owner）。 */
    List<SessionShareLinkView> listShareLinks(long workspaceId, long userId, long sessionId);

    /** 撤销公开分享链接（仅 Owner）。 */
    void revokeShareLink(long workspaceId, long userId, long sessionId, long linkId);

    /** 免登录读取公开分享的只读会话视图；无效/撤销/过期统一 404。 */
    PublicSharedSession getPublicSharedSession(String token);
}
