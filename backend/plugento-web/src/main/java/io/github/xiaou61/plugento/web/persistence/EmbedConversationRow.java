package io.github.xiaou61.plugento.web.persistence;

import java.time.Instant;

/** 网页嵌入访客会话映射（ADR-0085）：一个嵌入应用 + 匿名 visitorId 复用同一个会话。 */
public class EmbedConversationRow {
    public Long id;
    public long embedAppId;
    public long workspaceId;
    public String visitorId;
    public long sessionId;
    public Instant createdAt;
    public Instant updatedAt;
}
