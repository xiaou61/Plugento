package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.common.util.Utils;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * OAuth2 令牌端点（ADR-0085 / ADR-0104）：公开路径（AuthFilter 白名单），同时接受 JSON 与
 * application/x-www-form-urlencoded（及 Authorization: Basic 客户端认证）。
 * 支持 grant_type=client_credentials 与 urn:ietf:params:oauth:grant-type:token-exchange（RFC 8693）。
 * 审计/日志不记录 client_secret 与 access_token 明文。
 */
@RestController
@RequestMapping("/api/v1/oauth")
public class OAuthTokenController {

    static final int MAX_BODY_BYTES = 64 * 1024;

    private final OAuthClientService service;

    public OAuthTokenController(OAuthClientService service) {
        this.service = service;
    }

    @PostMapping("/token")
    public ResponseEntity<Object> token(HttpServletRequest request) throws IOException {
        Map<String, Object> fields = readFields(request);
        String grantType = stringValue(fields.get("grant_type"));
        if (grantType == null || grantType.isBlank()) {
            throw new IllegalArgumentException("缺少 grant_type");
        }
        String clientId = stringValue(fields.get("client_id"));
        String clientSecret = stringValue(fields.get("client_secret"));
        String basic = readBasicCredentials(request);
        if (basic != null) {
            String[] parts = basic.split(":", 2);
            if (parts.length == 2) {
                if (clientId == null || clientId.isBlank()) {
                    clientId = parts[0];
                }
                if (clientSecret == null || clientSecret.isBlank()) {
                    clientSecret = parts[1];
                }
            }
        }
        List<String> scopes = scopesValue(fields.get("scope"));
        Object response;
        if ("client_credentials".equals(grantType.trim())) {
            response = service.issueToken(clientId, clientSecret, scopes);
        } else if (OAuthClientService.TOKEN_EXCHANGE_GRANT.equals(grantType.trim())) {
            response = service.exchangeToken(clientId, clientSecret, new OAuthClientService.TokenExchangeRequest(
                    stringValue(fields.get("subject_token")),
                    stringValue(fields.get("subject_token_type")),
                    stringValue(fields.get("actor_token")),
                    stringValue(fields.get("actor_token_type")),
                    scopes,
                    stringValue(fields.get("audience")),
                    stringValue(fields.get("requested_token_type"))));
        } else {
            throw new IllegalArgumentException("仅支持 grant_type=client_credentials 或 "
                    + OAuthClientService.TOKEN_EXCHANGE_GRANT);
        }
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(response);
    }

    private Map<String, Object> readFields(HttpServletRequest request) throws IOException {
        String contentType = request.getContentType();
        boolean form = contentType != null
                && contentType.toLowerCase(Locale.ROOT).startsWith("application/x-www-form-urlencoded");
        if (form) {
            return parameterFields(request);
        }
        byte[] bytes = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
        if (bytes.length > MAX_BODY_BYTES) {
            throw new IllegalArgumentException("请求体过大（上限 64KB）");
        }
        if (bytes.length == 0) {
            return parameterFields(request);
        }
        try {
            Object parsed = Utils.jsonMapper().readValue(bytes, Object.class);
            if (parsed instanceof Map<?, ?> map) {
                Map<String, Object> out = new LinkedHashMap<>();
                map.forEach((key, value) -> out.put(String.valueOf(key), value));
                return out;
            }
            throw new IllegalArgumentException("请求体必须是 JSON 对象");
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("请求体不是合法 JSON");
        }
    }

    private static Map<String, Object> parameterFields(HttpServletRequest request) {
        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, String[]> params = request.getParameterMap();
        if (params != null) {
            params.forEach((key, values) -> {
                if (values != null && values.length > 0) {
                    out.put(key, values[0]);
                }
            });
        }
        return out;
    }

    private static String readBasicCredentials(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header == null || !header.regionMatches(true, 0, "Basic ", 0, 6)) {
            return null;
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(header.substring(6).trim());
            return new String(decoded, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static List<String> scopesValue(Object value) {
        if (value == null) {
            return List.of();
        }
        if (value instanceof Iterable<?> iterable) {
            List<String> out = new ArrayList<>();
            for (Object item : iterable) {
                List<String> parsed = OpenPlatformScopes.parseScopeText(stringValue(item));
                out.addAll(parsed);
            }
            return out;
        }
        return OpenPlatformScopes.parseScopeText(String.valueOf(value));
    }
}
