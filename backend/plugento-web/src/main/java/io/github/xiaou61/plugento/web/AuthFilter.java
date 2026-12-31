package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AccountApi;
import io.github.xiaou61.plugento.account.api.AuthProperties;
import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.account.api.PersonalAccessTokenApi;
import io.github.xiaou61.plugento.account.api.UnauthenticatedException;
import io.github.xiaou61.plugento.common.util.Utils;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** /api/v1/** 的统一 Cookie 会话认证过滤器 + 同源/CSRF 校验；公开端点只有登录、登出与 Agent 图标。 */
@Component
public class AuthFilter extends OncePerRequestFilter {

    public static final String PRINCIPAL_ATTRIBUTE = "plugento.principal";
    /** 应用级 API Key 绑定的 AgentProfileId（绑定后仅可对该 Agent 创建会话/发起 Run）。 */
    public static final String API_KEY_AGENT_ATTRIBUTE = "plugento.apiKey.agentProfileId";

    private final AccountApi accountApi;
    private final PersonalAccessTokenApi personalAccessTokenApi;
    private final OAuthClientService oauthClientService;
    private final AppApiKeyService appApiKeyService;
    private final AuthProperties authProperties;
    private final WebProperties webProperties;

    public AuthFilter(AccountApi accountApi, PersonalAccessTokenApi personalAccessTokenApi,
            OAuthClientService oauthClientService, AppApiKeyService appApiKeyService,
            AuthProperties authProperties, WebProperties webProperties) {
        this.accountApi = accountApi;
        this.personalAccessTokenApi = personalAccessTokenApi;
        this.oauthClientService = oauthClientService;
        this.appApiKeyService = appApiKeyService;
        this.authProperties = authProperties;
        this.webProperties = webProperties;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && path.startsWith(contextPath)) {
            path = path.substring(contextPath.length());
        }
        try {
            path = java.net.URLDecoder.decode(path, java.nio.charset.StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            writeError(response, path, HttpServletResponse.SC_BAD_REQUEST, "请求路径非法");
            return;
        }
        if (!path.startsWith("/api/v1/") || "OPTIONS".equalsIgnoreCase(request.getMethod())) {
            chain.doFilter(request, response);
            return;
        }
        if (!isSafeMethod(request.getMethod()) && !isServerCallback(path) && !isSameOrigin(request)) {
            writeError(response, path, HttpServletResponse.SC_FORBIDDEN, "跨站请求被拒绝");
            return;
        }
        if (isPublic(request.getMethod(), path)) {
            chain.doFilter(request, response);
            return;
        }
        String apiKeyHeader = trim(request.getHeader("X-API-Key"));
        String token = apiKeyHeader.isEmpty() ? readSessionToken(request) : null;
        if (apiKeyHeader.isEmpty() && token == null) {
            writeUnauthorized(response, path, "未登录");
            return;
        }
        try {
            AuthenticatedUser user;
            if (!apiKeyHeader.isEmpty()) {
                AppApiKeyService.Authentication auth = appApiKeyService.authenticate(apiKeyHeader);
                if (!enforceOpenPlatformScopes(response, auth.scopes(), path)) {
                    return;
                }
                user = auth.user();
                if (auth.agentProfileId() != null) {
                    request.setAttribute(API_KEY_AGENT_ATTRIBUTE, auth.agentProfileId());
                }
            } else if (token.startsWith("pat_")) {
                if (path.startsWith("/api/v1/pats")) {
                    writeError(response, HttpServletResponse.SC_FORBIDDEN, "个人访问令牌不能管理访问令牌");
                    return;
                }
                PersonalAccessTokenApi.TokenAuthentication auth = personalAccessTokenApi.authenticate(token);
                String required = isSafeMethod(request.getMethod()) ? "read" : "write";
                boolean allowed = auth.scopes().contains(required)
                        || ("read".equals(required) && auth.scopes().contains("write"));
                if (!allowed) {
                    writeError(response, HttpServletResponse.SC_FORBIDDEN, "访问令牌缺少所需权限范围：" + required);
                    return;
                }
                user = auth.user();
            } else if (token.startsWith("oat_")) {
                OAuthClientService.Authentication auth = oauthClientService.authenticateAccessToken(token);
                if (!enforceOpenPlatformScopes(response, auth.scopes(), path)) {
                    return;
                }
                user = auth.user();
            } else if (token.startsWith("pak_")) {
                AppApiKeyService.Authentication auth = appApiKeyService.authenticate(token);
                if (!enforceOpenPlatformScopes(response, auth.scopes(), path)) {
                    return;
                }
                user = auth.user();
                if (auth.agentProfileId() != null) {
                    request.setAttribute(API_KEY_AGENT_ATTRIBUTE, auth.agentProfileId());
                }
            } else {
                user = accountApi.authenticate(token);
            }
            if (isAdminPath(path) && !"ADMIN".equals(user.role())) {
                writeError(response, path, HttpServletResponse.SC_FORBIDDEN, "需要管理员权限");
                return;
            }
            request.setAttribute(PRINCIPAL_ATTRIBUTE, user);
            chain.doFilter(request, response);
        } catch (UnauthenticatedException e) {
            writeUnauthorized(response, path, e.getMessage());
        }
    }

