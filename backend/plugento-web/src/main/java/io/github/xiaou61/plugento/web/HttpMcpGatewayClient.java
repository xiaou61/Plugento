package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.core.ArtifactRef;
import io.github.xiaou61.plugento.kernel.api.mcp.McpCallResult;
import io.github.xiaou61.plugento.kernel.api.mcp.McpGatewayCallRequest;
import io.github.xiaou61.plugento.kernel.api.mcp.McpGatewayClient;
import io.github.xiaou61.plugento.kernel.api.mcp.McpResourceContent;
import io.github.xiaou61.plugento.kernel.api.mcp.McpToolDefinition;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** 通过内网 HTTP 调用 MCP 网关数据面（/v1/mcp/tools/list 与 /v1/mcp/tools/call）。 */
public class HttpMcpGatewayClient implements McpGatewayClient {

    private final McpGatewayProperties properties;
    private final HttpClient http;

    public HttpMcpGatewayClient(McpGatewayProperties properties) {
        this.properties = properties;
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
        JsonNode root = post("/v1/mcp/tools/list", Map.of("workspaceId", workspaceId, "serverRef", serverRef));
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
        body.put("userToken", request.userToken() == null ? "" : request.userToken());
        try {
            body.put("arguments", Utils.jsonMapper().readTree(request.argumentsJson()));
        } catch (RuntimeException e) {
            body.put("arguments", Utils.jsonMapper().createObjectNode());
        }
        JsonNode root = post("/v1/mcp/tools/call", body);
        List<ArtifactRef> artifacts = new ArrayList<>();
        for (JsonNode node : root.path("artifacts")) {
            String file = node.path("file").asText("");
            if (!file.isBlank()) {
                String name = node.path("name").asText(file);
                artifacts.add(new ArtifactRef(file, name));
            }
        }
        String structuredContent = root.hasNonNull("structuredContent")
                ? Utils.stringify(root.get("structuredContent")) : null;
        return new McpCallResult(
                root.path("content").asText(""),
                root.path("isError").asBoolean(false),
                artifacts,
                structuredContent);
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

    private JsonNode post(String path, Object payload) {
        String token = properties.token();
        if (token.isBlank()) {
            throw new IllegalStateException("MCP 网关 Token 未配置（PLUGENTO_MCP_GATEWAY_TOKEN）");
        }
        HttpRequest request;
        try {
            request = HttpRequest.newBuilder(URI.create(properties.baseUrl() + path))
                    .timeout(Duration.ofSeconds(120))
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .header("Authorization", "Bearer " + token)
                    .POST(HttpRequest.BodyPublishers.ofString(Utils.stringify(payload), StandardCharsets.UTF_8))
                    .build();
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
