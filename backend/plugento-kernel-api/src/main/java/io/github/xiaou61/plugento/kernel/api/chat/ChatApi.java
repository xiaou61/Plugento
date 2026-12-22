package io.github.xiaou61.plugento.kernel.api.chat;

import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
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

    /** 从会话（可选的某个事件处）分叉出新会话。 */
    SessionView forkSession(long workspaceId, long userId, long sessionId, Long throughEventId);

    /** 可用技能（来自已装插件贡献的技能文件）。 */
    List<SkillView> listSkills(long workspaceId);

    RunView startRun(long workspaceId, long userId, long sessionId, String content,
            List<Long> attachmentIds, String skillKey);

    /**
     * 重新生成会话最后一条用户提问的回答：清理该提问之后的助手/思考/工具/通知事件与消息（保留用户消息、
     * 附件与技能选择），重置外部运行底座绑定后以同一提问重新发起 Run；会话需空闲。
     */
    RunView regenerateLast(long workspaceId, long userId, long sessionId);

    RunView getRun(long workspaceId, long userId, long runId);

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
}
