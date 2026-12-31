package io.github.xiaou61.plugento.web;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * MCP Registry 发现配置（前缀 {@code plugento.mcp-registry}，ADR-0102）。
 *
 * <p>{@code baseUrl} 为官方 MCP Registry 基地址，每次请求前经 {@code OutboundUrlGuard} 做 SSRF 校验；
 * {@code allowPrivateHost} 仅用于测试/可信内网镜像，默认拒绝回环/私网/链路本地地址。</p>
 */
@ConfigurationProperties(prefix = "plugento.mcp-registry")
public record McpRegistryProperties(
        Boolean enabled,
        String baseUrl,
        String publicBaseUrl,
        Integer timeoutMs,
        Integer rateLimitPerMinute,
        Integer cacheSeconds,
        Boolean allowPrivateHost,
        String serverCardVersion) {

    public McpRegistryProperties {
        enabled = enabled == null || enabled;
        baseUrl = trimTrailing(baseUrl == null || baseUrl.isBlank()
                ? "https://registry.modelcontextprotocol.io" : baseUrl.trim());
        publicBaseUrl = trimTrailing(publicBaseUrl == null ? "" : publicBaseUrl.trim());
        timeoutMs = clamp(timeoutMs == null ? 8000 : timeoutMs, 500, 30000);
        rateLimitPerMinute = clamp(rateLimitPerMinute == null ? 30 : rateLimitPerMinute, 0, 600);
        cacheSeconds = clamp(cacheSeconds == null ? 120 : cacheSeconds, 0, 3600);
        allowPrivateHost = allowPrivateHost != null && allowPrivateHost;
        serverCardVersion = serverCardVersion == null || serverCardVersion.isBlank()
                ? "0.0.2-rc.1" : serverCardVersion.trim();
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static String trimTrailing(String value) {
        String result = value;
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }
}
