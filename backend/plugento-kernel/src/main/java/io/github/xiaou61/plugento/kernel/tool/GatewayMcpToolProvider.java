package io.github.xiaou61.plugento.kernel.tool;

import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.core.ToolDescriptor;
import io.github.xiaou61.plugento.kernel.api.core.ToolResult;
import io.github.xiaou61.plugento.kernel.api.mcp.McpCallResult;
import io.github.xiaou61.plugento.kernel.api.mcp.McpGatewayCallRequest;
import io.github.xiaou61.plugento.kernel.api.mcp.McpGatewayClient;
import io.github.xiaou61.plugento.kernel.api.mcp.McpToolDefinition;
import io.github.xiaou61.plugento.kernel.api.tool.ToolInvocationContext;
import io.github.xiaou61.plugento.kernel.api.tool.ToolProvider;
import io.github.xiaou61.plugento.kernel.application.McpAppService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 把网关登记的 MCP Server 包装成 ToolProvider：工具名加 {@code {extensionId}__} 前缀，
 * 按插件清单 mcp.tools 白名单过滤，调用经 McpGatewayClient 透传到网关数据面。
 * 2026-07-28：input_required（MRTR）与 task（Tasks 扩展）结果转为可读的工具结果，由后续确认/后台任务中心承接。
 * ADR-0101：工具声明 {@code _meta.ui.resourceUri} 且调用成功时，把 ui:// 资源快照成 MCP App 交互产物。
 */
public class GatewayMcpToolProvider implements ToolProvider {

    private static final Logger log = LoggerFactory.getLogger(GatewayMcpToolProvider.class);

    private final McpGatewayClient gatewayClient;
    private final String extensionId;
    private final String serverRef;
    private final Set<String> allowedTools;
    private final Map<String, List<String>> toolAliases;
    private final McpAppService mcpAppService;
    private volatile List<ToolDescriptor> cachedTools;
    private volatile Map<String, String> uiResourceUris = Map.of();

    public GatewayMcpToolProvider(McpGatewayClient gatewayClient, String extensionId, String serverRef,
            List<String> tools) {
        this(gatewayClient, extensionId, serverRef, tools, Map.of(), null);
    }

    public GatewayMcpToolProvider(McpGatewayClient gatewayClient, String extensionId, String serverRef,
            List<String> tools, Map<String, List<String>> toolAliases) {
        this(gatewayClient, extensionId, serverRef, tools, toolAliases, null);
    }

    public GatewayMcpToolProvider(McpGatewayClient gatewayClient, String extensionId, String serverRef,
            List<String> tools, Map<String, List<String>> toolAliases, McpAppService mcpAppService) {
        this.gatewayClient = gatewayClient;
        this.extensionId = extensionId;
        this.serverRef = serverRef;
        this.allowedTools = tools == null ? Set.of() : Set.copyOf(tools);
        Map<String, List<String>> copied = new LinkedHashMap<>();
        if (toolAliases != null) {
            for (Map.Entry<String, List<String>> entry : toolAliases.entrySet()) {
                if (entry.getKey() != null && !entry.getKey().isBlank()) {
                    copied.put(entry.getKey(), entry.getValue() == null ? List.of() : List.copyOf(entry.getValue()));
                }
            }
        }
        this.toolAliases = Map.copyOf(copied);
        this.mcpAppService = mcpAppService;
    }

    @Override
    public synchronized void reset() {
        cachedTools = null;
        uiResourceUris = Map.of();
    }

