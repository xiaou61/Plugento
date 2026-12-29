package io.github.xiaou61.plugento.knowledge.persistence;

import java.time.Instant;

public class KnowledgeBaseRow {
    public Long id;
    public Long workspaceId;
    public String kbKey;
    public String name;
    public String description;
    public Boolean enabled;
    public Long embeddingProfileId;
    public Long createdBy;
    public Instant createdAt;
    public Instant updatedAt;
}
