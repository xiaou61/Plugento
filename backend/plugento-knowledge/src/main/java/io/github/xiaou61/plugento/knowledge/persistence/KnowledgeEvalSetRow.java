package io.github.xiaou61.plugento.knowledge.persistence;

import java.time.Instant;

public class KnowledgeEvalSetRow {
    public Long id;
    public Long workspaceId;
    public Long kbId;
    public String name;
    public String casesJson;
    public Instant createdAt;
    public Instant updatedAt;
}
