package io.github.xiaou61.plugento.a2a.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

/** A2A 模块配置（前缀 plugento.a2a）；运行时开关为平台设置 features.a2a（默认关闭，ADR-0099）。 */
@ConfigurationProperties(prefix = "plugento.a2a")
public record A2aProperties(
        Boolean enabled,
        Long workspaceId,
        Boolean allowPrivate,
        String agentCardSigningKey,
        Integer httpTimeoutSeconds) {

    @ConstructorBinding
    public A2aProperties {
        enabled = Boolean.TRUE.equals(enabled);
        workspaceId = workspaceId == null || workspaceId <= 0 ? 1L : workspaceId;
        allowPrivate = Boolean.TRUE.equals(allowPrivate);
        agentCardSigningKey = agentCardSigningKey == null ? "" : agentCardSigningKey.trim();
        httpTimeoutSeconds = httpTimeoutSeconds == null || httpTimeoutSeconds < 1 || httpTimeoutSeconds > 120
                ? 15 : httpTimeoutSeconds;
    }
}
