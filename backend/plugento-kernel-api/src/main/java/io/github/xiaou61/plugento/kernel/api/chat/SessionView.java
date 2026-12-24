package io.github.xiaou61.plugento.kernel.api.chat;

import java.time.Instant;

public record SessionView(long id, String title, Instant createdAt, Instant updatedAt,
        Long agentProfileId, String agentKind,
        Long ownerUserId, String ownerName, String role, int memberCount) {

    /** 兼容旧构造：视为当前请求者就是所有者。 */
    public SessionView(long id, String title, Instant createdAt, Instant updatedAt,
            Long agentProfileId, String agentKind) {
        this(id, title, createdAt, updatedAt, agentProfileId, agentKind, null, null, "OWNER", 1);
    }
}
