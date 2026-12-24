package io.github.xiaou61.plugento.kernel.api.acl;

import java.util.List;

/**
 * 通用 ACL 引擎端口（rc.3）：按 (workspaceId, resourceType, resourceId) 管理条目并判定权限。
 * 判定语义：资源没有任何条目时默认允许（保持既有行为）；有条目时仅命中的 USER/ROLE 主体允许，
 * 命中 DENY 优先；ADMIN 始终允许。
 */
public interface AclApi {

    List<AclEntryView> list(long workspaceId, String resourceType, long resourceId);

    AclEntryView grant(long workspaceId, long actorId, String resourceType, long resourceId, String subjectType,
            String subjectId, String permission, String effect);

    void revoke(long workspaceId, String resourceType, long resourceId, long entryId);

    /**
     * 判定用户对资源是否有权限：userRole 可空（为空时按 userId 在 workspace 的成员角色解析）；
     * 资源无 ACL 条目时返回 true。
     */
    boolean isAllowed(long workspaceId, String resourceType, long resourceId, Long userId, String userRole,
            String permission);
}
