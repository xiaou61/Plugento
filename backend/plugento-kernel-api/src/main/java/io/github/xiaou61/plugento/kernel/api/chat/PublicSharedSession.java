package io.github.xiaou61.plugento.kernel.api.chat;

import java.time.Instant;
import java.util.List;

/** 免登录分享的只读会话视图：仅含标题与展示时间线（消息/事件），不含成员、归属与内部配置。 */
public record PublicSharedSession(String title, Instant createdAt, Instant updatedAt, List<PublicMessage> messages,
        List<SessionEventView> events) {

    public record PublicMessage(String role, String content, Instant createdAt) {}

    public PublicSharedSession {
        messages = messages == null ? List.of() : List.copyOf(messages);
        events = events == null ? List.of() : List.copyOf(events);
    }
}
