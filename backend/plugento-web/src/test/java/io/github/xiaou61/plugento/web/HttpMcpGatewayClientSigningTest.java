package io.github.xiaou61.plugento.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.sun.net.httpserver.HttpServer;
import io.github.xiaou61.plugento.kernel.api.identity.AgentIdentityApi;
import io.github.xiaou61.plugento.kernel.api.mcp.McpCallResult;
import io.github.xiaou61.plugento.kernel.api.mcp.McpGatewayCallRequest;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** MCP 网关出站请求签名与回退现有认证（ADR-0104）。 */
class HttpMcpGatewayClientSigningTest {

    private HttpServer server;
    private final AtomicReference<Map<String, String>> capturedHeaders = new AtomicReference<>();
    private final AgentIdentityApi identityApi = mock(AgentIdentityApi.class);

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/mcp/tools/call", exchange -> {
            Map<String, String> headers = new java.util.HashMap<>();
            exchange.getRequestHeaders().forEach((key, values) -> {
                if (values != null && !values.isEmpty()) {
                    headers.put(key.toLowerCase(), values.get(0));
                }
            });
            capturedHeaders.set(headers);
            exchange.getRequestBody().readAllBytes();
            byte[] body = "{\"content\":\"ok\",\"isError\":false,\"artifacts\":[]}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    private McpGatewayProperties properties() {
        return new McpGatewayProperties(true, "http://127.0.0.1:" + server.getAddress().getPort(), "gw-token");
    }

    private static McpGatewayCallRequest call(Long agentProfileId) {
        return new McpGatewayCallRequest("srv", "write", "{\"a\":1}", 1L, 2L, 3L, "call-1", 7L, "",
                agentProfileId);
    }

    @Test
    @DisplayName("开启出站签名：附加 Content-Digest / Signature(-Input) / Agent-Identity / Agent-Delegation，并保留 Bearer")
    void signedOutboundRequestCarriesSignatureHeaders() {
        when(identityApi.signOutbound(eq(1L), eq(11L), eq("POST"), any(), any(), any())).thenReturn(
                new AgentIdentityApi.OutboundSignature("agk_test", Map.of(
                        "Content-Digest", "sha-256=:abc:",
                        "Signature-Input", "sig1=(\"@method\" \"@target-uri\" \"content-digest\");keyid=\"agk_test\"",
                        "Signature", "sig1=:c2ln:",
                        "Agent-Identity", "agk_test",
                        "agent-delegation", "eyJodW1hbiI6e319",
                        "content-type", "application/json")));
        HttpMcpGatewayClient client = new HttpMcpGatewayClient(properties(), identityApi);

        McpCallResult result = client.callTool(call(11L));
        assertThat(result.error()).isFalse();
        assertThat(result.content()).isEqualTo("ok");
        Map<String, String> headers = capturedHeaders.get();
        assertThat(headers).containsEntry("authorization", "Bearer gw-token")
                .containsEntry("content-digest", "sha-256=:abc:")
                .containsEntry("signature-input",
                        "sig1=(\"@method\" \"@target-uri\" \"content-digest\");keyid=\"agk_test\"")
                .containsEntry("signature", "sig1=:c2ln:")
                .containsEntry("agent-identity", "agk_test")
                .containsEntry("agent-delegation", "eyJodW1hbiI6e319");

        ArgumentCaptor<Map<String, String>> covered = ArgumentCaptor.forClass(Map.class);
        verify(identityApi).signOutbound(eq(1L), eq(11L), eq("POST"), any(), any(), covered.capture());
        assertThat(covered.getValue()).containsEntry("content-type", "application/json")
                .containsKey("agent-delegation");
    }

    @Test
    @DisplayName("签名失败/未返回签名：自动回退现有 Bearer 认证，不附加未签名的委托链头")
    void fallsBackToExistingBearerWhenSigningUnavailable() {
        when(identityApi.signOutbound(anyLong(), anyLong(), any(), any(), any(), any())).thenReturn(null);
        HttpMcpGatewayClient client = new HttpMcpGatewayClient(properties(), identityApi);
        assertThat(client.callTool(call(11L)).error()).isFalse();
        Map<String, String> headers = capturedHeaders.get();
        assertThat(headers).containsEntry("authorization", "Bearer gw-token")
                .doesNotContainKeys("signature", "signature-input", "content-digest", "agent-identity",
                        "agent-delegation");

        when(identityApi.signOutbound(anyLong(), anyLong(), any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("boom"));
        capturedHeaders.set(null);
        assertThat(client.callTool(call(11L)).error()).isFalse();
        assertThat(capturedHeaders.get()).containsEntry("authorization", "Bearer gw-token")
                .doesNotContainKey("signature");
    }

    @Test
    @DisplayName("无 Agent 上下文（未绑定 Agent）不触发出站签名")
    void noAgentContextSkipsSigning() {
        HttpMcpGatewayClient client = new HttpMcpGatewayClient(properties(), identityApi);
        assertThat(client.callTool(call(null)).error()).isFalse();
        verify(identityApi, never()).signOutbound(anyLong(), any(), any(), any(), any(), any());
        assertThat(capturedHeaders.get()).containsEntry("authorization", "Bearer gw-token")
                .doesNotContainKeys("signature", "agent-delegation");
    }
}
