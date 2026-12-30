package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthProperties;
import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.account.api.SessionLogin;
import io.github.xiaou61.plugento.account.api.SsoApi;
import io.github.xiaou61.plugento.account.api.UserView;
import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.admin.AuditLogApi;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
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

/** 企业身份联合：公开的 SSO 登录入口/回调 + 管理端身份提供方配置。 */
@RestController
@RequestMapping("/api/v1")
public class SsoController {

    private final SsoApi ssoApi;
    private final AuditLogApi auditLogApi;
    private final AuthProperties authProperties;

    public SsoController(SsoApi ssoApi, AuditLogApi auditLogApi, AuthProperties authProperties) {
        this.ssoApi = ssoApi;
        this.auditLogApi = auditLogApi;
        this.authProperties = authProperties;
    }

    @GetMapping("/auth/sso/providers")
    public List<SsoApi.PublicProvider> providers() {
        return ssoApi.listLoginProviders();
    }

    @GetMapping("/auth/sso/{key}/login")
    public ResponseEntity<Void> login(@PathVariable String key,
            @RequestParam(required = false) String returnTo,
            HttpServletRequest http) {
        String redirectUri = externalBase(http) + "/api/v1/auth/sso/" + key + "/callback";
        String url = ssoApi.buildAuthorizeUrl(key, returnTo, redirectUri);
        return ResponseEntity.status(302).location(URI.create(url)).build();
    }

    @GetMapping("/auth/sso/{key}/callback")
    public ResponseEntity<Void> callback(@PathVariable String key,
            @RequestParam(required = false) String code,
            @RequestParam(required = false) String state,
            HttpServletRequest http) {
        try {
            SsoApi.CallbackResult result = ssoApi.completeLogin(key, code, state,
                    WebAuditSupport.clientIp(http), WebAuditSupport.userAgent(http));
            SessionLogin session = result.session();
            UserView actor = session.user();
            recordAuth("auth.sso.login", "企业单点登录", actor.workspaceId(), actor.id(), actor.username(),
                    actor.displayName(), actor.role(), 200, true, null, key, http);
            ResponseCookie cookie = sessionCookie(session.sessionToken(), session.expiresInSeconds());
            return ResponseEntity.status(302)
                    .header(HttpHeaders.SET_COOKIE, cookie.toString())
                    .location(URI.create(safeLocalReturnTo(result.returnTo())))
                    .build();
        } catch (RuntimeException e) {
            recordAuth("auth.sso.login.failed", "企业单点登录失败", 0L, null, null, null, null,
                    401, false, Utils.errorMessage(e, 401), key, http);
            throw e;
        }
    }

    @GetMapping("/admin/sso-providers")
    public List<SsoApi.ProviderView> list(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user) {
        return ssoApi.listProviders(user.workspaceId());
    }

    @AuditAction(action = "sso.create", description = "新增身份提供方", targetType = "sso-provider")
    @PostMapping("/admin/sso-providers")
    public SsoApi.ProviderView create(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody SsoApi.ProviderInput input) {
        return ssoApi.createProvider(user.workspaceId(), user.userId(), input);
    }

    @AuditAction(action = "sso.update", description = "修改身份提供方", targetType = "sso-provider")
    @PatchMapping("/admin/sso-providers/{id}")
    public SsoApi.ProviderView update(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @RequestBody SsoApi.ProviderInput input) {
        return ssoApi.updateProvider(user.workspaceId(), id, input);
    }

    @AuditAction(action = "sso.delete", description = "删除身份提供方", targetType = "sso-provider")
    @DeleteMapping("/admin/sso-providers/{id}")
    public ResponseEntity<Void> delete(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id) {
        ssoApi.deleteProvider(user.workspaceId(), id);
        return ResponseEntity.noContent().build();
    }

    private ResponseCookie sessionCookie(String token, long maxAgeSeconds) {
        return ResponseCookie.from(authProperties.cookieName(), token)
                .httpOnly(true)
                .secure(authProperties.cookieSecure())
                .sameSite("Lax")
                .path("/")
                .maxAge(Duration.ofSeconds(Math.max(1, maxAgeSeconds)))
                .build();
    }

    private String externalBase(HttpServletRequest request) {
        String scheme = request.getScheme();
        String host = request.getServerName();
        int port = request.getServerPort();
        boolean defaultPort = ("http".equals(scheme) && port == 80) || ("https".equals(scheme) && port == 443);
        return scheme + "://" + host + (defaultPort || port <= 0 ? "" : ":" + port);
    }

    private static String safeLocalReturnTo(String returnTo) {
        if (returnTo == null) {
            return "/";
        }
        String value = returnTo.trim();
        if (!value.startsWith("/") || value.startsWith("//") || value.indexOf('\\') >= 0
                || value.chars().anyMatch(ch -> ch < 0x20 || ch == 0x7f)) {
            return "/";
        }
        try {
            URI.create(value);
            return value;
        } catch (IllegalArgumentException e) {
            return "/";
        }
    }

    private void recordAuth(String action, String description, long workspaceId, Long actorId,
            String username, String displayName, String role, int statusCode, boolean success,
            String errorMessage, String providerKey, HttpServletRequest http) {
        try {
            auditLogApi.record(new AuditLogApi.AuditLogEntry(
                    workspaceId, actorId, username, displayName, role,
                    action, description, "GET", "/api/v1/auth/sso/{key}/callback", "sso-provider", providerKey,
                    statusCode, success, errorMessage, null, null,
                    WebAuditSupport.clientIp(http), WebAuditSupport.userAgent(http)));
        } catch (RuntimeException ignored) {
            // 审计写入失败不影响认证流程
        }
    }
}
