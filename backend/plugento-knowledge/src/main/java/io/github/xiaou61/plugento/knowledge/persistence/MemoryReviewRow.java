package io.github.xiaou61.plugento.knowledge.persistence;

import java.time.Instant;

/** agent_memory_reviews 行（ADR-0103）：共享记忆变更复核队列。 */
public class MemoryReviewRow {
    public Long id;
    public Long workspaceId;
    public Long memoryId;
    public String changeType;
    public String title;
    public String content;
    public Long agentProfileId;
    public String source;
    public Long sourceSessionId;
    public Long requestedBy;
    public String state;
    public Long reviewedBy;
    public Instant reviewedAt;
    public Instant createdAt;
    public Instant updatedAt;
}
