package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.core.ArtifactRef;
import io.github.xiaou61.plugento.kernel.api.job.BackgroundJobApi;
import io.github.xiaou61.plugento.kernel.api.identity.AgentIdentityApi;
import io.github.xiaou61.plugento.kernel.api.mcp.McpCallResult;
import io.github.xiaou61.plugento.kernel.api.mcp.McpDiscoverView;
import io.github.xiaou61.plugento.kernel.api.mcp.McpGatewayCallRequest;
import io.github.xiaou61.plugento.kernel.api.mcp.McpGatewayClient;
import io.github.xiaou61.plugento.kernel.api.mcp.McpTaskRequest;
import io.github.xiaou61.plugento.kernel.api.mcp.McpTaskView;
import io.github.xiaou61.plugento.kernel.api.mcp.McpResourceContent;
import io.github.xiaou61.plugento.kernel.api.mcp.McpToolDefinition;
import io.github.xiaou61.plugento.kernel.api.trace.TraceIds;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;

/**
 * 通过内网 HTTP 调用 MCP 网关数据面（/v1/mcp/tools/list、/v1/mcp/tools/call、Tasks 扩展与 server/discover）。
 * 2026-07-28：callTool 透传 MRTR（inputResponses / requestState）与 W3C Trace Context；返回 task 句柄时登记后台任务中心轮询。
 * 开启出站签名时（ADR-0104），tools/call 附加 HTTP Message Signatures 与 Agent-Delegation 头；
 * 未开启、无 Agent 身份或签名失败时静默回退到现有 Bearer 认证。
 */
public class HttpMcpGatewayClient implements McpGatewayClient {

    private static final Logger log = LoggerFactory.getLogger(HttpMcpGatewayClient.class);

    private final McpGatewayProperties properties;
    private final AgentIdentityApi agentIdentityApi;
    private final HttpClient http;
    private final BackgroundJobApi jobApi;

    public HttpMcpGatewayClient(McpGatewayProperties properties) {
        this(properties, null, null);
    }

    public HttpMcpGatewayClient(McpGatewayProperties properties, BackgroundJobApi jobApi) {
        this(properties, jobApi, null);
    }

    public HttpMcpGatewayClient(McpGatewayProperties properties, AgentIdentityApi agentIdentityApi) {
        this(properties, null, agentIdentityApi);
    }

    public HttpMcpGatewayClient(McpGatewayProperties properties, BackgroundJobApi jobApi,
            AgentIdentityApi agentIdentityApi) {
        this.properties = properties;
        this.jobApi = jobApi;
        this.agentIdentityApi = agentIdentityApi;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
    }

    @Override
    public List<McpToolDefinition> listTools(String serverRef) {
        return listTools(serverRef, 0);
    }

    @Override
    public List<McpToolDefinition> listTools(String serverRef, long workspaceId) {
        JsonNode root = post("/v1/mcp/tools/list", Map.of("workspaceId", workspaceId, "serverRef", serverRef), null);
        List<McpToolDefinition> out = new ArrayList<>();
        for (JsonNode node : root.path("tools")) {
            String name = node.path("name").asText("");
            if (name.isBlank()) {
                continue;
            }
            String schema = node.hasNonNull("inputSchema") ? Utils.stringify(node.get("inputSchema")) : "{}";
            out.add(new McpToolDefinition(
                    name,
                    node.path("description").asText(""),
                    schema,
                    node.path("readOnly").asBoolean(false),
                    node.path("destructive").asBoolean(false),
                    node.hasNonNull("uiResourceUri") ? node.path("uiResourceUri").asText(null) : null));
        }
        return out;
    }

