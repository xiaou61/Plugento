package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.kernel.api.acl.AclApi;
import io.github.xiaou61.plugento.kernel.api.acl.AclEntryView;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 通用 ACL 引擎管理接口（rc.3，仅 ADMIN；/api/v1/acl 前缀在 AuthFilter 管理员路径内）。 */
@RestController
@RequestMapping("/api/v1/acl")
public class AclController {

    public record GrantRequest(String subjectType, String subjectId, String permission, String effect) {}

    public record CheckView(String resourceType, long resourceId, long userId, String permission, boolean allowed) {}

    private final AclApi aclApi;

    public AclController(AclApi aclApi) {
        this.aclApi = aclApi;
    }

    /** 管理端统一查询：按资源/主体条件分页列出工作区 ACL 条目。 */
    @GetMapping("/entries")
    public PageResult<AclEntryView> search(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(required = false) String resourceType,
            @RequestParam(required = false) Long resourceId,
            @RequestParam(required = false) String subjectType,
            @RequestParam(required = false) String subjectId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return aclApi.search(user.workspaceId(), resourceType, resourceId, subjectType, subjectId,
                new PageQuery(page, size));
    }

    @GetMapping("/{resourceType}/{resourceId}")
    public List<AclEntryView> list(@RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String resourceType,
            @PathVariable long resourceId) {
        return aclApi.list(user.workspaceId(), resourceType, resourceId);
    }

    /** 判定某用户对资源的有效权限（含组织单元继承、DENY 优先与 ADMIN 恒放行）。 */
    @GetMapping("/{resourceType}/{resourceId}/check")
    public CheckView check(@RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String resourceType,
            @PathVariable long resourceId,
            @RequestParam long userId,
            @RequestParam(defaultValue = "USE") String permission) {
        boolean allowed = aclApi.isAllowed(user.workspaceId(), resourceType, resourceId, userId, null, permission);
        return new CheckView(resourceType, resourceId, userId, permission, allowed);
    }

    @AuditAction(action = "acl.grant", description = "授予资源 ACL 权限", targetType = "acl")
    @PostMapping("/{resourceType}/{resourceId}")
    public AclEntryView grant(@RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String resourceType,
            @PathVariable long resourceId,
            @RequestBody(required = false) GrantRequest request,
            HttpServletRequest http) {
        if (request == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, resourceType + "/" + resourceId);
        return aclApi.grant(user.workspaceId(), user.userId(), resourceType, resourceId, request.subjectType(),
                request.subjectId(), request.permission(), request.effect());
    }

    @AuditAction(action = "acl.revoke", description = "撤销资源 ACL 权限", targetType = "acl")
    @DeleteMapping("/{resourceType}/{resourceId}/{entryId}")
    public ResponseEntity<Void> revoke(@RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String resourceType,
            @PathVariable long resourceId,
            @PathVariable long entryId,
            HttpServletRequest http) {
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, resourceType + "/" + resourceId);
        aclApi.revoke(user.workspaceId(), resourceType, resourceId, entryId);
        return ResponseEntity.noContent().build();
    }
}
