package io.github.xiaou61.plugento.external.sandbox;

import io.github.xiaou61.plugento.common.util.Json;
import io.github.xiaou61.plugento.external.config.ExternalAgentProperties;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * OPENSANDBOX 可选远程沙箱后端（ADR-0036 A2，可选；DOCKER 仍为默认）：
 * 每个 Plugento 会话复用一个 OpenSandbox 沙箱（metadata 标注 workspace/session，TTL 续期，会话删除时销毁）；
 * 沙箱 entrypoint 启动镜像内置的 ACP WebSocket 桥（docker/agent-runtime/plugento-acp-ws-bridge.mjs），
 * 附件经 execd 文件 API 上传到 /workspace，ACP 命令与环境写入 /workspace/.plugento-acp.json 后经端口代理 WebSocket 桥接。
 */
public final class OpenSandboxBackend implements SandboxBackend {

    public static final String ID = "OPENSANDBOX";
    public static final String CONTAINER_WORKDIR = "/workspace";
    static final int EXECD_PORT = 44772;
    static final String CONFIG_PATH = "/workspace/.plugento-acp.json";
    private static final long READY_TIMEOUT_MS = 60_000;
    private static final String BRIDGE_COMMAND =
            "mkdir -p /workspace && exec node /usr/local/bin/plugento-acp-ws-bridge.mjs --port %d";

    private final ExternalAgentProperties properties;
    private final OpenSandboxClient client;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final Map<String, SandboxState> sessions = new ConcurrentHashMap<>();

    public OpenSandboxBackend(ExternalAgentProperties properties) {
        this(properties, new OpenSandboxClient(properties.opensandboxUrl(), properties.opensandboxApiKey()));
    }

    OpenSandboxBackend(ExternalAgentProperties properties, OpenSandboxClient client) {
        this.properties = properties;
        this.client = client;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public boolean available() {
        return properties.opensandboxUrl() != null && !properties.opensandboxUrl().isBlank();
    }

    @Override
    public SandboxSession open(SandboxSpec spec) {
        if (!available()) {
            throw new IllegalStateException("未配置 OpenSandbox 服务地址（PLUGENTO_EXTERNAL_OPENSANDBOX_URL）");
        }
        SandboxState state = ensureSandbox(spec);
        return new OpenSandboxSession(state);
    }

    @Override
    public void deleteSessionData(long workspaceId, long sessionId) {
        String key = workspaceId + ":" + sessionId;
        SandboxState cached = sessions.remove(key);
        if (cached != null) {
            deleteQuietly(cached.id);
            return;
        }
        if (!available()) {
            return;
        }
        try {
            for (OpenSandboxClient.SandboxInfo info : client.listSandboxes()) {
                if (matches(info, workspaceId, sessionId)) {
                    deleteQuietly(info.id());
                }
            }
        } catch (RuntimeException ignored) {
            // 会话删除清理失败不阻塞主流程；TTL 会兜底回收
        }
    }

    private void deleteQuietly(String sandboxId) {
        try {
            client.deleteSandbox(sandboxId);
        } catch (RuntimeException ignored) {
            // 沙箱可能已过期或已被删除
        }
    }

    private SandboxState ensureSandbox(SandboxSpec spec) {
        String key = spec.workspaceId() + ":" + spec.sessionId();
        SandboxState cached = sessions.get(key);
        if (cached != null) {
            try {
                OpenSandboxClient.SandboxInfo info = client.getSandbox(cached.id);
                if ("Running".equalsIgnoreCase(info.state())) {
                    renew(cached.id);
                    cached.execd = client.endpoint(cached.id, EXECD_PORT);
                    return cached;
                }
            } catch (RuntimeException ignored) {
                // 沙箱可能已被 TTL 回收，继续重建
            }
            sessions.remove(key, cached);
        }
        for (OpenSandboxClient.SandboxInfo info : client.listSandboxes()) {
            if (matches(info, spec.workspaceId(), spec.sessionId()) && "Running".equalsIgnoreCase(info.state())) {
                SandboxState adopted = new SandboxState(info.id(), client.endpoint(info.id(), EXECD_PORT));
                renew(info.id());
                sessions.put(key, adopted);
                return adopted;
            }
        }
        String image = spec.image() != null && !spec.image().isBlank()
                ? spec.image().trim() : properties.defaultDockerImage();
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("source", "plugento");
        metadata.put("kind", "external-agent");
        metadata.put("plugentoWorkspaceId", String.valueOf(spec.workspaceId()));
        metadata.put("plugentoSessionId", String.valueOf(spec.sessionId()));
        List<String> entrypoint = List.of("sh", "-lc", BRIDGE_COMMAND.formatted(properties.opensandboxBridgePort()));
        String sandboxId = client.createSandbox(image, entrypoint, metadata, properties.opensandboxTimeoutSeconds(),
                properties.opensandboxCpu(), properties.opensandboxMemory());
        waitRunning(sandboxId);
        SandboxState created = new SandboxState(sandboxId, client.endpoint(sandboxId, EXECD_PORT));
        renew(sandboxId);
        sessions.put(key, created);
        return created;
    }

    private void renew(String sandboxId) {
        client.renew(sandboxId, Instant.now().plusSeconds(properties.opensandboxTimeoutSeconds()));
    }

    private void waitRunning(String sandboxId) {
        long deadline = System.currentTimeMillis() + READY_TIMEOUT_MS;
        while (System.currentTimeMillis() < deadline) {
            OpenSandboxClient.SandboxInfo info = client.getSandbox(sandboxId);
            if ("Running".equalsIgnoreCase(info.state())) {
                return;
            }
            if ("Failed".equalsIgnoreCase(info.state()) || "Terminated".equalsIgnoreCase(info.state())
                    || "Stopping".equalsIgnoreCase(info.state())) {
                String detail = info.reason().isBlank() ? info.message() : info.reason() + " " + info.message();
                throw new IllegalStateException("OpenSandbox 沙箱启动失败：" + detail.trim());
            }
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("等待 OpenSandbox 沙箱就绪被中断", e);
            }
        }
        throw new IllegalStateException("OpenSandbox 沙箱启动超时（" + (READY_TIMEOUT_MS / 1000) + " 秒）");
    }

