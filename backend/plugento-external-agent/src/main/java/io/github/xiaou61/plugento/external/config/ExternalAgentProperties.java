package io.github.xiaou61.plugento.external.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** 外部 Agent 模块配置（前缀 plugento.external-agents）；默认关闭。 */
@ConfigurationProperties(prefix = "plugento.external-agents")
public record ExternalAgentProperties(
        Boolean enabled,
        String workspaceDir,
        String defaultSandboxMode,
        String dockerCommand,
        String dockerNetwork,
        Integer runTimeoutSeconds,
        String defaultDockerImage) {

    public ExternalAgentProperties {
        enabled = Boolean.TRUE.equals(enabled);
        workspaceDir = workspaceDir == null || workspaceDir.isBlank() ? "data/external-workspaces" : workspaceDir.trim();
        defaultSandboxMode = defaultSandboxMode == null || defaultSandboxMode.isBlank()
                ? "DOCKER" : defaultSandboxMode.trim().toUpperCase(java.util.Locale.ROOT);
        if (!"DOCKER".equals(defaultSandboxMode) && !"LOCAL".equals(defaultSandboxMode)) {
            throw new IllegalArgumentException("外部 Agent 沙箱模式仅支持 DOCKER 或 LOCAL：" + defaultSandboxMode);
        }
        dockerCommand = dockerCommand == null || dockerCommand.isBlank() ? "docker" : dockerCommand.trim();
        dockerNetwork = dockerNetwork == null || dockerNetwork.isBlank() ? "bridge" : dockerNetwork.trim();
        runTimeoutSeconds = runTimeoutSeconds == null || runTimeoutSeconds <= 0 ? 1800 : runTimeoutSeconds;
        defaultDockerImage = defaultDockerImage == null || defaultDockerImage.isBlank()
                ? "plugento-agent-runtime:latest" : defaultDockerImage.trim();
    }
}
