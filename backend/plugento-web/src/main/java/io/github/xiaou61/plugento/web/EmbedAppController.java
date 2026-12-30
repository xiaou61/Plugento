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

/** 网页嵌入应用管理（ADR-0085，仅 ADMIN）。 */
@RestController
@RequestMapping("/api/v1/admin/embed-apps")
public class EmbedAppController {

    public record Input(String name, Long agentProfileId, String title, List<String> allowedOrigins,
            Boolean enabled) {}

    private final EmbedAppService service;

    public EmbedAppController(EmbedAppService service) {
        this.service = service;
    }

    @GetMapping
    public PageResult<EmbedAppService.EmbedAppView> list(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return service.list(user.workspaceId(), PageQuery.of(page, size));
    }

    @AuditAction(action = "embed-app.create", description = "创建网页嵌入应用", targetType = "embed-app")
    @PostMapping
    public EmbedAppService.EmbedAppView create(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody(required = false) Input input, HttpServletRequest http) {
        EmbedAppService.EmbedAppView view = service.create(user.workspaceId(), user.userId(), toInput(input));
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, view.id());
        return view;
    }

    @AuditAction(action = "embed-app.update", description = "修改网页嵌入应用", targetType = "embed-app")
    @PatchMapping("/{id}")
    public EmbedAppService.EmbedAppView update(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @RequestBody(required = false) Input input, HttpServletRequest http) {
        EmbedAppService.EmbedAppView view = service.update(user.workspaceId(), id, toInput(input));
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, view.id());
        return view;
    }

    @AuditAction(action = "embed-app.delete", description = "删除网页嵌入应用", targetType = "embed-app")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id, HttpServletRequest http) {
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, id);
        service.delete(user.workspaceId(), id);
        return ResponseEntity.noContent().build();
    }

    private static EmbedAppService.Input toInput(Input input) {
        return input == null ? null
                : new EmbedAppService.Input(input.name(), input.agentProfileId(), input.title(),
                        input.allowedOrigins(), input.enabled());
    }
}
