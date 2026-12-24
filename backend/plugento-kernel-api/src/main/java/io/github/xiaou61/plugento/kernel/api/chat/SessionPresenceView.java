package io.github.xiaou61.plugento.kernel.api.chat;

import java.util.List;

/** 会话在线在场：持有会话 SSE 连接即在场（不落库）；names 最多前 5 个显示名。 */
public record SessionPresenceView(int count, List<String> names) {

    public SessionPresenceView {
        names = names == null ? List.of() : List.copyOf(names);
    }
}
