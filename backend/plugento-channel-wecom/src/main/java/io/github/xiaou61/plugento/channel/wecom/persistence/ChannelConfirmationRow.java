package io.github.xiaou61.plugento.channel.wecom.persistence;

import java.time.Instant;

public class ChannelConfirmationRow {
    public Long id;
    public String taskId;
    public Long channelId;
    public Long workspaceId;
    public Long userId;
    public String externalUserId;
    public String conversationId;
    public Long sessionId;
    public Long runId;
    public Long stepId;
    public String toolName;
    public String argumentsPreview;
    public String status;
    public Instant expiresAt;
    public Instant decidedAt;
    public Instant createdAt;
}
