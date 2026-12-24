package io.github.xiaou61.plugento.codesandbox.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.codesandbox.config.CodeSandboxProperties;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DockerCodeSandboxRuntimeTest {

    @Test
    @DisplayName("配置默认值与边界：默认关闭、无网络、默认 10s 最大 60s、输出 20000 字符")
    void propertyDefaultsAndBounds() {
        CodeSandboxProperties defaults =
                new CodeSandboxProperties(null, null, null, null, null, null, null);
        assertThat(defaults.enabled()).isFalse();
        assertThat(defaults.dockerCommand()).isEqualTo("docker");
        assertThat(defaults.dockerImage()).isEqualTo("python:3.12-slim");
        assertThat(defaults.dockerNetwork()).isEqualTo("none");
        assertThat(defaults.defaultTimeoutSeconds()).isEqualTo(10);
        assertThat(defaults.maxTimeoutSeconds()).isEqualTo(60);
        assertThat(defaults.maxOutputChars()).isEqualTo(20000);

        CodeSandboxProperties clamped =
                new CodeSandboxProperties(true, "docker", "img", "none", 100, 60, 999999);
        assertThat(clamped.defaultTimeoutSeconds()).isEqualTo(60);
        assertThat(clamped.maxOutputChars()).isEqualTo(200000);
    }

    @Test
    @DisplayName("Docker 运行参数：无宿主挂载、无网络、降权、限制资源、内嵌 Python 执行循环")
    void runCommandIsolatesContainer() {
        CodeSandboxProperties props =
                new CodeSandboxProperties(false, "docker", "python:3.12-slim", "none", 10, 60, 20000);
        List<String> args = DockerCodeSandboxRuntime.buildRunCommand(props, "plugento-code-99");

        assertThat(args).startsWith("docker", "run", "--rm", "-i", "--name", "plugento-code-99");
        assertThat(args).contains("--network", "none", "--cap-drop", "ALL", "--security-opt", "no-new-privileges",
                "--cpus", "1", "--memory", "512m", "--pids-limit", "128",
                "--tmpfs", "/tmp:rw,size=64m", "--tmpfs", "/workspace:rw,size=64m");
        assertThat(args).doesNotContain("--volume", "-v", "--privileged", "-e");
        assertThat(args).contains("python:3.12-slim", "python3", "-u", "-c");
        assertThat(args.get(args.size() - 1)).contains("redirect_stdout", "<python_run>");
    }
}
