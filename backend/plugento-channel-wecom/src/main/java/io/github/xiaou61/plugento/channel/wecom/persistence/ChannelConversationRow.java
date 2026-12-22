package io.github.xiaou61.plugento.channel.wecom.persistence;

import java.time.Instant;

public class ChannelConversationRow {
    public Long id;
    public Long workspaceId;
    public Long channelId;
    public String externalUserId;
    public Long userId;
    public Long sessionId;
    public Long agentProfileId;
    public Long lastRunId;
    public Instant createdAt;
    public Instant updatedAt;
}
