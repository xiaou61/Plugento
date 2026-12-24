package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;

/** 通用 ACL 条目行（acl_entries）。 */
public class AclEntryRow {
    public Long id;
    public Long workspaceId;
    public String resourceType;
    public Long resourceId;
    public String subjectType;
    public String subjectId;
    public String permission;
    public String effect;
    public Long createdBy;
    public Instant createdAt;
    public Instant updatedAt;
}
