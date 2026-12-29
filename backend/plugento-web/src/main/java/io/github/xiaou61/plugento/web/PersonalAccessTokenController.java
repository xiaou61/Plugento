package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.account.api.PersonalAccessTokenApi;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 个人访问令牌管理（ADR-0068）：登录用户创建/查看/吊销自己的 PAT；PAT 本身不能调用本组接口。 */
@RestController
@RequestMapping("/api/v1/pats")
public class PersonalAccessTokenController {

    public record CreateRequest(String name, List<String> scopes, Integer expiresInDays) {}

    private final PersonalAccessTokenApi patApi;

    public PersonalAccessTokenController(PersonalAccessTokenApi patApi) {
        this.patApi = patApi;
    }

    @GetMapping
    public List<PersonalAccessTokenApi.TokenView> list(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user) {
        return patApi.list(user.workspaceId(), user.userId());
    }

    @AuditAction(action = "pat.create", description = "创建个人访问令牌", targetType = "pat")
    @PostMapping
    public PersonalAccessTokenApi.TokenCreated create(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody(required = false) CreateRequest request,
            HttpServletRequest http) {
        if (request == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        int days = request.expiresInDays() == null ? 90 : request.expiresInDays();
        if (days < 1 || days > 3650) {
            throw new IllegalArgumentException("有效期天数需在 1~3650 之间");
        }
        Instant expiresAt = Instant.now().plus(Duration.ofDays(days));
        PersonalAccessTokenApi.TokenCreated created = patApi.create(user.workspaceId(), user.userId(),
                request.name(), request.scopes(), expiresAt);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, created.id());
        return created;
    }

    @AuditAction(action = "pat.revoke", description = "吊销个人访问令牌", targetType = "pat")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> revoke(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            HttpServletRequest http) {
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, id);
        patApi.revoke(user.workspaceId(), id, user.userId(), "ADMIN".equals(user.role()));
        return ResponseEntity.noContent().build();
    }
}
