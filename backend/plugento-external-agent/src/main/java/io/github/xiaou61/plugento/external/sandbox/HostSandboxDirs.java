package io.github.xiaou61.plugento.external.sandbox;

import io.github.xiaou61.plugento.external.config.ExternalAgentProperties;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/** LOCAL / DOCKER 共用的宿主会话目录管理。 */
final class HostSandboxDirs {

    private HostSandboxDirs() {}

    private static Path workspacePath(Path base, long workspaceId, long sessionId) {
        Path dir = base.resolve("ws-" + workspaceId).resolve("s-" + sessionId).normalize();
        if (!dir.startsWith(base)) {
            throw new IllegalStateException("非法的工作目录路径");
        }
        return dir;
    }

    private static Path statePath(Path base, long workspaceId, long sessionId) {
        Path dir = base.resolve("ws-" + workspaceId).resolve("agent-state").resolve("s-" + sessionId).normalize();
        if (!dir.startsWith(base)) {
            throw new IllegalStateException("非法的 Agent 状态目录路径");
        }
        return dir;
    }

    static Path workspaceDir(ExternalAgentProperties properties, long workspaceId, long sessionId) {
        Path base = Path.of(properties.workspaceDir()).toAbsolutePath().normalize();
        Path dir = workspacePath(base, workspaceId, sessionId);
        try {
            Files.createDirectories(dir);
            return dir;
        } catch (IOException e) {
            throw new IllegalStateException("无法创建外部 Agent 工作目录：" + e.getMessage(), e);
        }
    }

    /** 每个会话独立的底座 HOME 状态目录（挂载为容器 /root），用于 ACP 会话恢复。 */
    static Path stateDir(ExternalAgentProperties properties, long workspaceId, long sessionId) {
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

    static void writeFile(Path workspace, String name, byte[] content) {
        if (name == null || name.isBlank() || content == null) {
            return;
        }
        Path target = workspace.resolve(name).normalize();
        if (!target.startsWith(workspace) || target.equals(workspace)) {
            return;
        }
        try {
            Files.write(target, content, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE);
        } catch (IOException e) {
            throw new IllegalStateException("写入外部 Agent 附件失败：" + e.getMessage(), e);
        }
    }

    /** 删除会话对应的外部工作区和底座状态目录。 */
    static void delete(ExternalAgentProperties properties, long workspaceId, long sessionId) {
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
}
