package io.github.xiaou61.plugento.kernel.api.knowledge;

import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import java.time.Instant;
import java.util.List;

/** 长期记忆管理端口（与知识库同属 plugento-knowledge 可选模块）。 */
public interface MemoryApi {

    /** 长期记忆视图：source 为写入来源（USER/TOOL/UPDATE），status 为 ACTIVE/PENDING/REJECTED/DELETED（ADR-0103）。 */
    record MemoryView(long id, String title, String content, boolean shared, Long agentProfileId, Long userId,
            Instant createdAt, Instant updatedAt, String source, String status) {}

    /** 共享记忆变更复核队列视图（ADR-0103）：changeType ∈ CREATE / UPDATE，state ∈ PENDING / APPROVED / REJECTED。 */
    record ReviewView(long id, Long memoryId, String changeType, String title, String content, boolean shared,
            Long agentProfileId, Long sourceSessionId, String source, long requestedBy, String state,
            Long reviewedBy, Instant reviewedAt, Instant createdAt, Instant updatedAt) {}

    record SessionSummaryView(long sessionId, String summary, Long coveredUntilMessageId, Instant updatedAt) {}

    List<MemoryView> list(long workspaceId, long userId);

    @Deprecated
    default MemoryView create(long workspaceId, long actorId, String title, String content, boolean shared,
            Long agentProfileId, boolean allowShared) {
        return create(workspaceId, actorId, title, content, shared, agentProfileId, allowShared, "USER", null);
    }

    /**
     * 写入长期记忆（ADR-0103）：记录来源（USER/TOOL）；开启记忆投毒防护时先做注入扫描，
     * 共享记忆不直接生效而进入管理员复核队列（返回 status=PENDING 的视图）。
     */
    MemoryView create(long workspaceId, long actorId, String title, String content, boolean shared,
            Long agentProfileId, boolean allowShared, String source, Long sourceSessionId);

    /** 更新长期记忆（ADR-0103）：同样做注入扫描与来源标记；共享记忆更新进入复核队列。 */
    MemoryView update(long workspaceId, long actorId, boolean admin, long id, String title, String content,
            String source);

    void delete(long workspaceId, long actorId, boolean admin, long id);

    PageResult<ReviewView> listReviews(long workspaceId, String state, PageQuery query);

    ReviewView approveReview(long workspaceId, long actorId, long reviewId);

    ReviewView rejectReview(long workspaceId, long actorId, long reviewId);

    SessionSummaryView getSessionSummary(long workspaceId, long userId, long sessionId);

    SessionSummaryView refreshSessionSummary(long workspaceId, long userId, long sessionId);
}
