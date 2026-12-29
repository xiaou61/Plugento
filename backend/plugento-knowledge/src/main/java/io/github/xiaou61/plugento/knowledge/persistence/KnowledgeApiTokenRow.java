package io.github.xiaou61.plugento.knowledge.persistence;

import java.time.Instant;

public class KnowledgeApiTokenRow {
    public Long id;
    public Long workspaceId;
    public String name;
    public String tokenPrefix;
    public String tokenHash;
    public String kbKeysJson;
    public String toolsJson;
    public Integer rateLimitPerMinute;
    public Boolean enabled;
    public Instant expiresAt;
    public Instant lastUsedAt;
    public Long createdBy;
    public Instant createdAt;
}
