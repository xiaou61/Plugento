package io.github.xiaou61.plugento.channel.wecom.persistence;

import java.time.Instant;

public class WeComChannelRow {
    public Long id;
    public Long workspaceId;
    public String channelKey;
    public String name;
    public Long providerId;
    public Long defaultAgentProfileId;
    public String configJson;
    public String callbackTokenEnc;
    public String encodingAesKeyEnc;
    public Boolean enabled;
    public Long createdBy;
    public Instant createdAt;
    public Instant updatedAt;
}
