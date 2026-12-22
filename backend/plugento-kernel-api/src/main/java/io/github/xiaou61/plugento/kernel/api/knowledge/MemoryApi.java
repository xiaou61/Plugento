package io.github.xiaou61.plugento.kernel.api.knowledge;

import java.time.Instant;
import java.util.List;

/** 长期记忆管理端口（与知识库同属 plugento-knowledge 可选模块）。 */
public interface MemoryApi {

    record MemoryView(long id, String title, String content, boolean shared, Long agentProfileId, Long userId,
            Instant createdAt, Instant updatedAt) {}

    record SessionSummaryView(long sessionId, String summary, Long coveredUntilMessageId, Instant updatedAt) {}

    List<MemoryView> list(long workspaceId, long userId);

    MemoryView create(long workspaceId, long actorId, String title, String content, boolean shared,
            Long agentProfileId, boolean allowShared);

    void delete(long workspaceId, long actorId, boolean admin, long id);

    SessionSummaryView getSessionSummary(long workspaceId, long userId, long sessionId);

    SessionSummaryView refreshSessionSummary(long workspaceId, long userId, long sessionId);
}
