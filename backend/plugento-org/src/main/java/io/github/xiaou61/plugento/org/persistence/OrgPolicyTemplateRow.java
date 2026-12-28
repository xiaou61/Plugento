package io.github.xiaou61.plugento.org.persistence;

import java.time.Instant;

public class OrgPolicyTemplateRow {
    public Long id;
    public Long workspaceId;
    public String name;
    public String description;
    public String settingsJson;
    public Long createdBy;
    public Instant createdAt;
    public Instant updatedAt;
}
