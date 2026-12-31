package io.github.xiaou61.plugento.kernel.api.mcp;

import java.util.List;

/**
 * MCP 网关客户端端口：由可选模块（plugento.mcp-gateway.enabled=true）提供 HTTP 实现，
 * 内核与插件提供者只依赖本接口调用网关数据面。
 */
public interface McpGatewayClient {

    List<McpToolDefinition> listTools(String serverRef);

    /** 带 workspace 上下文拉取工具（用于工作区凭据覆盖场景）；默认忽略 workspace 回退两参实现。 */
    default List<McpToolDefinition> listTools(String serverRef, long workspaceId) {
        return listTools(serverRef);
    }

    McpCallResult callTool(McpGatewayCallRequest request);

    /** MCP Tasks 扩展：tasks/get 轮询任务状态（完成后返回归一化结果）。 */
    default McpTaskView getTask(McpTaskRequest request) {
        throw new UnsupportedOperationException("当前 MCP 网关客户端不支持 tasks/get");
    }

    /** MCP Tasks 扩展：tasks/update 回填 inputRequests 的响应。 */
    default void updateTask(McpTaskRequest request) {
        throw new UnsupportedOperationException("当前 MCP 网关客户端不支持 tasks/update");
    }

    /** MCP Tasks 扩展：tasks/cancel 协作式取消任务。 */
    default void cancelTask(McpTaskRequest request) {
        throw new UnsupportedOperationException("当前 MCP 网关客户端不支持 tasks/cancel");
    }

    /** MCP 2026-07-28 server/discover：查询 Server 协议版本、能力与身份。 */
    default McpDiscoverView discover(String serverRef, long workspaceId) {
        throw new UnsupportedOperationException("当前 MCP 网关客户端不支持 server/discover");
    }

    /**
     * 读取 MCP Server 的 ui:// 交互界面资源（MCP Apps，ADR-0101）；默认实现表示当前网关客户端不支持。
     */
    default McpResourceContent readResource(String serverRef, String resourceUri, long workspaceId) {
        throw new UnsupportedOperationException("当前 MCP 网关客户端不支持读取 UI 资源");
    }
}
