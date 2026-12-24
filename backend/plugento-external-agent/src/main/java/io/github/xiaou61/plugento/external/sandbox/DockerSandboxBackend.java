package io.github.xiaou61.plugento.external.sandbox;

import io.github.xiaou61.plugento.external.config.ExternalAgentProperties;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** DOCKER 沙箱后端：每次 Run 起一个隔离容器，只挂载会话工作区与底座状态目录。 */
public final class DockerSandboxBackend implements SandboxBackend {

    public static final String CONTAINER_WORKDIR = "/workspace";
    /** 底座会话文件（~/.claude、~/.codex、~/.pi）都写在容器 HOME，挂到 /root 才能跨 Run 保留。 */
    public static final String CONTAINER_HOME = "/root";

    private final ExternalAgentProperties properties;

    public DockerSandboxBackend(ExternalAgentProperties properties) {
        this.properties = properties;
    }

    @Override
    public String id() {
        return "DOCKER";
    }

    @Override
    public SandboxSession open(SandboxSpec spec) {
        String image = spec.image() == null ? "" : spec.image().trim();
        if (image.isEmpty()) {
            throw new IllegalArgumentException("DOCKER 沙箱模式需要为连接器配置沙箱镜像（sandboxImage）");
        }
        Path workspace = HostSandboxDirs.workspaceDir(properties, spec.workspaceId(), spec.sessionId());
        Path stateDir = HostSandboxDirs.stateDir(properties, spec.workspaceId(), spec.sessionId());
        return new DockerSession(properties, spec.runId(), image, workspace, stateDir);
    }

    @Override
    public void deleteSessionData(long workspaceId, long sessionId) {
        HostSandboxDirs.delete(properties, workspaceId, sessionId);
    }

    /** 组装 docker run 参数（包级可见便于单测断言隔离参数，不真正启动容器）。 */
    static List<String> buildRunCommand(ExternalAgentProperties properties, long runId, String image,
            Path workspaceDir, Path stateDir, List<String> command, Map<String, String> env) {
        String containerName = "plugento-ext-" + runId;
        List<String> args = new ArrayList<>();
        args.add(properties.dockerCommand());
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
        return args;
    }

    private static final class DockerSession implements SandboxSession {

        private final ExternalAgentProperties properties;
        private final long runId;
        private final String image;
        private final Path workspaceDir;
        private final Path stateDir;

        private DockerSession(ExternalAgentProperties properties, long runId, String image, Path workspaceDir,
                Path stateDir) {
            this.properties = properties;
            this.runId = runId;
            this.image = image;
            this.workspaceDir = workspaceDir;
            this.stateDir = stateDir;
        }

        @Override
        public void writeFile(String name, byte[] content) {
            HostSandboxDirs.writeFile(workspaceDir, name, content);
        }

        @Override
        public SandboxProcess start(List<String> command, Map<String, String> env) {
            try {
                List<String> args = buildRunCommand(properties, runId, image, workspaceDir, stateDir, command, env);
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
                return new DockerProcess(builder.start(), "plugento-ext-" + runId, properties.dockerCommand());
            } catch (IOException e) {
                throw new IllegalStateException("无法启动外部 Agent 进程：" + e.getMessage(), e);
            }
        }
    }

    private static final class DockerProcess implements SandboxProcess {

        private final Process process;
        private final String containerName;
        private final String dockerCommand;

        private DockerProcess(Process process, String containerName, String dockerCommand) {
            this.process = process;
            this.containerName = containerName;
            this.dockerCommand = dockerCommand;
        }

        @Override
        public java.io.InputStream stdout() {
            return process.getInputStream();
        }

        @Override
        public java.io.OutputStream stdin() {
            return process.getOutputStream();
        }

        @Override
        public java.io.InputStream stderr() {
            return process.getErrorStream();
        }

        @Override
        public String cwd() {
            return CONTAINER_WORKDIR;
        }

        @Override
        public boolean alive() {
            return process.isAlive();
        }

        @Override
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
            if (containerName != null && dockerCommand != null) {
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