    @Override
    public List<ToolDescriptor> listTools() {
        List<ToolDescriptor> current = cachedTools;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            if (cachedTools != null) {
                return cachedTools;
            }
            List<McpToolDefinition> remoteTools = gatewayClient.listTools(serverRef);
            List<ToolDescriptor> mapped = new ArrayList<>();
            Map<String, String> uiUris = new LinkedHashMap<>();
            for (McpToolDefinition tool : remoteTools) {
                if (!allowedTools.isEmpty() && !allowedTools.contains(tool.name())) {
                    continue;
                }
                if (tool.uiResourceUri() != null) {
                    uiUris.put(tool.name(), tool.uiResourceUri());
                }
                mapped.add(new ToolDescriptor(
                        extensionId + "__" + tool.name(),
                        tool.description(),
                        tool.inputSchemaJson(),
                        tool.readOnly(),
                        tool.destructive(),
                        extensionId,
                        toolAliases.getOrDefault(tool.name(), List.of())));
            }
            uiResourceUris = Map.copyOf(uiUris);
            cachedTools = List.copyOf(mapped);
            return cachedTools;
        }
    }

    @Override
    public ToolResult invoke(String toolName, String argumentsJson) {
        return invoke(toolName, argumentsJson, null);
    }

    @Override
    public ToolResult invoke(String toolName, String argumentsJson, ToolInvocationContext context) {
        String prefix = extensionId + "__";
        if (toolName == null || !toolName.startsWith(prefix)) {
            throw new IllegalArgumentException("工具不属于当前插件：" + toolName);
        }
        String localName = toolName.substring(prefix.length());
        if (!allowedTools.isEmpty() && !allowedTools.contains(localName)) {
            throw new IllegalArgumentException("工具不在插件 mcp.tools 白名单内：" + toolName);
        }
        McpGatewayCallRequest request = new McpGatewayCallRequest(
                serverRef,
                localName,
                argumentsJson,
                context == null ? 0L : context.workspaceId(),
                context == null ? null : context.sessionId(),
                context == null ? 0L : context.runId(),
                context == null ? "" : context.toolCallId(),
                context == null ? null : context.userId(),
                context == null ? null : context.userToken(),
                context == null ? null : context.agentProfileId());
        McpCallResult result = gatewayClient.callTool(request);
        if (result.inputRequired()) {
            return new ToolResult(null, describeInputRequired(localName, result.inputRequestsJson()), false, List.of());
        }
        if (result.task()) {
            return new ToolResult(null, describeTask(localName, result.taskJson()), false, List.of());
        }
        renderMcpAppIfDeclared(localName, context, result);
        return new ToolResult(null, result.content(), result.error(), result.artifacts());
    }

    /**
     * 把 MRTR InputRequiredResult 的 inputRequests 转成面向模型的确认/澄清说明：
     * elicitation/create → 工作台确认或澄清表单文字；sampling/createMessage → 模型网关采样请求摘要。
     */
    private String describeInputRequired(String localName, String inputRequestsJson) {
        StringBuilder summary = new StringBuilder();
        try {
            JsonNode root = Utils.jsonMapper().readTree(inputRequestsJson);
            if (root != null && root.isObject()) {
                for (Map.Entry<String, JsonNode> entry : root.properties()) {
                    JsonNode request = entry.getValue();
                    String method = request.path("method").asText("");
                    JsonNode params = request.path("params");
                    if (summary.length() > 0) {
                        summary.append("；");
                    }
                    if ("elicitation/create".equals(method)) {
                        String message = params.path("message").asText("请确认或补充信息");
                        summary.append("用户确认/澄清[").append(entry.getKey()).append("]：").append(message);
                    } else if ("sampling/createMessage".equals(method)) {
                        String prompt = "";
                        JsonNode messages = params.path("messages");
                        if (messages.isArray() && messages.size() > 0) {
                            prompt = messages.get(0).path("content").path("text").asText("");
                        }
                        summary.append("模型采样[").append(entry.getKey()).append("]：")
                                .append(prompt.isBlank() ? "上游请求一次模型补全" : Utils.truncate(prompt, 120));
                    } else {
                        summary.append("上游请求[").append(entry.getKey()).append("](").append(method).append(")");
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // 输入请求不是合法 JSON 时保留原始片段
        }
        if (summary.length() == 0) {
            summary.append(Utils.truncate(inputRequestsJson == null ? "" : inputRequestsJson, 300));
        }
        return "工具 " + localName + " 需要用户确认或补充信息（MCP MRTR input_required），请先向用户确认后重试：" + summary;
    }

    private String describeTask(String localName, String taskJson) {
        String taskId = "";
        String status = "";
        try {
            JsonNode task = Utils.jsonMapper().readTree(taskJson);
            if (task != null) {
                taskId = task.path("taskId").asText("");
                status = task.path("status").asText("");
            }
        } catch (RuntimeException ignored) {
            // 非预期任务 JSON 时降级为原始片段
        }
        if (taskId.isBlank()) {
            return "工具 " + localName + " 已转为后台任务（MCP Tasks 扩展）：" + Utils.truncate(taskJson, 300);
        }
        return "工具 " + localName + " 已转为后台任务（MCP Tasks 扩展）：taskId=" + taskId
                + (status.isBlank() ? "" : "，状态=" + status) + "；已登记到后台任务中心轮询 tasks/get。";
    }

    private void renderMcpAppIfDeclared(String localName, ToolInvocationContext context, McpCallResult result) {
        if (mcpAppService == null || result == null || result.error() || context == null
                || context.sessionId() == null) {
            return;
        }
        String resourceUri = uiResourceUris.get(localName);
        if (resourceUri == null) {
            if (cachedTools == null) {
                try {
                    listTools();
                } catch (RuntimeException ignored) {
                    // 列表刷新失败时按无 UI 资源处理
                }
                resourceUri = uiResourceUris.get(localName);
            }
            if (resourceUri == null) {
                return;
            }
        }
        try {
            mcpAppService.createWidgetFromToolCall(extensionId, serverRef, resourceUri, localName,
                    context.toolCallId(), context.workspaceId(), context.sessionId(), context.runId(),
                    context.userId(), result.content(), result.structuredContentJson(), result.error());
        } catch (RuntimeException e) {
            log.warn("MCP App 交互产物生成失败（tool={}）：{}", localName, e.getMessage());
        }
    }
}
