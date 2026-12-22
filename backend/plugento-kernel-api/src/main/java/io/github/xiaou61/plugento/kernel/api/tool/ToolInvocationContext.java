package io.github.xiaou61.plugento.kernel.api.tool;

/** 一次工具调用的运行上下文（供网关型工具提供者透传 runId / workspaceId / 用户与 Agent 身份等）。 */
public record ToolInvocationContext(long workspaceId, Long sessionId, long runId, String toolCallId,
        Long userId, String userToken, Long agentProfileId) {

    public ToolInvocationContext(long workspaceId, Long sessionId, long runId, String toolCallId) {
        this(workspaceId, sessionId, runId, toolCallId, null, null, null);
    }

    public ToolInvocationContext(long workspaceId, Long sessionId, long runId, String toolCallId,
            Long userId, String userToken) {
        this(workspaceId, sessionId, runId, toolCallId, userId, userToken, null);
    }
}