    private static boolean matches(OpenSandboxClient.SandboxInfo info, long workspaceId, long sessionId) {
        Map<String, String> metadata = info.metadata();
        return "plugento".equals(metadata.get("source"))
                && "external-agent".equals(metadata.get("kind"))
                && String.valueOf(workspaceId).equals(metadata.get("plugentoWorkspaceId"))
                && String.valueOf(sessionId).equals(metadata.get("plugentoSessionId"));
    }

    private String httpScheme() {
        return properties.opensandboxUrl().trim().regionMatches(true, 0, "https://", 0, 8) ? "https" : "http";
    }

    private String wsScheme() {
        return httpScheme().equals("https") ? "wss" : "ws";
    }

    private static final class SandboxState {

        private final String id;
        private volatile OpenSandboxClient.Endpoint execd;

        private SandboxState(String id, OpenSandboxClient.Endpoint execd) {
            this.id = id;
            this.execd = execd;
        }
    }

    private final class OpenSandboxSession implements SandboxSession {

        private final SandboxState state;

        private OpenSandboxSession(SandboxState state) {
            this.state = state;
        }

        @Override
        public void writeFile(String name, byte[] content) {
            String safe = safeFileName(name);
            if (safe == null || content == null) {
                return;
            }
            client.uploadFile(state.execd, CONTAINER_WORKDIR + "/" + safe, content, null, httpScheme());
        }

        @Override
        public SandboxProcess start(List<String> command, Map<String, String> env) {
            Map<String, Object> config = new LinkedHashMap<>();
            config.put("command", command);
            config.put("env", env == null ? Map.of() : env);
            config.put("cwd", CONTAINER_WORKDIR);
            client.uploadFile(state.execd, CONFIG_PATH, Json.stringify(config).getBytes(StandardCharsets.UTF_8),
                    "600", httpScheme());
            OpenSandboxClient.Endpoint bridge = client.endpoint(state.id, properties.opensandboxBridgePort());
            String wsUrl = OpenSandboxClient.joinUrl(bridge.endpoint(), "", wsScheme());
            return OpenSandboxProcess.connect(http, URI.create(wsUrl), bridge.headers());
        }
    }

    private static String safeFileName(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        String normalized = name.replace('\\', '/');
        String base = normalized.substring(normalized.lastIndexOf('/') + 1);
        if (base.isEmpty() || ".".equals(base) || "..".equals(base) || base.indexOf('\0') >= 0) {
            return null;
        }
        return base;
    }
}
