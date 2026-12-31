package io.github.xiaou61.plugento.kernel.api.mcp;

/** MCP Tasks 扩展（io.modelcontextprotocol/tasks）tasks/get、tasks/update、tasks/cancel 的请求参数。 */
public record McpTaskRequest(
        String serverRef,
        String taskId,
        String inputResponsesJson,
        long workspaceId,
        long runId,
        Long userId,
        String userToken,
        String traceparent) {

    public McpTaskRequest(String serverRef, String taskId, long workspaceId, long runId) {
        this(serverRef, taskId, null, workspaceId, runId, null, null, null);
    }

    public McpTaskRequest {
        inputResponsesJson = inputResponsesJson == null ? "" : inputResponsesJson;
        userToken = userToken == null ? "" : userToken;
        traceparent = traceparent == null ? "" : traceparent;
    }
}
