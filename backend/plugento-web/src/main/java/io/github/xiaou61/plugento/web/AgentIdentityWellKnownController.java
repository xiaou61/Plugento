package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.kernel.api.identity.AgentIdentityApi;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Agent 身份公开元数据（ADR-0104）：JWKS 公钥集与身份/Token Exchange 元数据，供外部资源与 AAuth 兼容校验。
 * 路径不在 /api/v1 下，无需登录；只暴露公钥与端点能力声明。
 */
@RestController
public class AgentIdentityWellKnownController {

    private final AgentIdentityApi agentIdentityApi;

    public AgentIdentityWellKnownController(AgentIdentityApi agentIdentityApi) {
        this.agentIdentityApi = agentIdentityApi;
    }

    @GetMapping("/.well-known/agent-jwks.json")
    public ResponseEntity<Map<String, Object>> jwks() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)).cachePublic())
                .body(Map.of("keys", agentIdentityApi.jwks()));
    }

    @GetMapping("/.well-known/agent-identity.json")
    public ResponseEntity<AgentIdentityApi.WellKnownMetadata> metadata(HttpServletRequest request) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)).cachePublic())
                .body(agentIdentityApi.metadata(issuerFrom(request)));
    }

    private static String issuerFrom(HttpServletRequest request) {
        String proto = firstValue(request.getHeader("X-Forwarded-Proto"));
        if (proto.isBlank()) {
            proto = request.getScheme();
        }
        String host = firstValue(request.getHeader("X-Forwarded-Host"));
        if (host.isBlank()) {
            host = request.getHeader("Host");
        }
        if (host == null || host.isBlank()) {
            host = request.getServerName();
            int port = request.getServerPort();
            boolean defaultPort = ("http".equalsIgnoreCase(proto) && port == 80)
                    || ("https".equalsIgnoreCase(proto) && port == 443);
            if (!defaultPort) {
                host = host + ":" + port;
            }
        }
        return proto + "://" + host;
    }

    private static String firstValue(String header) {
        if (header == null) {
            return "";
        }
        int comma = header.indexOf(',');
        return (comma >= 0 ? header.substring(0, comma) : header).trim();
    }
}
