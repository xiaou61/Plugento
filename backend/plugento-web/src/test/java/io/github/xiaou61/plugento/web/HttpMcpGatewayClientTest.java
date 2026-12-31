package io.github.xiaou61.plugento.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.job.BackgroundJobApi;
import io.github.xiaou61.plugento.kernel.api.mcp.McpCallResult;
import io.github.xiaou61.plugento.kernel.api.mcp.McpDiscoverView;
import io.github.xiaou61.plugento.kernel.api.mcp.McpGatewayCallRequest;
import io.github.xiaou61.plugento.kernel.api.mcp.McpTaskRequest;
import io.github.xiaou61.plugento.kernel.api.mcp.McpTaskView;
import io.github.xiaou61.plugento.kernel.api.trace.TraceIds;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class HttpMcpGatewayClientTest {

    private static final class RecordingJobApi implements BackgroundJobApi {
        final List<JobInput> inputs = new ArrayList<>();
        long workspaceId;

        @Override
        public PageResult<JobView> list(long ws, String source, String status, PageQuery query) {
            throw new UnsupportedOperationException();
        }

        @Override
        public JobSummary summary(long ws) {
            throw new UnsupportedOperationException();
        }

        @Override
        public JobView get(long ws, String key) {
            throw new UnsupportedOperationException();
        }

        @Override
        public JobView retry(long ws, long actorId, String key) {
            throw new UnsupportedOperationException();
        }

        @Override
        public JobView enqueue(long ws, JobInput input) {
            workspaceId = ws;
            inputs.add(input);
            return null;
        }
    }

    private HttpServer server;
    private final AtomicReference<String> lastPath = new AtomicReference<>();
    private final AtomicReference<String> lastBody = new AtomicReference<>();
    private final AtomicReference<String> nextResponse = new AtomicReference<>("{}");
    private RecordingJobApi jobApi;
    private HttpMcpGatewayClient client;

    @BeforeEach
    void setUp() throws IOException {
        jobApi = new RecordingJobApi();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            lastPath.set(exchange.getRequestURI().getPath());
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] payload = nextResponse.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, payload.length);
            exchange.getResponseBody().write(payload);
            exchange.close();
        });
        server.start();
        McpGatewayProperties properties = new McpGatewayProperties(true,
                "http://127.0.0.1:" + server.getAddress().getPort(), "svc-token");
        client = new HttpMcpGatewayClient(properties, jobApi);
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private JsonNode lastRequestBody() {
        return Utils.jsonMapper().readTree(lastBody.get());
    }

    @Test
    @DisplayName("callTool：透传 MRTR inputResponses/requestState 与派生 traceparent，并解析 input_required/task 结果")
    void callToolMrtrTraceAndTask() {
        nextResponse.set("""
                {"resultType":"input_required","inputRequests":{"confirm":{"method":"elicitation/create",
                "params":{"message":"确认执行？"}}},"requestState":"st-1","content":"","artifacts":[],"isError":false}
                """);
        McpGatewayCallRequest first = new McpGatewayCallRequest("srv", "delete", "{\"id\":1}", 7, 8L, 42L, "call-1", 9L, "tok");
        McpCallResult firstResult = client.callTool(first);
        assertThat(lastPath.get()).isEqualTo("/v1/mcp/tools/call");
        assertThat(firstResult.inputRequired()).isTrue();
        assertThat(firstResult.requestState()).isEqualTo("st-1");
        assertThat(firstResult.inputRequestsJson()).contains("elicitation/create");
        JsonNode firstBody = lastRequestBody();
        assertThat(firstBody.path("workspaceId").asLong()).isEqualTo(7);
        assertThat(firstBody.path("sessionId").asText()).isEqualTo("8");
        assertThat(firstBody.path("runId").asText()).isEqualTo("42");
        assertThat(firstBody.path("userToken").asText()).isEqualTo("tok");
        String traceparent = firstBody.path("traceparent").asText();
        assertThat(traceparent).startsWith("00-" + TraceIds.traceId(42L) + "-").endsWith("-01");
        assertThat(firstBody.has("inputResponses")).isFalse();

        nextResponse.set("{\"resultType\":\"complete\",\"content\":\"ok\",\"isError\":false,\"artifacts\":[]}");
        McpGatewayCallRequest retry = new McpGatewayCallRequest("srv", "delete", "{\"id\":1}", 7, 8L, 42L, "call-1",
                9L, "tok", "{\"confirm\":{\"action\":\"accept\",\"content\":{\"approved\":true}}}", "st-1",
                "00-0af7651916cd43dd8448eb211c80319c-00f067aa0ba902b7-01", "rojo=1", "k=v");
        McpCallResult retryResult = client.callTool(retry);
        assertThat(retryResult.resultType()).isEqualTo("complete");
        JsonNode retryBody = lastRequestBody();
        assertThat(retryBody.path("requestState").asText()).isEqualTo("st-1");
        assertThat(retryBody.path("inputResponses").path("confirm").path("action").asText()).isEqualTo("accept");
        assertThat(retryBody.path("traceparent").asText())
                .isEqualTo("00-0af7651916cd43dd8448eb211c80319c-00f067aa0ba902b7-01");
        assertThat(retryBody.path("tracestate").asText()).isEqualTo("rojo=1");
        assertThat(retryBody.path("baggage").asText()).isEqualTo("k=v");

        nextResponse.set("""
                {"resultType":"task","task":{"taskId":"task-9","status":"working","ttlMs":600000},
                 "content":"","artifacts":[],"isError":false}
                """);
        McpCallResult taskResult = client.callTool(first);
        assertThat(taskResult.task()).isTrue();
        assertThat(taskResult.taskJson()).contains("task-9");
        assertThat(jobApi.workspaceId).isEqualTo(7);
        assertThat(jobApi.inputs).hasSize(1);
        BackgroundJobApi.JobInput job = jobApi.inputs.get(0);
        assertThat(job.jobType()).isEqualTo(McpTaskPollHandler.JOB_TYPE);
        assertThat(job.idempotencyKey()).isEqualTo("mcp-task:srv:task-9");
        assertThat(job.payloadJson()).contains("task-9").contains("delete");
    }

    @Test
    @DisplayName("tasks/get、tasks/update、tasks/cancel 与 server/discover 数据面代理")
    void tasksAndDiscover() {
        nextResponse.set("""
                {"taskId":"t-1","status":"completed","statusMessage":"完成","result":{"content":[]},
                 "content":"task-done","structuredContent":{"ok":true},"isError":false,"resultType":"complete"}
                """);
        McpTaskView view = client.getTask(new McpTaskRequest("srv", "t-1", 3, 55L));
        assertThat(lastPath.get()).isEqualTo("/v1/mcp/tasks/get");
        assertThat(view.terminal()).isTrue();
        assertThat(view.content()).isEqualTo("task-done");
        assertThat(view.structuredContentJson()).contains("\"ok\":true");
        JsonNode taskBody = lastRequestBody();
        assertThat(taskBody.path("taskId").asText()).isEqualTo("t-1");
        assertThat(taskBody.path("traceparent").asText()).startsWith("00-" + TraceIds.traceId(55L) + "-");

        nextResponse.set("{\"ok\":true,\"resultType\":\"complete\"}");
        client.updateTask(new McpTaskRequest("srv", "t-1", "{\"confirm\":{\"action\":\"accept\"}}", 3, 55L, null, null, null));
        assertThat(lastPath.get()).isEqualTo("/v1/mcp/tasks/update");
        assertThat(lastRequestBody().path("inputResponses").path("confirm").path("action").asText()).isEqualTo("accept");
        client.cancelTask(new McpTaskRequest("srv", "t-1", 3, 55L));
        assertThat(lastPath.get()).isEqualTo("/v1/mcp/tasks/cancel");

        nextResponse.set("""
                {"serverRef":"srv","protocolVersion":"2026-07-28","supportedVersions":["2026-07-28","2025-06-18"],
                 "capabilities":{"tools":{"listChanged":true},"extensions":{"io.modelcontextprotocol/tasks":{}}},
                 "serverInfo":{"name":"mock","version":"0.2.0"},"instructions":"hi"}
                """);
        McpDiscoverView discover = client.discover("srv", 3);
        assertThat(lastPath.get()).isEqualTo("/v1/mcp/server/discover");
        assertThat(discover.protocolVersion()).isEqualTo("2026-07-28");
        assertThat(discover.supportedVersions()).containsExactly("2026-07-28", "2025-06-18");
        assertThat(discover.capabilitiesJson()).contains("io.modelcontextprotocol/tasks");
        assertThat(discover.serverInfoJson()).contains("mock");
    }

    @Test
    @DisplayName("getTask 解析 failed 状态与错误信息")
    void getTaskFailed() {
        nextResponse.set("""
                {"taskId":"t-2","status":"failed","error":{"code":-32000,"message":"boom"},"isError":true}
                """);
        McpTaskView view = client.getTask(new McpTaskRequest("srv", "t-2", 3, 1L));
        assertThat(view.terminal()).isTrue();
        assertThat(view.error()).isTrue();
        assertThat(view.errorMessage()).contains("boom");
    }
}
