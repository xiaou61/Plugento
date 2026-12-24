package io.github.xiaou61.plugento.codesandbox.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** 代码执行模块配置（前缀 plugento.code-sandbox）；默认关闭，开关默认值可由管理端功能开关覆盖。 */
@ConfigurationProperties(prefix = "plugento.code-sandbox")
public record CodeSandboxProperties(
        Boolean enabled,
        String dockerCommand,
        String dockerImage,
        String dockerNetwork,
        Integer defaultTimeoutSeconds,
        Integer maxTimeoutSeconds,
        Integer maxOutputChars) {

    public CodeSandboxProperties {
        enabled = Boolean.TRUE.equals(enabled);
        dockerCommand = dockerCommand == null || dockerCommand.isBlank() ? "docker" : dockerCommand.trim();
        dockerImage = dockerImage == null || dockerImage.isBlank() ? "python:3.12-slim" : dockerImage.trim();
        dockerNetwork = dockerNetwork == null || dockerNetwork.isBlank() ? "none" : dockerNetwork.trim();
        maxTimeoutSeconds = maxTimeoutSeconds == null || maxTimeoutSeconds <= 0 ? 60 : Math.min(maxTimeoutSeconds, 600);
        defaultTimeoutSeconds = defaultTimeoutSeconds == null || defaultTimeoutSeconds <= 0
                ? 10 : Math.min(defaultTimeoutSeconds, maxTimeoutSeconds);
        maxOutputChars = maxOutputChars == null || maxOutputChars <= 0 ? 20000 : Math.min(maxOutputChars, 200000);
    }
}
