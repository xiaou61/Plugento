package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;

public class OutboundWebhookDeliveryRow {
    public Long id;
    public Long workspaceId;
    public Long webhookId;
    public String eventType;
    public String eventId;
    public String payloadJson;
    public String status;
    public Integer attempts;
    public Integer responseStatus;
    public String lastError;
    public Instant nextAttemptAt;
    public Instant deliveredAt;
    public Instant createdAt;
    public Instant updatedAt;
}
