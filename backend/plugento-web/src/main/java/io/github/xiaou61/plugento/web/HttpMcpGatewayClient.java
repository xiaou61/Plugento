package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.core.ArtifactRef;
import io.github.xiaou61.plugento.kernel.api.identity.AgentIdentityApi;
import io.github.xiaou61.plugento.kernel.api.mcp.McpCallResult;
import io.github.xiaou61.plugento.kernel.api.mcp.McpGatewayCallRequest;
import io.github.xiaou61.plugento.kernel.api.mcp.McpGatewayClient;
import io.github.xiaou61.plugento.kernel.api.mcp.McpToolDefinition;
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
 * 通过内网 HTTP 调用 MCP 网关数据面（/v1/mcp/tools/list 与 /v1/mcp/tools/call）。
 * 开启出站签名时（ADR-0104），tools/call 附加 HTTP Message Signatures 与 Agent-Delegation 头；
 * 未开启、无 Agent 身份或签名失败时静默回退到现有 Bearer 认证。
 */
public class HttpMcpGatewayClient implements McpGatewayClient {

    private static final Logger log = LoggerFactory.getLogger(HttpMcpGatewayClient.class);

    private final McpGatewayProperties properties;
    private final AgentIdentityApi agentIdentityApi;
    private final HttpClient http;

    public HttpMcpGatewayClient(McpGatewayProperties properties) {
        this(properties, null);
    }

    public HttpMcpGatewayClient(McpGatewayProperties properties, AgentIdentityApi agentIdentityApi) {
        this.properties = properties;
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
                    node.path("destructive").asBoolean(false)));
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
        body.put("userToken", request.userToken() == null ? "" : request.userToken());
        try {
            body.put("arguments", Utils.jsonMapper().readTree(request.argumentsJson()));
        } catch (RuntimeException e) {
            body.put("arguments", Utils.jsonMapper().createObjectNode());
        }
        JsonNode root = post("/v1/mcp/tools/call", body, request);
        List<ArtifactRef> artifacts = new ArrayList<>();
        for (JsonNode node : root.path("artifacts")) {
            String file = node.path("file").asText("");
            if (!file.isBlank()) {
                String name = node.path("name").asText(file);
                artifacts.add(new ArtifactRef(file, name));
            }
        }
        return new McpCallResult(
                root.path("content").asText(""),
                root.path("isError").asBoolean(false),
                artifacts);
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
