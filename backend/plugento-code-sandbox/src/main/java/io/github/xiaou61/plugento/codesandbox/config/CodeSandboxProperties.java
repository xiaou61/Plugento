package io.github.xiaou61.plugento.codesandbox.config;

import java.util.Locale;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

/** 代码执行模块配置（前缀 plugento.code-sandbox）；默认关闭，开关默认值可由管理端功能开关覆盖。 */
@ConfigurationProperties(prefix = "plugento.code-sandbox")
public record CodeSandboxProperties(
        Boolean enabled,
        String dockerCommand,
        String dockerImage,
        String dockerNetwork,
        Integer defaultTimeoutSeconds,
        Integer maxTimeoutSeconds,
        Integer maxOutputChars,
        String runtime,
        String opensandboxUrl,
        String opensandboxApiKey,
        String opensandboxImage,
        String opensandboxCpu,
        String opensandboxMemory,
        Integer opensandboxTimeoutSeconds) {

    public CodeSandboxProperties(Boolean enabled, String dockerCommand, String dockerImage, String dockerNetwork,
            Integer defaultTimeoutSeconds, Integer maxTimeoutSeconds, Integer maxOutputChars) {
        this(enabled, dockerCommand, dockerImage, dockerNetwork, defaultTimeoutSeconds, maxTimeoutSeconds,
                maxOutputChars, null, null, null, null, null, null, null);
    }

    @ConstructorBinding
    public CodeSandboxProperties {
        enabled = Boolean.TRUE.equals(enabled);
        dockerCommand = dockerCommand == null || dockerCommand.isBlank() ? "docker" : dockerCommand.trim();
        dockerImage = dockerImage == null || dockerImage.isBlank() ? "python:3.12-slim" : dockerImage.trim();
        dockerNetwork = dockerNetwork == null || dockerNetwork.isBlank() ? "none" : dockerNetwork.trim();
        maxTimeoutSeconds = maxTimeoutSeconds == null || maxTimeoutSeconds <= 0 ? 60 : Math.min(maxTimeoutSeconds, 600);
        defaultTimeoutSeconds = defaultTimeoutSeconds == null || defaultTimeoutSeconds <= 0
                ? 10 : Math.min(defaultTimeoutSeconds, maxTimeoutSeconds);
        maxOutputChars = maxOutputChars == null || maxOutputChars <= 0 ? 20000 : Math.min(maxOutputChars, 200000);
        runtime = runtime == null || runtime.isBlank() ? "docker" : runtime.trim().toLowerCase(Locale.ROOT);
        if (!"docker".equals(runtime) && !"opensandbox".equals(runtime)) {
            throw new IllegalArgumentException("代码执行运行时只支持 docker 或 opensandbox：" + runtime);
        }
        opensandboxUrl = opensandboxUrl == null ? "" : opensandboxUrl.trim();
        opensandboxApiKey = opensandboxApiKey == null ? "" : opensandboxApiKey.trim();
        opensandboxImage = opensandboxImage == null || opensandboxImage.isBlank()
                ? "opensandbox/code-interpreter:v1.1.0" : opensandboxImage.trim();
        opensandboxCpu = opensandboxCpu == null || opensandboxCpu.isBlank() ? "1" : opensandboxCpu.trim();
        opensandboxMemory = opensandboxMemory == null || opensandboxMemory.isBlank() ? "1Gi" : opensandboxMemory.trim();
        opensandboxTimeoutSeconds = opensandboxTimeoutSeconds == null || opensandboxTimeoutSeconds <= 0
                ? 1800 : opensandboxTimeoutSeconds;
    }
}
