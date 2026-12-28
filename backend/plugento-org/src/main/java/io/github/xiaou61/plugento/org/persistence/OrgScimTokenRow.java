package io.github.xiaou61.plugento.org.persistence;

import java.time.Instant;

public class OrgScimTokenRow {
    public Long id;
    public Long workspaceId;
    public String name;
    public String tokenHash;
    public String tokenPrefix;
    public Boolean enabled;
    public Long createdBy;
    public Instant createdAt;
    public Instant lastUsedAt;
}
