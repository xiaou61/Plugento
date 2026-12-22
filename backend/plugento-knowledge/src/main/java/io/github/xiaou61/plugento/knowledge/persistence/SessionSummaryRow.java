package io.github.xiaou61.plugento.knowledge.persistence;

import java.time.Instant;

public class SessionSummaryRow {
    public Long sessionId;
    public Long workspaceId;
    public String summary;
    public Long coveredUntilMessageId;
    public Instant createdAt;
    public Instant updatedAt;
}
