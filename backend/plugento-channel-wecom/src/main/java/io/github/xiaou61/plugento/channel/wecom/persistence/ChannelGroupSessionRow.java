package io.github.xiaou61.plugento.channel.wecom.persistence;

import java.time.Instant;

public class ChannelGroupSessionRow {
    public Long id;
    public Long workspaceId;
    public String channelType;
    public String channelKey;
    public String conversationId;
    public Long sessionId;
    public Long ownerUserId;
    public Long lastRunId;
    public String lastTriggerExternalUserId;
    public Instant createdAt;
    public Instant updatedAt;
}
