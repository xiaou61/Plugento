package io.github.xiaou61.plugento.kernel.api.acl;

import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import java.util.List;

/**
 * 通用 ACL 引擎端口（rc.3）：按 (workspaceId, resourceType, resourceId) 管理条目并判定权限。
 * 判定语义：资源没有任何条目时默认允许（保持既有行为）；有条目时仅命中的 USER/ROLE/ORG 主体允许，
 * 命中 DENY 优先；ADMIN 始终允许。ORG 主体 subjectId 为组织单元 ID，匹配其成员及下级单元的成员。
 */
public interface AclApi {

    List<AclEntryView> list(long workspaceId, String resourceType, long resourceId);

    /** 管理端统一查询：按可选条件分页列出工作区内的 ACL 条目（空条件不过滤）。 */
    PageResult<AclEntryView> search(long workspaceId, String resourceType, Long resourceId, String subjectType,
            String subjectId, PageQuery query);

    AclEntryView grant(long workspaceId, long actorId, String resourceType, long resourceId, String subjectType,
            String subjectId, String permission, String effect);

    void revoke(long workspaceId, String resourceType, long resourceId, long entryId);

    /** 删除某主体的全部 ACL 条目（如组织单元被删除时清理），返回删除条数。 */
    int removeSubject(long workspaceId, String subjectType, String subjectId);

    /**
     * 判定用户对资源是否有权限：userRole 可空（为空时按 userId 在 workspace 的成员角色解析）；
     * 资源无 ACL 条目时返回 true。
     */
    boolean isAllowed(long workspaceId, String resourceType, long resourceId, Long userId, String userRole,
            String permission);

    /**
     * 工作区 ACL 变更版本（ADR-0097/0098）：本实例内每次 grant/revoke/removeSubject 递增，
     * 供检索缓存键携带以在授权变更后立即失效；默认 0（无版本实现时不参与缓存隔离）。
     */
    default long aclVersion(long workspaceId) {
        return 0L;
    }
}
