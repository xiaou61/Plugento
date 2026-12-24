package io.github.xiaou61.plugento.kernel.api.chat;

import java.time.Instant;

/** 会话共享成员视图（不含 Owner，Owner 由 {@link SessionMembersView#owner()} 表示）。 */
public record SessionMemberView(
        long userId,
        String displayName,
        String role,
        Long invitedBy,
        Instant createdAt) {}