    @Override
    public McpCallResult callTool(McpGatewayCallRequest request) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("workspaceId", request.workspaceId());
        body.put("sessionId", request.sessionId() == null ? "" : String.valueOf(request.sessionId()));
        body.put("runId", String.valueOf(request.runId()));
        body.put("toolCallId", request.toolCallId());
        body.put("serverRef", request.serverRef());
        body.put("tool", request.tool());
        body.put("userId", request.userId() == null ? 0 : request.userId());
        body.put("userToken", request.userToken());
        try {
            body.put("arguments", Utils.jsonMapper().readTree(request.argumentsJson()));
        } catch (RuntimeException e) {
            body.put("arguments", Utils.jsonMapper().createObjectNode());
        }
        putIfNotBlank(body, "inputResponses", parseTreeOrNull(request.inputResponsesJson()));
        putIfNotBlank(body, "requestState", request.requestState());
        putTrace(body, request.runId(), request.traceparent(), request.tracestate(), request.baggage());
        JsonNode root = post("/v1/mcp/tools/call", body, request);
        List<ArtifactRef> artifacts = new ArrayList<>();
        for (JsonNode node : root.path("artifacts")) {
            String file = node.path("file").asText("");
            if (!file.isBlank()) {
                String name = node.path("name").asText(file);
                artifacts.add(new ArtifactRef(file, name));
            }
        }
        String resultType = root.path("resultType").asText(McpCallResult.RESULT_TYPE_COMPLETE);
        String taskJson = root.hasNonNull("task") ? Utils.stringify(root.get("task")) : "";
        if (McpCallResult.RESULT_TYPE_TASK.equals(resultType) && !taskJson.isBlank()) {
            enqueueTaskPolling(request, taskJson);
        }
        String structuredContent = root.hasNonNull("structuredContent")
                ? Utils.stringify(root.get("structuredContent")) : null;
        return new McpCallResult(
                root.path("content").asText(""),
                root.path("isError").asBoolean(false),
                artifacts,
                resultType,
                root.hasNonNull("inputRequests") ? Utils.stringify(root.get("inputRequests")) : "",
                root.path("requestState").asText(""),
                taskJson,
                structuredContent);
    }

    @Override
    public McpTaskView getTask(McpTaskRequest request) {
        Map<String, Object> body = taskBody(request);
        JsonNode root = post("/v1/mcp/tasks/get", body);
        JsonNode error = root.get("error");
        String errorMessage = "";
        boolean errorFlag = false;
        if (error != null && !error.isNull()) {
            errorFlag = true;
            errorMessage = error.isString() ? error.asText() : Utils.stringify(error);
        }
        return new McpTaskView(
                root.path("taskId").asText(request.taskId()),
                root.path("status").asText(""),
                root.path("statusMessage").asText(""),
                root.hasNonNull("inputRequests") ? Utils.stringify(root.get("inputRequests")) : "",
                root.hasNonNull("result") ? Utils.stringify(root.get("result")) : "",
                root.path("content").asText(""),
                root.hasNonNull("structuredContent") ? Utils.stringify(root.get("structuredContent")) : "",
                errorFlag || root.path("isError").asBoolean(false),
                errorMessage);
    }

    @Override
    public void updateTask(McpTaskRequest request) {
        Map<String, Object> body = taskBody(request);
        JsonNode inputResponses = parseTreeOrNull(request.inputResponsesJson());
        body.put("inputResponses", inputResponses == null ? Utils.jsonMapper().createObjectNode() : inputResponses);
        post("/v1/mcp/tasks/update", body);
    }

    @Override
    public void cancelTask(McpTaskRequest request) {
        post("/v1/mcp/tasks/cancel", taskBody(request));
    }

    @Override
    public McpDiscoverView discover(String serverRef, long workspaceId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("workspaceId", workspaceId);
        body.put("serverRef", serverRef);
        JsonNode root = post("/v1/mcp/server/discover", body);
        List<String> versions = new ArrayList<>();
        for (JsonNode node : root.path("supportedVersions")) {
            if (node.isString()) {
                versions.add(node.asText());
            }
        }
        return new McpDiscoverView(
                root.path("serverRef").asText(serverRef),
                root.path("protocolVersion").asText(""),
                versions,
                root.hasNonNull("capabilities") ? Utils.stringify(root.get("capabilities")) : "",
                root.hasNonNull("serverInfo") ? Utils.stringify(root.get("serverInfo")) : "",
                root.path("instructions").asText(""));
    }

    private Map<String, Object> taskBody(McpTaskRequest request) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("workspaceId", request.workspaceId());
        body.put("serverRef", request.serverRef());
        body.put("taskId", request.taskId());
        body.put("runId", String.valueOf(request.runId()));
        body.put("userId", request.userId() == null ? 0 : request.userId());
        body.put("userToken", request.userToken());
        putTrace(body, request.runId(), request.traceparent(), "", "");
        return body;
    }

    private void enqueueTaskPolling(McpGatewayCallRequest request, String taskJson) {
        if (jobApi == null || request.workspaceId() <= 0) {
            return;
        }
        try {
            JsonNode task = Utils.jsonMapper().readTree(taskJson);
            String taskId = task.path("taskId").asText("");
            if (taskId.isBlank()) {
                return;
            }
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("serverRef", request.serverRef());
            payload.put("taskId", taskId);
            payload.put("tool", request.tool());
            payload.put("runId", request.runId());
            payload.put("toolCallId", request.toolCallId());
            payload.put("userId", request.userId() == null ? 0 : request.userId());
            jobApi.enqueue(request.workspaceId(), new BackgroundJobApi.JobInput(
                    McpTaskPollHandler.JOB_TYPE,
                    "MCP 任务轮询：" + request.tool() + "（" + taskId + "）",
                    "mcp-task:" + request.serverRef() + ":" + taskId,
                    Utils.stringify(payload),
                    30,
                    null));
        } catch (RuntimeException e) {
            log.warn("登记 MCP 任务轮询后台任务失败：{}", e.getMessage());
        }
    }

    private static JsonNode parseTreeOrNull(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return Utils.jsonMapper().readTree(json);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static void putIfNotBlank(Map<String, Object> body, String key, Object value) {
        if (value instanceof String text) {
            if (!text.isBlank()) {
                body.put(key, text);
            }
            return;
        }
        if (value != null) {
            body.put(key, value);
        }
    }

    /** W3C Trace Context 透传：显式 traceparent 优先，否则按 Run 的确定性 traceId 生成新 span。 */
    private static void putTrace(Map<String, Object> body, long runId, String traceparent, String tracestate, String baggage) {
        String trace = traceparent == null || traceparent.isBlank() ? derivedTraceparent(runId) : traceparent;
        if (!trace.isBlank()) {
            body.put("traceparent", trace);
        }
        if (tracestate != null && !tracestate.isBlank()) {
            body.put("tracestate", tracestate);
        }
        if (baggage != null && !baggage.isBlank()) {
            body.put("baggage", baggage);
        }
    }

    private static String derivedTraceparent(long runId) {
        if (runId <= 0) {
            return "";
        }
        return "00-" + TraceIds.traceId(runId) + "-" + TraceIds.spanId() + "-01";

    }

    @Override
    public McpResourceContent readResource(String serverRef, String resourceUri, long workspaceId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("workspaceId", workspaceId);
        body.put("serverRef", serverRef);
        body.put("uri", resourceUri);
        JsonNode root = post("/v1/mcp/resources/read", body);
        return new McpResourceContent(
                root.path("uri").asText(resourceUri),
                root.path("mimeType").asText(""),
                root.path("text").asText(""));
    }

    /** 委托链（人 → 会话 → Agent → 工具）编码为无填充 base64url JSON，随签名一起覆盖。 */
    private static String delegationHeader(McpGatewayCallRequest request) {
        Map<String, Object> chain = new LinkedHashMap<>();
        chain.put("human", Map.of("userId", request.userId() == null ? 0L : request.userId()));
        chain.put("session", Map.of("sessionId", request.sessionId() == null ? 0L : request.sessionId()));
        chain.put("agent", Map.of("agentProfileId", request.agentProfileId()));
        chain.put("tool", Map.of("serverRef", request.serverRef() == null ? "" : request.serverRef(),
                "name", request.tool() == null ? "" : request.tool()));
        chain.put("runId", request.runId());
        chain.put("toolCallId", request.toolCallId());
        chain.put("issuedAt", java.time.Instant.now().toString());
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(Utils.stringify(chain).getBytes(StandardCharsets.UTF_8));
    }

    private JsonNode post(String path, Object payload) {
        return post(path, payload, null);
    }

    private JsonNode post(String path, Object payload, McpGatewayCallRequest callContext) {
        String token = properties.token();
        if (token.isBlank()) {
            throw new IllegalStateException("MCP 网关 Token 未配置（PLUGENTO_MCP_GATEWAY_TOKEN）");
        }
        String url = properties.baseUrl() + path;
        byte[] bodyBytes = Utils.stringify(payload).getBytes(StandardCharsets.UTF_8);
        Map<String, String> signedHeaders = null;
        boolean hasAgentContext = callContext != null && callContext.agentProfileId() != null
                && callContext.agentProfileId() > 0;
        if (agentIdentityApi != null && hasAgentContext) {
            try {
                Map<String, String> covered = new LinkedHashMap<>();
                covered.put("content-type", "application/json");
                covered.put("agent-delegation", delegationHeader(callContext));
                AgentIdentityApi.OutboundSignature signature = agentIdentityApi.signOutbound(
                        callContext.workspaceId(), callContext.agentProfileId(), "POST", url, bodyBytes, covered);
                if (signature != null) {
                    signedHeaders = signature.headers();
                } else {
                    log.debug("MCP 网关出站请求未签名（agent={}），回退现有 Bearer 认证",
                            callContext.agentProfileId());
                }
            } catch (RuntimeException e) {
                log.warn("MCP 网关出站签名失败，回退现有认证：{}", Utils.errorMessage(e, 200));
            }
        }
        HttpRequest request;
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(120))
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .header("Authorization", "Bearer " + token)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(bodyBytes));
            if (signedHeaders != null) {
                for (Map.Entry<String, String> entry : signedHeaders.entrySet()) {
                    if (entry.getKey() == null || entry.getValue() == null
                            || "content-type".equalsIgnoreCase(entry.getKey())) {
                        continue;
                    }
                    builder.header(entry.getKey(), entry.getValue());
                }
            }
            request = builder.build();
        } catch (RuntimeException e) {
            throw new IllegalStateException("MCP 网关请求构造失败：" + e.getMessage(), e);
        }
        try {
            HttpResponse<byte[]> response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
            String body = response.body() == null ? "" : new String(response.body(), StandardCharsets.UTF_8);
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                String message = body;
                try {
                    JsonNode error = Utils.jsonMapper().readTree(body);
                    if (error != null && error.hasNonNull("error")) {
                        message = error.get("error").asText();
                    }
                } catch (RuntimeException ignored) {
                    // 保留原始响应文本
                }
                throw new IllegalStateException("MCP 网关返回 HTTP " + response.statusCode() + "：" + message);
            }
            JsonNode root = Utils.jsonMapper().readTree(body);
            return root == null ? Utils.jsonMapper().createObjectNode() : root;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("MCP 网关请求被中断");
        } catch (IOException e) {
            throw new IllegalStateException("MCP 网关暂不可用：" + e.getMessage(), e);
        }
    }
}
