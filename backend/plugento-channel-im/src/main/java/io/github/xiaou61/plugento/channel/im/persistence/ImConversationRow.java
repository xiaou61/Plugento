package io.github.xiaou61.plugento.channel.im.persistence;

import java.time.Instant;

public class ImConversationRow {
    public Long id;
    public Long workspaceId;
    public Long channelId;
    public String externalUserId;
    public Long userId;
    public Long sessionId;
    public Long agentProfileId;
    public Long lastRunId;
    public String replyTarget;
    public Instant createdAt;
    public Instant updatedAt;
}
