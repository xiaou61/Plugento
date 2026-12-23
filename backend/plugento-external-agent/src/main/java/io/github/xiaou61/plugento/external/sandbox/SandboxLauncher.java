package io.github.xiaou61.plugento.external.sandbox;

import io.github.xiaou61.plugento.external.config.ExternalAgentProperties;
import io.github.xiaou61.plugento.external.persistence.ExternalAgentRow;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * 外部 Agent 进程启动器：LOCAL 为受信任本机模式，DOCKER 为推荐的隔离沙箱模式。
 * 子进程环境变量只包含最小基础变量与连接器显式配置的 env/secretEnv，不继承后端凭据。
 */
public final class SandboxLauncher {

    public static final String CONTAINER_WORKDIR = "/workspace";
    /** 底座会话文件（~/.claude、~/.codex、~/.pi）都写在容器 HOME，挂到 /root 才能跨 Run 保留。 */
    public static final String CONTAINER_HOME = "/root";

    private final ExternalAgentProperties properties;

    public SandboxLauncher(ExternalAgentProperties properties) {
        this.properties = properties;
    }

    private Path workspacePath(Path base, long workspaceId, long sessionId) {
        Path dir = base.resolve("ws-" + workspaceId).resolve("s-" + sessionId).normalize();
        if (!dir.startsWith(base)) {
            throw new IllegalStateException("非法的工作目录路径");
        }
        return dir;
    }

    private Path statePath(Path base, long workspaceId, long sessionId) {
        Path dir = base.resolve("ws-" + workspaceId).resolve("agent-state").resolve("s-" + sessionId).normalize();
        if (!dir.startsWith(base)) {
            throw new IllegalStateException("非法的 Agent 状态目录路径");
        }
        return dir;
    }

    public Path workspaceDir(long workspaceId, long sessionId) {
        Path base = Path.of(properties.workspaceDir()).toAbsolutePath().normalize();
        Path dir = workspacePath(base, workspaceId, sessionId);
        try {
            Files.createDirectories(dir);
            return dir;
        } catch (IOException e) {
            throw new IllegalStateException("无法创建外部 Agent 工作目录：" + e.getMessage(), e);
        }
    }

