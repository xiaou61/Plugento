package io.github.xiaou61.plugento.knowledge.persistence;

import java.time.Instant;

public class MemoryRow {
    public Long id;
    public Long workspaceId;
    public Long agentProfileId;
    public Long userId;
    public String title;
    public String content;
    public String status;
    public String source;
    public Long sourceSessionId;
    public Long createdBy;
    public Instant createdAt;
    public Instant updatedAt;
}
