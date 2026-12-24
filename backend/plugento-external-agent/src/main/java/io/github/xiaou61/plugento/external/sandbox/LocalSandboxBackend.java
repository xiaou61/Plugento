package io.github.xiaou61.plugento.external.sandbox;

import io.github.xiaou61.plugento.external.config.ExternalAgentProperties;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** LOCAL 沙箱后端：受信任本机模式，独立会话工作区并清空宿主环境，仅供开发/测试。 */
public final class LocalSandboxBackend implements SandboxBackend {

    private final ExternalAgentProperties properties;

    public LocalSandboxBackend(ExternalAgentProperties properties) {
        this.properties = properties;
    }

    @Override
    public String id() {
        return "LOCAL";
    }

    @Override
    public SandboxSession open(SandboxSpec spec) {
        Path workspace = HostSandboxDirs.workspaceDir(properties, spec.workspaceId(), spec.sessionId());
        HostSandboxDirs.stateDir(properties, spec.workspaceId(), spec.sessionId());
        return new LocalSession(properties, workspace);
    }

    @Override
    public void deleteSessionData(long workspaceId, long sessionId) {
        HostSandboxDirs.delete(properties, workspaceId, sessionId);
    }

    private static final class LocalSession implements SandboxSession {

        private final ExternalAgentProperties properties;
        private final Path workspaceDir;

        private LocalSession(ExternalAgentProperties properties, Path workspaceDir) {
            this.properties = properties;
            this.workspaceDir = workspaceDir;
        }

        @Override
        public void writeFile(String name, byte[] content) {
            HostSandboxDirs.writeFile(workspaceDir, name, content);
        }

        @Override
        public SandboxProcess start(List<String> command, Map<String, String> env) {
            try {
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
                return new LocalProcess(builder.start(), workspaceDir.toAbsolutePath().toString());
            } catch (IOException e) {
                throw new IllegalStateException("无法启动外部 Agent 进程：" + e.getMessage(), e);
            }
        }
    }

    private static final class LocalProcess implements SandboxProcess {

        private final Process process;
        private final String cwd;

        private LocalProcess(Process process, String cwd) {
            this.process = process;
            this.cwd = cwd;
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
            return cwd;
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
        }
    }
}
