package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.kernel.api.core.ChatMessage;
import io.github.xiaou61.plugento.kernel.api.core.ToolCall;
import io.github.xiaou61.plugento.kernel.api.core.ToolDescriptor;
import io.github.xiaou61.plugento.kernel.api.core.ToolResult;
import io.github.xiaou61.plugento.kernel.api.extension.TrustLevel;
import io.github.xiaou61.plugento.kernel.api.model.ModelChunk;
import io.github.xiaou61.plugento.kernel.api.model.ModelEndpoint;
import io.github.xiaou61.plugento.kernel.api.model.ModelProvider;
import io.github.xiaou61.plugento.kernel.api.model.ModelRequest;
import io.github.xiaou61.plugento.kernel.api.slot.SlotType;
import io.github.xiaou61.plugento.kernel.api.tool.ToolProvider;
import io.github.xiaou61.plugento.kernel.slot.SlotRegistry;
import io.github.xiaou61.plugento.kernel.tool.ToolRegistry;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 工具治理补齐（ADR-0090）端到端：别名搜索、可修正报错、顶层必填校验、未授权不泄露与披露回填。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class ToolGovernanceIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PLUGIN = "gov-order-plugin";
    private static final String OTHER_PLUGIN = "gov-other-plugin";
    private static final String LOOKUP = PLUGIN + "__lookup_order";
    private static final String OTHER = OTHER_PLUGIN + "__ping";

    @LocalServerPort
    int port;

    @Autowired
    SlotRegistry slotRegistry;

    @Autowired
    ToolRegistry toolRegistry;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final List<ModelRequest> captured = Collections.synchronizedList(new ArrayList<>());
    private final Queue<Function<ModelRequest, ModelChunk>> script = new ConcurrentLinkedQueue<>();
    private final AtomicInteger lookupInvocations = new AtomicInteger();

    @BeforeEach
    void setUp() {
        captured.clear();
        script.clear();
        lookupInvocations.set(0);
        toolRegistry.register(PLUGIN, TrustLevel.BUILTIN, new ToolProvider() {
            @Override
            public List<ToolDescriptor> listTools() {
                return List.of(new ToolDescriptor(LOOKUP, "按订单号查询订单状态",
                        "{\"type\":\"object\",\"properties\":{\"q\":{\"type\":\"string\"}},\"required\":[\"q\"]}",
                        true, false, PLUGIN, List.of("查订单", "订单查询")));
            }

            @Override
            public ToolResult invoke(String toolName, String argumentsJson) {
                lookupInvocations.incrementAndGet();
                return new ToolResult(null, "order-ok:" + argumentsJson, false, List.of());
            }
        });
        toolRegistry.register(OTHER_PLUGIN, TrustLevel.BUILTIN, new ToolProvider() {
            @Override
            public List<ToolDescriptor> listTools() {
                return List.of(new ToolDescriptor(OTHER, "其他插件工具", "{}", true, false, OTHER_PLUGIN));
            }

            @Override
            public ToolResult invoke(String toolName, String argumentsJson) {
                return new ToolResult(null, "other-ok", false, List.of());
            }
        });
        slotRegistry.register(SlotType.MODEL_PROVIDER, "gov-test-stub", ModelProvider.class,
                new ModelProvider() {
                    @Override
                    public void stream(ModelRequest request, ModelEndpoint endpoint, Consumer<ModelChunk> onChunk) {
                        captured.add(request);
                        Function<ModelRequest, ModelChunk> step = script.poll();
                        if (step == null) {
                            onChunk.accept(new ModelChunk("完成", List.of(), false, null, null));
                            onChunk.accept(new ModelChunk("", List.of(), true, 1, 1));
                            return;
                        }
                        ModelChunk chunk = step.apply(request);
                        onChunk.accept(chunk);
                        if (!chunk.done()) {
                            onChunk.accept(new ModelChunk("", List.of(), true, 1, 1));
                        }
                    }
                });
    }

    @AfterEach
    void tearDown() {
        toolRegistry.unregister(PLUGIN);
        toolRegistry.unregister(OTHER_PLUGIN);
        jdbcTemplate.update("DELETE FROM workspace_settings WHERE setting_key IN ('tools.progressive')");
    }

    private static ModelChunk callTool(String toolCallId, String name, String argumentsJson) {
        return new ModelChunk("", List.of(new ToolCall(toolCallId, name, argumentsJson)), true, 3, 2);
    }

    private static List<String> toolNames(ModelRequest request) {
        return request.tools().stream().map(ToolDescriptor::name).toList();
    }

    private static String lastToolMessage(ModelRequest request) {
        List<ChatMessage> messages = request.messages();
        for (int i = messages.size() - 1; i >= 0; i--) {
            if ("tool".equals(messages.get(i).role())) {
                return messages.get(i).content();
            }
        }
        return "";
    }

    @Test
    @DisplayName("工具治理端到端：别名搜索 → 缺必填/非法 JSON 可修正报错 → 未知工具提示 → 未授权不泄露 → 正常调用")
    void toolGovernanceFlow() throws Exception {
        String admin = login();
        assertThat(sendJson("/api/v1/admin/settings", Map.of("values", Map.of("tools.progressive", true)),
                admin, "PUT").statusCode()).isEqualTo(200);
        long agentId = createAgent(admin, List.of(PLUGIN));
        long sessionId = createSession(admin, agentId);
        try {
            script.add(req -> callTool("g1", "tool_search", "{\"query\":\"查订单\"}"));
            script.add(req -> callTool("g2", LOOKUP, "{}"));
            script.add(req -> callTool("g3", LOOKUP, "{not-json"));
            script.add(req -> callTool("g4", "gov_missing_tool", "{}"));
            script.add(req -> callTool("g5", OTHER, "{}"));
            script.add(req -> callTool("g6", LOOKUP, "{\"q\":\"8421\"}"));
            long runId = startAndAwait(admin, sessionId, "帮我查订单");
            assertThat(runId).isPositive();

            // 1) 中文别名命中 → 下一步工具列表出现 LOOKUP 且带 aliases；初始目录不含该插件（折叠）
            assertThat(toolNames(captured.get(0))).contains("tool_search", "tool_describe")
                    .doesNotContain(LOOKUP);
            String searchMessage = lastToolMessage(captured.get(1));
            assertThat(searchMessage).contains(LOOKUP).contains("查订单");
            assertThat(toolNames(captured.get(1))).contains(LOOKUP);
            ToolDescriptor disclosed = captured.get(1).tools().stream()
                    .filter(tool -> LOOKUP.equals(tool.name())).findFirst().orElseThrow();
            assertThat(disclosed.aliases()).containsExactly("查订单", "订单查询");

            // 2) 缺少顶层必填参数 q：直接返回可修正错误，不进入 provider
            assertThat(lastToolMessage(captured.get(2)))
                    .contains("缺少必填参数：q")
                    .contains("该工具必填：q");

            // 3) 非法 JSON：明确参数不是合法 JSON 对象
            assertThat(lastToolMessage(captured.get(3))).contains("参数不是合法 JSON 对象");

            // 4) 未知工具（渐进披露开启）：提示 tool_search
            assertThat(lastToolMessage(captured.get(4)))
                    .contains("未知工具：gov_missing_tool")
                    .contains("tool_search");

            // 5) 未授权插件工具：不列未授权工具名，提示改用已授权工具
            assertThat(lastToolMessage(captured.get(5)))
                    .contains("TOOL_NOT_ALLOWED")
                    .contains("请改用当前已授权的工具")
                    .doesNotContain("tool_search");

            // 6) 参数合法：进入 provider 并返回结果
            assertThat(lastToolMessage(captured.get(6))).contains("order-ok:");
            assertThat(lookupInvocations.get()).isEqualTo(1);
        } finally {
            delete("/api/v1/sessions/" + sessionId, admin);
            delete("/api/v1/agent-profiles/" + agentId, admin);
        }
    }

    @Test
    @DisplayName("渐进披露关闭：未知工具附当前已授权相近工具建议，不列未授权插件工具")
    void unknownToolSuggestsAuthorizedNamesWhenProgressiveOff() throws Exception {
        String admin = login();
        long agentId = createAgent(admin, List.of(PLUGIN));
        long sessionId = createSession(admin, agentId);
        try {
            script.add(req -> callTool("u1", "lookup_order", "{}"));
            script.add(req -> callTool("u2", LOOKUP, "{\"q\":\"8421\"}"));
            long runId = startAndAwait(admin, sessionId, "查订单");
            assertThat(runId).isPositive();
            // 初始清单包含已授权的 LOOKUP（渐进披露关闭时全量下发），但未知工具建议只来自已授权集合
            assertThat(toolNames(captured.get(0))).contains(LOOKUP).doesNotContain(OTHER);
            String unknownResult = lastToolMessage(captured.get(1));
            assertThat(unknownResult)
                    .contains("未知工具：lookup_order")
                    .contains("当前已授权的相近工具")
                    .contains(LOOKUP)
                    .doesNotContain(OTHER);
            // 合法调用直接执行
            assertThat(lastToolMessage(captured.get(2))).contains("order-ok:");
            assertThat(lookupInvocations.get()).isEqualTo(1);
        } finally {
            delete("/api/v1/sessions/" + sessionId, admin);
            delete("/api/v1/agent-profiles/" + agentId, admin);
        }
    }

    @Test
    @DisplayName("tool_describe 端到端：返回别名与未命中 hint，披露后可调用")
    void toolDescribeShowsAliasesAndHint() throws Exception {
        String admin = login();
        assertThat(sendJson("/api/v1/admin/settings", Map.of("values", Map.of("tools.progressive", true)),
                admin, "PUT").statusCode()).isEqualTo(200);
        long agentId = createAgent(admin, List.of(PLUGIN));
        long sessionId = createSession(admin, agentId);
        try {
            script.add(req -> callTool("d1", "tool_describe", "{\"names\":[\"gov_missing\"]}"));
            script.add(req -> callTool("d2", "tool_describe", "{\"names\":[\"" + LOOKUP + "\"]}"));
            script.add(req -> callTool("d3", LOOKUP, "{\"q\":\"1001\"}"));
            startAndAwait(admin, sessionId, "查看工具详情");
            // 未命中：统一话术 + hint
            assertThat(lastToolMessage(captured.get(1)))
                    .contains("\"error\":\"工具不存在或未授权\"")
                    .contains("\"hint\":\"可用 tool_search 按关键词检索，或传 namespace 列出索引\"");
            // describe 返回 aliases，并进入下一步工具清单
            assertThat(lastToolMessage(captured.get(2)))
                    .contains(LOOKUP)
                    .contains("\"aliases\":[\"查订单\",\"订单查询\"]");
            assertThat(toolNames(captured.get(2))).contains(LOOKUP);
            // 披露后的工具可直接调用
            assertThat(lastToolMessage(captured.get(3))).contains("order-ok:");
            assertThat(lookupInvocations.get()).isEqualTo(1);
        } finally {
            delete("/api/v1/sessions/" + sessionId, admin);
            delete("/api/v1/agent-profiles/" + agentId, admin);
        }
    }

    private long startAndAwait(String admin, long sessionId, String content) throws Exception {
        HttpResponse<String> started = sendJson("/api/v1/sessions/" + sessionId + "/runs",
                Map.of("content", content), admin, "POST");
        assertThat(started.statusCode()).as(started.body()).isEqualTo(200);
        long runId = JSON.readTree(started.body()).path("id").asLong();
        long deadline = System.currentTimeMillis() + 20_000;
        String status = "RUNNING";
        while (System.currentTimeMillis() < deadline) {
            HttpResponse<String> response = sendJson("/api/v1/runs/" + runId, null, admin, "GET");
            assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
            status = JSON.readTree(response.body()).path("status").asText();
            if ("COMPLETED".equals(status) || "FAILED".equals(status) || "CANCELLED".equals(status)) {
                break;
            }
            Thread.sleep(100);
        }
        assertThat(status).isEqualTo("COMPLETED");
        return runId;
    }

    private long createAgent(String admin, List<String> pluginKeys) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "工具治理测试 Agent " + System.nanoTime());
        body.put("category", "测试");
        body.put("icon", "🧪");
        body.put("systemPrompt", "你是工具治理测试 Agent");
        body.put("pluginKeys", pluginKeys);
        HttpResponse<String> created = sendJson("/api/v1/agent-profiles", body, admin, "POST");
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).path("id").asLong();
    }

    private long createSession(String admin, long agentId) throws Exception {
        HttpResponse<String> created = sendJson("/api/v1/sessions",
                Map.of("title", "工具治理测试会话 " + System.nanoTime(), "agentProfileId", agentId), admin, "POST");
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).path("id").asLong();
    }

    private void delete(String path, String token) throws Exception {
        sendJson(path, null, token, "DELETE");
    }

    private String login() throws Exception {
        HttpResponse<String> login = sendJson("/api/v1/auth/login",
                Map.of("username", "admin", "password", "plugento-dev"), null, "POST");
        assertThat(login.statusCode()).as(login.body()).isEqualTo(200);
        return login.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private HttpResponse<String> sendJson(String path, Object body, String token, String method) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(20));
        if (body != null) {
            builder.header("Content-Type", "application/json");
            builder.method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        if (token != null) {
            builder.header("Cookie", token);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }
}
