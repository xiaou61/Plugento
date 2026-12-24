package io.github.xiaou61.plugento.kernel.api.chat;

import java.util.List;

/** 会话成员列表：所有者 + 共享成员 + 当前请求者角色。 */
public record SessionMembersView(Owner owner, List<SessionMemberView> members, String myRole) {

    public record Owner(long userId, String displayName) {}

    public SessionMembersView {
        members = members == null ? List.of() : List.copyOf(members);
    }
}
