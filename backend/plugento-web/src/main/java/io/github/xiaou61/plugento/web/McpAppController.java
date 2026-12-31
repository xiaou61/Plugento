package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.mcp.McpAppApi;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * MCP App 交互界面的宿主桥接接口（ADR-0101）：iframe 内的 JSON-RPC 桥经宿主转发到这些接口——
 * tools/list 列出同 Server 工具、tool-call 经 ToolGateway（确认策略/护栏/审计）执行、
 * context 保存 updateModelContext 上报（后续 Run 注入系统提示词）。全部按会话成员鉴权。
 */
@RestController
@RequestMapping("/api/v1/widgets/{widgetId}/mcp-app")
public class McpAppController {

    public record ToolCallRequest(String name, Object arguments, Boolean confirmed) {}

    public record ContextUpdateRequest(Object content, Object structuredContent) {}

    private final McpAppApi mcpAppApi;

    public McpAppController(McpAppApi mcpAppApi) {
        this.mcpAppApi = mcpAppApi;
    }

    @GetMapping("/tools")
    public List<McpAppApi.UiToolView> tools(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long widgetId) {
        return mcpAppApi.listWidgetTools(user.workspaceId(), user.userId(), widgetId);
    }

    @AuditAction(action = "mcp-app.tool.call", description = "MCP App 界面发起工具调用", targetType = "widget")
    @PostMapping("/tool-call")
    public McpAppApi.UiToolCallResult callTool(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long widgetId,
            @RequestBody(required = false) ToolCallRequest request) {
        String name = request == null ? null : request.name();
        String argumentsJson = request == null || request.arguments() == null ? "{}" : Utils.stringify(request.arguments());
        boolean confirmed = request != null && Boolean.TRUE.equals(request.confirmed());
        return mcpAppApi.callWidgetTool(user.workspaceId(), user.userId(), widgetId, name, argumentsJson, confirmed);
    }

    @AuditAction(action = "mcp-app.context.update", description = "更新 MCP App 模型上下文", targetType = "widget")
    @PostMapping("/context")
    public void updateContext(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long widgetId,
            @RequestBody(required = false) ContextUpdateRequest request) {
        String contentJson = request == null || request.content() == null ? null : Utils.stringify(request.content());
        String structuredJson = request == null || request.structuredContent() == null
                ? null : Utils.stringify(request.structuredContent());
        mcpAppApi.updateWidgetContext(user.workspaceId(), user.userId(), widgetId, contentJson, structuredJson);
    }
}