    private String readSessionToken(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie cookie : cookies) {
                if (authProperties.cookieName().equals(cookie.getName()) && cookie.getValue() != null
                        && !cookie.getValue().isBlank()) {
                    return cookie.getValue();
                }
            }
        }
        // 可选：允许非浏览器客户端使用同一不透明会话令牌作为 Bearer（不是 JWT）
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            String bearer = header.substring(7).trim();
            if (!bearer.isBlank()) {
                return bearer;
            }
        }
        return null;
    }

    private static boolean isSafeMethod(String method) {
        return "GET".equalsIgnoreCase(method) || "HEAD".equalsIgnoreCase(method) || "OPTIONS".equalsIgnoreCase(method);
    }

    private boolean isSameOrigin(HttpServletRequest request) {
        String site = trim(request.getHeader("Sec-Fetch-Site"));
        if (!site.isEmpty() && !"same-origin".equalsIgnoreCase(site) && !"none".equalsIgnoreCase(site)) {
            return false;
        }
        String origin = trim(request.getHeader("Origin"));
        if (!origin.isEmpty()) {
            return matchesHost(request, origin) || originAllowed(origin);
        }
        String referer = trim(request.getHeader("Referer"));
        if (!referer.isEmpty()) {
            return matchesHost(request, referer) || originAllowed(referer);
        }
        return true;
    }

    private boolean originAllowed(String value) {
        for (String allowed : webProperties.allowedOrigins()) {
            if (allowed == null) {
                continue;
            }
            String normalized = allowed.trim();
            while (normalized.endsWith("/")) {
                normalized = normalized.substring(0, normalized.length() - 1);
            }
            if (value.equalsIgnoreCase(normalized) || value.startsWith(normalized + "/")) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesHost(HttpServletRequest request, String value) {
        try {
            URI uri = URI.create(value);
            String authority = uri.getAuthority();
            if (authority == null || authority.contains("@") || uri.getHost() == null) {
                return false;
            }
            String host = trim(request.getHeader("X-Forwarded-Host"));
            if (host.isEmpty()) {
                host = trim(request.getHeader("Host"));
            }
            return !host.isEmpty() && host.equalsIgnoreCase(authority);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }

    /** 服务端到服务端的公开回调（Webhook、企业微信、MCP 网关产物回调、知识库 MCP 端点）不受浏览器同源策略约束。 */
    private static boolean isServerCallback(String path) {
        return path.startsWith("/api/v1/triggers/webhook/")
                || path.startsWith("/api/v1/channels/wecom/")
                || path.startsWith("/api/v1/channels/dingtalk/")
                || path.startsWith("/api/v1/channels/feishu/")
                || path.startsWith("/api/v1/scim/v2/")
                || "/api/v1/internal/mcp-gateway/artifacts".equals(path)
                || "/api/v1/mcp".equals(path)
                || "/api/v1/oauth/token".equals(path)
                || path.startsWith("/api/v1/public/embed/")
                || path.startsWith("/api/v1/ag-ui/")
                || path.startsWith("/api/v1/a2a/");
    }

    private static boolean isPublic(String method, String path) {
        return "/api/v1/auth/login".equals(path)
                || "/api/v1/auth/logout".equals(path)
                || ("GET".equalsIgnoreCase(method) && path.startsWith("/api/v1/auth/sso/"))
                || ("POST".equalsIgnoreCase(method) && "/api/v1/internal/mcp-gateway/artifacts".equals(path))
                || ("POST".equalsIgnoreCase(method) && "/api/v1/mcp".equals(path))
                || ("POST".equalsIgnoreCase(method) && path.startsWith("/api/v1/triggers/webhook/"))
                || (("GET".equalsIgnoreCase(method) || "POST".equalsIgnoreCase(method))
                        && path.startsWith("/api/v1/channels/wecom/"))
                || ("POST".equalsIgnoreCase(method) && (path.startsWith("/api/v1/channels/dingtalk/")
                        || path.startsWith("/api/v1/channels/feishu/")))
                || path.startsWith("/api/v1/scim/v2/")
                || ("GET".equalsIgnoreCase(method) && path.startsWith("/api/v1/agent-icons/"))
                || ("GET".equalsIgnoreCase(method) && path.startsWith("/api/v1/public/shares/"))
                || ("POST".equalsIgnoreCase(method) && "/api/v1/oauth/token".equals(path))
                || (("GET".equalsIgnoreCase(method) || "POST".equalsIgnoreCase(method))
                        && path.startsWith("/api/v1/public/embed/"))
                || ("GET".equalsIgnoreCase(method) && "/api/v1/a2a/jwks.json".equals(path))
                || ("GET".equalsIgnoreCase(method) && path.startsWith("/api/v1/a2a/agent-cards/"));
    }

    private static boolean enforceOpenPlatformScopes(HttpServletResponse response, List<String> scopes, String path)
            throws IOException {
        if (OpenPlatformScopes.allows(scopes, path)) {
            return true;
        }
        writeError(response, path, HttpServletResponse.SC_FORBIDDEN,
                "访问凭证缺少所需权限范围：" + OpenPlatformScopes.requiredLabel(path));
        return false;
    }

    private static boolean isAdminPath(String path) {
        return path.startsWith("/api/v1/extensions")
                || path.startsWith("/api/v1/slots")
                || path.startsWith("/api/v1/llm-profiles")
                || path.startsWith("/api/v1/agent-profiles")
                || path.startsWith("/api/v1/members")
                || path.startsWith("/api/v1/acl")
                || path.startsWith("/api/v1/admin/");
    }

    private static void writeUnauthorized(HttpServletResponse response, String path, String message)
            throws IOException {
        writeError(response, path, HttpServletResponse.SC_UNAUTHORIZED,
                message == null || message.isBlank() ? "未登录" : message);
    }

    private static void writeError(HttpServletResponse response, int status, String message) throws IOException {
        writeError(response, "", status, message);
    }

    /** A2A 协议端点（/api/v1/a2a/**）使用 google.rpc.Status 形状的 A2A 错误；其余路径保持既有 {error: message}。 */
    private static void writeError(HttpServletResponse response, String path, int status, String message)
            throws IOException {
        response.setStatus(status);
        if (path != null && path.startsWith("/api/v1/a2a/")) {
            response.setContentType("application/a2a+json;charset=UTF-8");
            String rpcStatus = switch (status) {
                case 401 -> "UNAUTHENTICATED";
                case 403 -> "PERMISSION_DENIED";
                case 404 -> "NOT_FOUND";
                case 429 -> "RESOURCE_EXHAUSTED";
                default -> status >= 500 ? "INTERNAL" : "INVALID_ARGUMENT";
            };
            Map<String, Object> error = new java.util.LinkedHashMap<>();
            error.put("code", status);
            error.put("status", rpcStatus);
            error.put("message", message);
            response.getWriter().write(Utils.stringify(Map.of("error", error)));
            return;
        }
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(Utils.stringify(Map.of("error", message)));
    }
}
