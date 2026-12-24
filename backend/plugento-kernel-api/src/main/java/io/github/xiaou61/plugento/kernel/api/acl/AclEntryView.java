package io.github.xiaou61.plugento.kernel.api.acl;

import java.time.Instant;

/** 通用 ACL 条目视图（rc.3）：对某资源（resourceType#resourceId）授予/拒绝某个主体（USER 或 ROLE）的权限。 */
public record AclEntryView(long id, String resourceType, long resourceId, String subjectType, String subjectId,
        String permission, String effect, Instant createdAt) {}
