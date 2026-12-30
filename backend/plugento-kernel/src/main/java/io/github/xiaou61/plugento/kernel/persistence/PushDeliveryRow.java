package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;

public class PushDeliveryRow {
    public Long id;
    public Long workspaceId;
    public String sourceType;
    public Long sourceId;
    public String channelType;
    public String channelKey;
    public String target;
    public String content;
    public String status;
    public Integer attempts;
    public String lastError;
    public Instant createdAt;
    public Instant updatedAt;
}
