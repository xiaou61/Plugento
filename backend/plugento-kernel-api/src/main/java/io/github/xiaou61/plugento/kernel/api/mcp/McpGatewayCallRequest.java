package io.github.xiaou61.plugento.kernel.api.mcp;

/**
 * 一次经 MCP 网关执行的 tools/call 所需上下文。
 * agentProfileId 用于 Agent 身份出站签名与委托链（ADR-0104）；
 * inputResponsesJson / requestState 用于 MRTR（input_required 后重试原工具）；trace* 为 W3C Trace Context 透传（空则由网关客户端按 runId 派生 traceparent）。
 */
public record McpGatewayCallRequest(
        String serverRef,
        String tool,
        String argumentsJson,
        long workspaceId,
        Long sessionId,
        long runId,
        String toolCallId,
        Long userId,
        String userToken,
        Long agentProfileId,
        String inputResponsesJson,
        String requestState,
        String traceparent,
        String tracestate,
        String baggage) {

    public McpGatewayCallRequest(String serverRef, String tool, String argumentsJson, long workspaceId,
            Long sessionId, long runId, String toolCallId) {
        this(serverRef, tool, argumentsJson, workspaceId, sessionId, runId, toolCallId, null, null, null,
                null, null, null, null, null);
    }

    public McpGatewayCallRequest(String serverRef, String tool, String argumentsJson, long workspaceId,
            Long sessionId, long runId, String toolCallId, Long userId, String userToken) {
        this(serverRef, tool, argumentsJson, workspaceId, sessionId, runId, toolCallId, userId, userToken, null,
                null, null, null, null, null);
    }

    public McpGatewayCallRequest(String serverRef, String tool, String argumentsJson, long workspaceId,
            Long sessionId, long runId, String toolCallId, Long userId, String userToken, Long agentProfileId) {
        this(serverRef, tool, argumentsJson, workspaceId, sessionId, runId, toolCallId, userId, userToken,
                agentProfileId, null, null, null, null, null);
    }

    public McpGatewayCallRequest(String serverRef, String tool, String argumentsJson, long workspaceId,
            Long sessionId, long runId, String toolCallId, Long userId, String userToken,
            String inputResponsesJson, String requestState, String traceparent, String tracestate, String baggage) {
        this(serverRef, tool, argumentsJson, workspaceId, sessionId, runId, toolCallId, userId, userToken, null,
                inputResponsesJson, requestState, traceparent, tracestate, baggage);
    }

    public McpGatewayCallRequest {
        argumentsJson = argumentsJson == null || argumentsJson.isBlank() ? "{}" : argumentsJson;
        toolCallId = toolCallId == null ? "" : toolCallId;
        userToken = userToken == null ? "" : userToken;
        inputResponsesJson = inputResponsesJson == null ? "" : inputResponsesJson;
        requestState = requestState == null ? "" : requestState;
        traceparent = traceparent == null ? "" : traceparent;
        tracestate = tracestate == null ? "" : tracestate;
        baggage = baggage == null ? "" : baggage;
    }
}
