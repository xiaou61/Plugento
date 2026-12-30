package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** OAuth2 应用管理（ADR-0085，仅 ADMIN；/api/v1/admin 前缀在 AuthFilter 管理员路径内）。 */
@RestController
@RequestMapping("/api/v1/admin/oauth-clients")
public class OAuthClientController {

    public record CreateRequest(String name, List<String> scopes) {}

    public record UpdateRequest(String name, List<String> scopes, Boolean enabled) {}

    private final OAuthClientService service;

    public OAuthClientController(OAuthClientService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<OAuthClientService.OAuthClientView> list(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return service.list(user.workspaceId(), PageQuery.of(page, size));
    }

    @AuditAction(action = "oauth-client.create", description = "创建 OAuth 应用", targetType = "oauth-client")
    @PostMapping
    public OAuthClientService.OAuthClientCreated create(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody(required = false) CreateRequest request, HttpServletRequest http) {
        if (request == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        OAuthClientService.OAuthClientCreated created = service.create(user.workspaceId(), user.userId(),
                request.name(), request.scopes());
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, created.client().id());
        return created;
    }

    @AuditAction(action = "oauth-client.update", description = "修改 OAuth 应用", targetType = "oauth-client")
    @PatchMapping("/{id}")
    public OAuthClientService.OAuthClientView update(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @RequestBody(required = false) UpdateRequest request, HttpServletRequest http) {
        OAuthClientService.OAuthClientView view = service.update(user.workspaceId(), id,
                request == null ? null : request.name(),
                request == null ? null : request.scopes(),
                request == null ? null : request.enabled());
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, view.id());
        return view;
    }

    @AuditAction(action = "oauth-client.delete", description = "删除 OAuth 应用", targetType = "oauth-client")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id, HttpServletRequest http) {
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, id);
        service.delete(user.workspaceId(), id);
        return ResponseEntity.noContent().build();
    }
}
