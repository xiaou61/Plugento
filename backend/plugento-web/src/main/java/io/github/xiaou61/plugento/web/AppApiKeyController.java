package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import jakarta.servlet.http.HttpServletRequest;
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

/** 应用级 API Key 管理（ADR-0085，仅 ADMIN）。 */
@RestController
@RequestMapping("/api/v1/admin/api-keys")
public class AppApiKeyController {

    public record Input(String name, Long agentProfileId, java.util.List<String> scopes, Boolean enabled,
            Integer expiresInDays) {}

    private final AppApiKeyService service;

    public AppApiKeyController(AppApiKeyService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<AppApiKeyService.ApiKeyView> list(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return service.list(user.workspaceId(), PageQuery.of(page, size));
    }

    @AuditAction(action = "api-key.create", description = "创建应用级 API Key", targetType = "api-key")
    @PostMapping
    public AppApiKeyService.ApiKeyCreated create(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody(required = false) Input input, HttpServletRequest http) {
        AppApiKeyService.ApiKeyCreated created = service.create(user.workspaceId(), user.userId(),
                new AppApiKeyService.Input(input == null ? null : input.name(),
                        input == null ? null : input.agentProfileId(),
                        input == null ? null : input.scopes(),
                        input == null ? null : input.enabled(),
                        input == null ? null : input.expiresInDays()));
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, created.key().id());
        return created;
    }

    @AuditAction(action = "api-key.update", description = "修改应用级 API Key", targetType = "api-key")
    @PatchMapping("/{id}")
    public AppApiKeyService.ApiKeyView update(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @RequestBody(required = false) Input input, HttpServletRequest http) {
        AppApiKeyService.ApiKeyView view = service.update(user.workspaceId(), id,
                new AppApiKeyService.Input(input == null ? null : input.name(),
                        input == null ? null : input.agentProfileId(),
                        input == null ? null : input.scopes(),
                        input == null ? null : input.enabled(),
                        input == null ? null : input.expiresInDays()));
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, view.id());
        return view;
    }

    @AuditAction(action = "api-key.delete", description = "删除应用级 API Key", targetType = "api-key")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id, HttpServletRequest http) {
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, id);
        service.delete(user.workspaceId(), id);
        return ResponseEntity.noContent().build();
    }
}