    /** 删除会话对应的外部工作区和底座状态目录（会话删除时调用）。 */
    public void deleteSessionDirs(long workspaceId, long sessionId) {
        Path base = Path.of(properties.workspaceDir()).toAbsolutePath().normalize();
        for (Path target : List.of(workspacePath(base, workspaceId, sessionId), statePath(base, workspaceId, sessionId))) {
            if (!Files.exists(target)) {
                continue;
            }
            try (Stream<Path> walk = Files.walk(target)) {
                walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                    try {
                        Files.deleteIfExists(path);
                    } catch (IOException ignored) {
                        // 尽力清理
                    }
                });
            } catch (IOException ignored) {
                // 尽力清理
            }
        }
    }

    /** 每个会话独立的底座 HOME 状态目录（挂载为容器 /root），用于 ACP 会话恢复。 */
    public Path stateDir(long workspaceId, long sessionId) {
        Path base = Path.of(properties.workspaceDir()).toAbsolutePath().normalize();
        Path dir = statePath(base, workspaceId, sessionId);
        try {
            Files.createDirectories(dir);
            try {
                // 底座可能把 provider 密钥写进 ~/.codex 等配置，状态目录仅限宿主属主访问
                Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwx------"));
            } catch (UnsupportedOperationException ignored) {
                // 非 POSIX 文件系统跳过权限收紧
            }
            return dir;
        } catch (IOException e) {
            throw new IllegalStateException("无法创建外部 Agent 状态目录：" + e.getMessage(), e);
        }
    }

    public Launched launch(ExternalAgentRow row, List<String> command, Path workspaceDir, Path stateDir, long runId,
            Map<String, String> env) {
        if (command == null || command.isEmpty()) {
            throw new IllegalArgumentException("外部 Agent 启动命令为空");
        }
        String mode = row.sandboxMode == null || row.sandboxMode.isBlank()
                ? properties.defaultSandboxMode() : row.sandboxMode.trim().toUpperCase(java.util.Locale.ROOT);
        if (!"DOCKER".equals(mode) && !"LOCAL".equals(mode)) {
            throw new IllegalArgumentException("不支持的外部 Agent 沙箱模式：" + mode);
        }
        try {
            if ("DOCKER".equals(mode)) {
                return launchDocker(row, command, workspaceDir, stateDir, runId, env);
            }
            return launchLocal(command, workspaceDir, env);
        } catch (IOException e) {
            throw new IllegalStateException("无法启动外部 Agent 进程：" + e.getMessage(), e);
        }
    }

    private Launched launchLocal(List<String> command, Path workspaceDir, Map<String, String> env) throws IOException {
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.directory(workspaceDir.toFile());
        builder.redirectErrorStream(false);
        Map<String, String> processEnv = builder.environment();
        String path = System.getenv("PATH");
        String home = System.getenv("HOME");
        processEnv.clear();
        if (path != null) {
            processEnv.put("PATH", path);
        }
        if (home != null) {
            processEnv.put("HOME", home);
        }
        processEnv.put("LANG", System.getenv().getOrDefault("LANG", "C.UTF-8"));
        processEnv.putAll(env);
        return new Launched(builder.start(), workspaceDir.toAbsolutePath().toString(), false, null, null);
    }

    private Launched launchDocker(ExternalAgentRow row, List<String> command, Path workspaceDir, Path stateDir,
            long runId, Map<String, String> env) throws IOException {
        String image = row.sandboxImage == null ? "" : row.sandboxImage.trim();
        if (image.isEmpty()) {
            throw new IllegalArgumentException("DOCKER 沙箱模式需要为连接器配置沙箱镜像（sandboxImage）");
        }
        String containerName = "plugento-ext-" + runId;
        String docker = properties.dockerCommand();
        List<String> args = new ArrayList<>();
        args.add(docker);
        args.add("run");
        args.add("--rm");
        args.add("-i");
        args.add("--name");
        args.add(containerName);
        args.add("--workdir");
        args.add(CONTAINER_WORKDIR);
        args.add("--volume");
        args.add(workspaceDir.toAbsolutePath() + ":" + CONTAINER_WORKDIR + ":rw");
        args.add("--volume");
        args.add(stateDir.toAbsolutePath() + ":" + CONTAINER_HOME + ":rw");
        args.add("--network");
        args.add(properties.dockerNetwork());
        args.add("--cpus");
        args.add("1");
        args.add("--memory");
        args.add("512m");
        args.add("--pids-limit");
        args.add("128");
        args.add("--cap-drop");
        args.add("ALL");
        args.add("--security-opt");
        args.add("no-new-privileges");
        args.add("--tmpfs");
        args.add("/tmp:rw,size=128m");
        for (String key : env.keySet()) {
            args.add("-e");
            args.add(key);
        }
        args.add(image);
        args.addAll(command);

        ProcessBuilder builder = new ProcessBuilder(args);
        builder.redirectErrorStream(false);
        Map<String, String> processEnv = builder.environment();
        processEnv.clear();
        processEnv.putAll(env);
        String path = System.getenv("PATH");
        String home = System.getenv("HOME");
        if (path != null) {
            processEnv.put("PATH", path);
        }
        if (home != null) {
            processEnv.put("HOME", home);
        }
        return new Launched(builder.start(), CONTAINER_WORKDIR, true, containerName, docker);
    }

    /** 一次已启动的外部 Agent 进程（本地进程或 docker run 客户端）。 */
    public static final class Launched {
        private final Process process;
        private final String agentCwd;
        private final boolean docker;
        private final String containerName;
        private final String dockerCommand;

        Launched(Process process, String agentCwd, boolean docker, String containerName, String dockerCommand) {
            this.process = process;
            this.agentCwd = agentCwd;
            this.docker = docker;
            this.containerName = containerName;
            this.dockerCommand = dockerCommand;
        }

        public Process process() {
            return process;
        }

        public String agentCwd() {
            return agentCwd;
        }

        public boolean docker() {
            return docker;
        }

        public void destroy() {
            try {
                process.toHandle().descendants().forEach(handle -> {
                    try {
                        handle.destroyForcibly();
                    } catch (RuntimeException ignored) {
                        // 子进程可能已退出
                    }
                });
            } catch (RuntimeException ignored) {
                // 无法枚举子进程时退化为只销毁顶层进程
            }
            try {
                process.destroy();
            } catch (RuntimeException ignored) {
                // 进程可能已退出
            }
            if (docker && containerName != null && dockerCommand != null) {
                try {
                    Process rm = new ProcessBuilder(dockerCommand, "rm", "-f", containerName)
                            .redirectErrorStream(true).start();
                    rm.onExit().orTimeout(3, TimeUnit.SECONDS).exceptionally(error -> {
                        rm.destroyForcibly();
                        return null;
                    });
                } catch (IOException | RuntimeException ignored) {
                    // 容器可能已随 --rm 清理
                }
            }
        }
    }
}
