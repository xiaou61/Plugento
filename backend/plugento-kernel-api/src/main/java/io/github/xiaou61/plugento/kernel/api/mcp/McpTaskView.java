package io.github.xiaou61.plugento.kernel.api.mcp;

/**
 * MCP Tasks 扩展 tasks/get 的归一化任务状态：status 为 working / input_required / completed / failed / cancelled；
 * 完成后 content 与 structuredContentJson 为原始 tools/call 结果的归一化内容。
 */
public record McpTaskView(
        String taskId,
        String status,
        String statusMessage,
        String inputRequestsJson,
        String resultJson,
        String content,
        String structuredContentJson,
        boolean error,
        String errorMessage) {

    public McpTaskView {
        taskId = taskId == null ? "" : taskId;
        status = status == null ? "" : status;
        statusMessage = statusMessage == null ? "" : statusMessage;
        inputRequestsJson = inputRequestsJson == null ? "" : inputRequestsJson;
        resultJson = resultJson == null ? "" : resultJson;
        content = content == null ? "" : content;
        structuredContentJson = structuredContentJson == null ? "" : structuredContentJson;
        errorMessage = errorMessage == null ? "" : errorMessage;
    }

    public boolean terminal() {
        return "completed".equals(status) || "failed".equals(status) || "cancelled".equals(status);
    }

    public boolean inputRequired() {
        return "input_required".equals(status);
    }
}
