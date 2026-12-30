package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;

public class OutboundWebhookRow {
    public Long id;
    public Long workspaceId;
    public String name;
    public String url;
    public String secretEnc;
    public String secretPrefix;
    public String eventsJson;
    public Boolean enabled;
    public Long createdBy;
    public Instant createdAt;
    public Instant updatedAt;
}
