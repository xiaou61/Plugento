package io.github.xiaou61.plugento.external.sandbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.xiaou61.plugento.external.config.ExternalAgentProperties;
import io.github.xiaou61.plugento.external.persistence.ExternalAgentRow;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SandboxLauncherTest {

    private static ExternalAgentProperties props(String workspaceDir) {
        return new ExternalAgentProperties(true, workspaceDir, "DOCKER", "docker", "bridge", 1800,
                "plugento-agent-runtime:latest");
    }

    private static ExternalAgentRow row(String mode, String image) {
        ExternalAgentRow row = new ExternalAgentRow();
        row.sandboxMode = mode;
        row.sandboxImage = image;
        return row;
    }

    @Test
    @DisplayName("默认注册 LOCAL 与 DOCKER，未知模式被拒绝")
    void defaultModesAndUnknownMode() {
        SandboxLauncher launcher = new SandboxLauncher(props(null));
        assertThat(launcher.modes()).containsExactly("LOCAL", "DOCKER");
        assertThat(launcher.supportsMode("docker")).isTrue();
        assertThat(launcher.supportsMode("OPENSANDBOX")).isFalse();
        assertThatThrownBy(() -> launcher.open(row("OPENSANDBOX", "img"), 1, 2, 3))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("不支持的外部 Agent 沙箱模式");
    }

    @Test
    @DisplayName("SandboxBackend 可扩展：open 按 sandboxMode 选择后端并传入会话参数")
    void openDelegatesToSelectedBackend() {
        SandboxSpec[] captured = new SandboxSpec[1];
        SandboxBackend fake = new SandboxBackend() {
            @Override
            public String id() {
                return "fake";
            }

            @Override
            public SandboxSession open(SandboxSpec spec) {
                captured[0] = spec;
                return new SandboxSession() {
                    @Override
                    public void writeFile(String name, byte[] content) {}

                    @Override
                    public SandboxProcess start(List<String> command, Map<String, String> env) {
                        return null;
                    }
                };
            }
        };
        SandboxLauncher launcher = new SandboxLauncher(props(null), List.of(fake));
        assertThat(launcher.modes()).containsExactly("FAKE");
        launcher.open(row("faKe", "custom-image"), 10, 20, 30);
        assertThat(captured[0]).isEqualTo(new SandboxSpec(10, 20, 30, "custom-image"));
    }

    @Test
    @DisplayName("DOCKER 参数保持隔离与挂载约定")
    void dockerCommandKeepsIsolationFlags() {
        Path workspace = Path.of("ws-dir");
        Path state = Path.of("state-dir");
        Map<String, String> env = new LinkedHashMap<>();
        env.put("OPENAI_BASE_URL", "http://llm/v1");
        env.put("OPENAI_API_KEY", "secret");
        List<String> args = DockerSandboxBackend.buildRunCommand(props(null), 42L, "runtime:test", workspace, state,
                List.of("python", "agent.py"), env);

        assertThat(args).startsWith("docker", "run", "--rm", "-i", "--name", "plugento-ext-42");
        assertThat(args).contains("--cap-drop", "ALL", "--security-opt", "no-new-privileges", "--network", "bridge",
                "--cpus", "1", "--memory", "512m", "--pids-limit", "128");
        assertThat(args).contains(workspace.toAbsolutePath() + ":/workspace:rw",
                state.toAbsolutePath() + ":/root:rw");
        assertThat(args).containsSequence("-e", "OPENAI_BASE_URL", "-e", "OPENAI_API_KEY");
        assertThat(args).doesNotContain("secret");
        assertThat(args.subList(args.size() - 3, args.size())).containsExactly("runtime:test", "python", "agent.py");
    }

    @Test
    @DisplayName("DOCKER 模式缺少镜像时拒绝打开会话")
    void dockerOpenRequiresImage() {
        DockerSandboxBackend backend = new DockerSandboxBackend(props(null));
        assertThatThrownBy(() -> backend.open(new SandboxSpec(1, 2, 3, " ")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sandboxImage");
    }

    @Test
    @DisplayName("LOCAL 后端在独立宿主目录写入附件并在会话删除时清理")
    void localBackendWritesAndDeletesSessionFiles(@TempDir Path dir) throws Exception {
        LocalSandboxBackend backend = new LocalSandboxBackend(props(dir.toString()));
        SandboxSession session = backend.open(new SandboxSpec(7, 8, 9, null));
        session.writeFile("note.txt", "hello".getBytes(StandardCharsets.UTF_8));
        Path written = dir.resolve("ws-7").resolve("s-8").resolve("note.txt");
        assertThat(Files.readString(written)).isEqualTo("hello");
        assertThat(dir.resolve("ws-7").resolve("agent-state").resolve("s-8")).isDirectory();

        backend.deleteSessionData(7, 8);
        assertThat(dir.resolve("ws-7").resolve("s-8")).doesNotExist();
        assertThat(dir.resolve("ws-7").resolve("agent-state").resolve("s-8")).doesNotExist();
    }
}
