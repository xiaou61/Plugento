package io.github.xiaou61.plugento.org.persistence;

import java.time.Instant;

public class OrgUnitRow {
    public Long id;
    public Long workspaceId;
    public String externalId;
    public String name;
    public Long parentId;
    public Instant createdAt;
    public Instant updatedAt;
}
