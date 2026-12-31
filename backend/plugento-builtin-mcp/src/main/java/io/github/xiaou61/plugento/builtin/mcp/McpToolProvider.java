package io.github.xiaou61.plugento.builtin.mcp;

import io.github.xiaou61.plugento.kernel.api.core.ToolDescriptor;
import io.github.xiaou61.plugento.kernel.api.core.ToolResult;
import io.github.xiaou61.plugento.kernel.api.extension.ExtensionConfigProvider;
import io.github.xiaou61.plugento.kernel.api.mcp.McpCallResult;
import io.github.xiaou61.plugento.kernel.api.mcp.McpHost;
import io.github.xiaou61.plugento.kernel.api.mcp.McpServerSpec;
import io.github.xiaou61.plugento.kernel.api.mcp.McpSession;
import io.github.xiaou61.plugento.kernel.api.tool.ToolInvocationContext;
import io.github.xiaou61.plugento.kernel.api.tool.ToolProvider;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 把一个 MCP 插件包装成内核的 ToolProvider：工具名统一加 {@code {extensionId}__} 前缀；
 * 会话懒启动，工具列表首次拉取后缓存，出错后重置以便下次重连。
 * 按工作区隔离的插件按 workspaceId 维护独立会话与配置；全局共享插件只维护一个会话。
 */
public class McpToolProvider implements ToolProvider {

    private final McpHost host;
    private final McpServerSpec spec;
    private final String extensionId;
    private final ExtensionConfigProvider configProvider;
    private final Map<String, List<String>> toolAliases;
    private final Map<Long, McpSession> sessions = new HashMap<>();
    private final Map<Long, List<ToolDescriptor>> cachedTools = new HashMap<>();

    public McpToolProvider(McpHost host, McpServerSpec spec, String extensionId) {
        this(host, spec, extensionId, null, Map.of());
    }

    public McpToolProvider(McpHost host, McpServerSpec spec, String extensionId,
            ExtensionConfigProvider configProvider) {
        this(host, spec, extensionId, configProvider, Map.of());
    }

    public McpToolProvider(McpHost host, McpServerSpec spec, String extensionId,
            ExtensionConfigProvider configProvider, Map<String, List<String>> toolAliases) {
        this.host = host;
        this.spec = spec;
        this.extensionId = extensionId;
        this.configProvider = configProvider;
        Map<String, List<String>> copied = new LinkedHashMap<>();
        if (toolAliases != null) {
            for (Map.Entry<String, List<String>> entry : toolAliases.entrySet()) {
                if (entry.getKey() != null && !entry.getKey().isBlank()) {
                    copied.put(entry.getKey(), entry.getValue() == null ? List.of() : List.copyOf(entry.getValue()));
                }
            }
        }
        this.toolAliases = Map.copyOf(copied);
    }

    @Override
    public synchronized void reset() {
        for (McpSession session : sessions.values()) {
            closeQuietly(session);
        }
        sessions.clear();
        cachedTools.clear();
    }

    @Override
    public List<ToolDescriptor> listTools() {
        return listTools(null);
    }

    @Override
    public synchronized List<ToolDescriptor> listTools(Long workspaceId) {
        long key = sessionKey(workspaceId);
        List<ToolDescriptor> current = cachedTools.get(key);
        if (current != null) {
            return current;
        }
        McpSession active = ensureSessionLocked(workspaceId);
        List<ToolDescriptor> mapped = new ArrayList<>();
        for (var tool : active.listTools()) {
            mapped.add(new ToolDescriptor(
                    extensionId + "__" + tool.name(),
                    tool.description(),
                    tool.inputSchemaJson(),
                    tool.readOnly(),
                    tool.destructive(),
                    extensionId,
                    toolAliases.getOrDefault(tool.name(), List.of())));
        }
        List<ToolDescriptor> result = List.copyOf(mapped);
        cachedTools.put(key, result);
        return result;
    }

    @Override
    public ToolResult invoke(String toolName, String argumentsJson) {
        return invokeWithWorkspace(toolName, argumentsJson, null);
    }

    @Override
    public ToolResult invoke(String toolName, String argumentsJson, ToolInvocationContext context) {
        return invokeWithWorkspace(toolName, argumentsJson, context == null ? null : context.workspaceId());
    }

    private ToolResult invokeWithWorkspace(String toolName, String argumentsJson, Long workspaceId) {
        String prefix = extensionId + "__";
        if (!toolName.startsWith(prefix)) {
            throw new IllegalArgumentException("工具不属于当前插件：" + toolName);
        }
        String localName = toolName.substring(prefix.length());
        McpSession active;
        synchronized (this) {
            active = ensureSessionLocked(workspaceId);
        }
        try {
            McpCallResult result = active.callTool(localName, argumentsJson);
            return new ToolResult(null, result.content(), result.error(), result.artifacts());
        } catch (RuntimeException e) {
            resetSession(sessionKey(workspaceId));
            throw e;
        }
    }

    private long sessionKey(Long workspaceId) {
        boolean isolated = configProvider != null && configProvider.workspaceIsolated(extensionId);
        return isolated && workspaceId != null ? workspaceId : 0L;
    }

    private McpSession ensureSessionLocked(Long workspaceId) {
        long key = sessionKey(workspaceId);
        McpSession current = sessions.get(key);
        if (current != null && current.isAlive()) {
            return current;
        }
        closeKey(key);
        McpServerSpec effective = spec;
        if (configProvider != null) {
            Map<String, String> env = new LinkedHashMap<>(spec.env());
            env.putAll(configProvider.configEnv(extensionId, workspaceId));
            effective = new McpServerSpec(spec.extensionId(), spec.command(), spec.args(),
                    spec.cwd(), env, spec.timeoutSeconds());
        }
        McpSession created = host.connect(effective);
        sessions.put(key, created);
        cachedTools.remove(key);
        return created;
    }

    private synchronized void resetSession(long key) {
        closeKey(key);
    }

    private void closeKey(long key) {
        McpSession old = sessions.remove(key);
        cachedTools.remove(key);
        closeQuietly(old);
    }

    private static void closeQuietly(McpSession old) {
        if (old == null) {
            return;
        }
        try {
            old.close();
        } catch (RuntimeException ignored) {
            // 进程可能已退出
        }
    }
}
