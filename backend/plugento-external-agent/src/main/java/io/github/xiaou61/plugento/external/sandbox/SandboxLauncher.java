package io.github.xiaou61.plugento.external.sandbox;

import io.github.xiaou61.plugento.external.config.ExternalAgentProperties;
import io.github.xiaou61.plugento.external.persistence.ExternalAgentRow;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 外部 Agent 沙箱启动器：按 agent_runtimes.sandbox_mode 选择已注册的 SandboxBackend。
 * 默认注册 LOCAL（测试）、DOCKER（推荐隔离）与 OPENSANDBOX（配置了 OpenSandbox 地址才可用）；
 * 新增后端实现 SandboxBackend 并加入构造列表即可扩展。
 */
public final class SandboxLauncher {

    private final ExternalAgentProperties properties;
    private final Map<String, SandboxBackend> backends;

    public SandboxLauncher(ExternalAgentProperties properties) {
        this(properties, List.of(new LocalSandboxBackend(properties), new DockerSandboxBackend(properties),
                new OpenSandboxBackend(properties)));
    }

    public SandboxLauncher(ExternalAgentProperties properties, List<SandboxBackend> backends) {
        this.properties = properties;
        Map<String, SandboxBackend> map = new LinkedHashMap<>();
        if (backends != null) {
            for (SandboxBackend backend : backends) {
                map.put(backend.id().trim().toUpperCase(Locale.ROOT), backend);
            }
        }
        this.backends = Collections.unmodifiableMap(map);
    }

    public List<String> modes() {
        List<String> modes = new ArrayList<>();
        for (Map.Entry<String, SandboxBackend> entry : backends.entrySet()) {
            if (entry.getValue().available()) {
                modes.add(entry.getKey());
            }
        }
        return modes;
    }

    public boolean supportsMode(String mode) {
        SandboxBackend backend = mode == null ? null : backends.get(mode.trim().toUpperCase(Locale.ROOT));
        return backend != null && backend.available();
    }

    public SandboxSession open(ExternalAgentRow row, long workspaceId, long sessionId, long runId) {
        if (row == null) {
            throw new IllegalArgumentException("外部 Agent 运行底座不存在");
        }
        String mode = row.sandboxMode == null || row.sandboxMode.isBlank()
                ? properties.defaultSandboxMode() : row.sandboxMode.trim().toUpperCase(Locale.ROOT);
        SandboxBackend backend = backends.get(mode);
        if (backend == null || !backend.available()) {
            throw new IllegalArgumentException("不支持的外部 Agent 沙箱模式：" + mode);
        }
        return backend.open(new SandboxSpec(workspaceId, sessionId, runId, row.sandboxImage));
    }

    /** 会话删除时清理所有后端的会话数据（LOCAL/DOCKER 共用宿主目录，重复清理无副作用）。 */
    public void deleteSessionData(long workspaceId, long sessionId) {
        for (SandboxBackend backend : backends.values()) {
            backend.deleteSessionData(workspaceId, sessionId);
        }
    }
}
