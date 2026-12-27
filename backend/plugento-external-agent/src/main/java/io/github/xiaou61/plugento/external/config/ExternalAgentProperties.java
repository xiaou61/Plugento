package io.github.xiaou61.plugento.external.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

/** 外部 Agent 模块配置（前缀 plugento.external-agents）；默认关闭。 */
@ConfigurationProperties(prefix = "plugento.external-agents")
public record ExternalAgentProperties(
        Boolean enabled,
        String workspaceDir,
        String defaultSandboxMode,
        String dockerCommand,
        String dockerNetwork,
        Integer runTimeoutSeconds,
        String defaultDockerImage,
        String opensandboxUrl,
        String opensandboxApiKey,
        Integer opensandboxBridgePort,
        String opensandboxCpu,
        String opensandboxMemory,
        Integer opensandboxTimeoutSeconds) {

    public ExternalAgentProperties(Boolean enabled, String workspaceDir, String defaultSandboxMode,
            String dockerCommand, String dockerNetwork, Integer runTimeoutSeconds, String defaultDockerImage) {
        this(enabled, workspaceDir, defaultSandboxMode, dockerCommand, dockerNetwork, runTimeoutSeconds,
                defaultDockerImage, null, null, null, null, null, null);
    }

    @ConstructorBinding
    public ExternalAgentProperties {
        enabled = Boolean.TRUE.equals(enabled);
        workspaceDir = workspaceDir == null || workspaceDir.isBlank() ? "data/external-workspaces" : workspaceDir.trim();
        defaultSandboxMode = defaultSandboxMode == null || defaultSandboxMode.isBlank()
                ? "DOCKER" : defaultSandboxMode.trim().toUpperCase(java.util.Locale.ROOT);
        if (!"DOCKER".equals(defaultSandboxMode) && !"LOCAL".equals(defaultSandboxMode)
                && !"OPENSANDBOX".equals(defaultSandboxMode)) {
            throw new IllegalArgumentException("外部 Agent 沙箱模式仅支持 DOCKER、LOCAL 或 OPENSANDBOX：" + defaultSandboxMode);
        }
        dockerCommand = dockerCommand == null || dockerCommand.isBlank() ? "docker" : dockerCommand.trim();
        dockerNetwork = dockerNetwork == null || dockerNetwork.isBlank() ? "bridge" : dockerNetwork.trim();
        runTimeoutSeconds = runTimeoutSeconds == null || runTimeoutSeconds <= 0 ? 1800 : runTimeoutSeconds;
        defaultDockerImage = defaultDockerImage == null || defaultDockerImage.isBlank()
                ? "plugento-agent-runtime:latest" : defaultDockerImage.trim();
        opensandboxUrl = opensandboxUrl == null ? "" : opensandboxUrl.trim();
        opensandboxApiKey = opensandboxApiKey == null ? "" : opensandboxApiKey.trim();
        opensandboxBridgePort = opensandboxBridgePort == null || opensandboxBridgePort <= 0 || opensandboxBridgePort > 65535
                ? 18765 : opensandboxBridgePort;
        opensandboxCpu = opensandboxCpu == null || opensandboxCpu.isBlank() ? "1" : opensandboxCpu.trim();
        opensandboxMemory = opensandboxMemory == null || opensandboxMemory.isBlank() ? "1Gi" : opensandboxMemory.trim();
        opensandboxTimeoutSeconds = opensandboxTimeoutSeconds == null || opensandboxTimeoutSeconds <= 0
                ? 1800 : opensandboxTimeoutSeconds;
    }
}
