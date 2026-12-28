package io.github.xiaou61.plugento.channel.im.persistence;

import java.time.Instant;

public class ImChannelRow {
    public Long id;
    public Long workspaceId;
    public String channelType;
    public String channelKey;
    public String name;
    public Long defaultAgentProfileId;
    public String configJson;
    public String secretEnc;
    public Boolean enabled;
    public Long createdBy;
    public Instant createdAt;
    public Instant updatedAt;
}
