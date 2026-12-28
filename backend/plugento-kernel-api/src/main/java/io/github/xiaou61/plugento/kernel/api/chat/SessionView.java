package io.github.xiaou61.plugento.kernel.api.chat;

import java.math.BigDecimal;
import java.time.Instant;

public record SessionView(long id, String title, Instant createdAt, Instant updatedAt,
        Long agentProfileId, String agentKind,
        Long ownerUserId, String ownerName, String role, int memberCount,
        Long parentSessionId, Long baseEventId, String branchStatus, BigDecimal branchTokenLimitM) {

    /** 兼容旧构造：视为当前请求者就是所有者、主线会话。 */
    public SessionView(long id, String title, Instant createdAt, Instant updatedAt,
            Long agentProfileId, String agentKind) {
        this(id, title, createdAt, updatedAt, agentProfileId, agentKind, null, null, "OWNER", 1, null, null, null,
                null);
    }

    /** 兼容 rc.3 构造：主线会话（无分支信息）。 */
    public SessionView(long id, String title, Instant createdAt, Instant updatedAt,
            Long agentProfileId, String agentKind, Long ownerUserId, String ownerName, String role, int memberCount) {
        this(id, title, createdAt, updatedAt, agentProfileId, agentKind, ownerUserId, ownerName, role, memberCount,
                null, null, null, null);
    }

    public SessionView(long id, String title, Instant createdAt, Instant updatedAt,
            Long agentProfileId, String agentKind, Long ownerUserId, String ownerName, String role, int memberCount,
            Long parentSessionId, Long baseEventId, String branchStatus) {
        this(id, title, createdAt, updatedAt, agentProfileId, agentKind, ownerUserId, ownerName, role, memberCount,
                parentSessionId, baseEventId, branchStatus, null);
    }
}
