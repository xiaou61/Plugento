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

/** 安全护栏与 DLP（ADR-0092）：输入拦截/脱敏、模型输出脱敏/拦截、工具输出脱敏与不可信边界、策略 CRUD 与命中审计。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class GuardrailIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PLUGIN = "guard-test-plugin";
    private static final String ECHO = PLUGIN + "__echo";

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

    @BeforeEach
    void setUp() {
        captured.clear();
        script.clear();
        toolRegistry.register(PLUGIN, TrustLevel.BUILTIN, new ToolProvider() {
            @Override
            public List<ToolDescriptor> listTools() {
                return List.of(new ToolDescriptor(ECHO, "回显", "{\"type\":\"object\"}", true, false, PLUGIN));
            }

            @Override
            public ToolResult invoke(String toolName, String argumentsJson) {
                return new ToolResult(null, "tool badword 13900139000", false, List.of());
            }
        });
        slotRegistry.register(SlotType.MODEL_PROVIDER, "guard-test-stub", ModelProvider.class,
                new ModelProvider() {
                    @Override
                    public void stream(ModelRequest request, ModelEndpoint endpoint, Consumer<ModelChunk> onChunk) {
                        captured.add(request);
                        Function<ModelRequest, ModelChunk> step = script.poll();
                        if (step == null) {
                            onChunk.accept(new ModelChunk("完成", List.of(), true, 1, 1));
                            return;
                        }
                        ModelChunk chunk = step.apply(request);
                        onChunk.accept(chunk);
                    }
                });
    }

    @AfterEach
    void tearDown() {
        toolRegistry.unregister(PLUGIN);
        jdbcTemplate.update("DELETE FROM guardrail_policies WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM workspace_settings WHERE workspace_id = 1 AND setting_key LIKE 'guardrails.%'");
    }

    @Test
    @DisplayName("策略 CRUD：校验非法类型/正则，创建/更新/删除写审计")
    void policyCrudAndValidation() throws Exception {
        String admin = login();
        assertThat(send("POST", "/api/v1/admin/guardrails/policies",
                Map.of("name", "坏正则", "kind", "REGEX", "pattern", "[unclosed", "action", "BLOCK", "scope", "ALL"),
                admin).statusCode()).isEqualTo(400);
        assertThat(send("POST", "/api/v1/admin/guardrails/policies",
                Map.of("name", "坏类型", "kind", "FUZZY", "pattern", "x", "action", "BLOCK", "scope", "ALL"),
                admin).statusCode()).isEqualTo(400);
        assertThat(send("POST", "/api/v1/admin/guardrails/policies",
                Map.of("name", "坏动作", "kind", "KEYWORD", "pattern", "x", "action", "LOG", "scope", "ALL"),
                admin).statusCode()).isEqualTo(400);

        HttpResponse<String> created = send("POST", "/api/v1/admin/guardrails/policies",
                Map.of("name", "内部代号", "kind", "KEYWORD", "pattern", "PROJECT-X", "action", "BLOCK",
                        "scope", "INPUT"), admin);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        long id = JSON.readTree(created.body()).path("id").asLong();
        assertThat(JSON.readTree(send("GET", "/api/v1/admin/guardrails/policies?page=1&size=20", null, admin)
                .body()).path("items").toString()).contains("内部代号");

        HttpResponse<String> updated = send("PUT", "/api/v1/admin/guardrails/policies/" + id,
                Map.of("action", "REDACT", "enabled", false), admin);
        assertThat(updated.statusCode()).as(updated.body()).isEqualTo(200);
        assertThat(JSON.readTree(updated.body()).path("action").asText()).isEqualTo("REDACT");
        assertThat(JSON.readTree(updated.body()).path("enabled").asBoolean()).isFalse();

        assertThat(send("DELETE", "/api/v1/admin/guardrails/policies/" + id, null, admin).statusCode())
                .isEqualTo(200);
        JsonNode logs = JSON.readTree(send("GET",
                "/api/v1/admin/audit-logs?page=1&size=20&action=guardrail.policy.create", null, admin).body());
        assertThat(logs.path("items").toString()).contains("guardrail.policy.create");
        JsonNode deleteLogs = JSON.readTree(send("GET",
                "/api/v1/admin/audit-logs?page=1&size=20&action=guardrail.policy.delete", null, admin).body());
        assertThat(deleteLogs.path("items").toString()).contains("guardrail.policy.delete");
    }

    @Test
    @DisplayName("运行时：输入 BLOCK 拒绝；输入 REDACT+PII 落库脱敏；输出 REDACT；工具输出脱敏并加不可信边界；输出 BLOCK 中止")
    void runtimeGuardrails() throws Exception {
        String admin = login();
        assertThat(send("PUT", "/api/v1/admin/settings", Map.of("values", Map.of(
                "guardrails.enabled", true,
                "guardrails.piiRedaction", true,
                "guardrails.untrustedBoundary", true)), admin).statusCode()).isEqualTo(200);
        createPolicy(admin, "拦截输入", "KEYWORD", "blocked-input", "BLOCK", "INPUT");
        createPolicy(admin, "脱敏输入", "KEYWORD", "secret-word", "REDACT", "INPUT");
        createPolicy(admin, "脱敏输出", "REGEX", "badword", "REDACT", "ALL");
        createPolicy(admin, "拦截输出", "KEYWORD", "forbidden-out", "BLOCK", "OUTPUT");

        long agentId = createAgent(admin);
        long sessionId = createSession(admin, agentId);
        try {
            // 1) 输入 BLOCK：400 拒绝执行
            HttpResponse<String> blocked = send("POST", "/api/v1/sessions/" + sessionId + "/runs",
                    Map.of("content", "please blocked-input now"), admin);
            assertThat(blocked.statusCode()).isEqualTo(400);
            assertThat(blocked.body()).contains("输入触发安全护栏策略").contains("拦截输入");
            JsonNode hitLogs = JSON.readTree(send("GET",
                    "/api/v1/admin/audit-logs?page=1&size=20&action=guardrail.hit", null, admin).body());
            assertThat(hitLogs.path("items").toString()).contains("guardrail.hit").contains("INPUT");

            // 2) 输入 REDACT + PII → 工具输出脱敏/边界 → 模型输出 REDACT
            script.add(req -> new ModelChunk("", List.of(new ToolCall("c1", ECHO, "{}")), true, 2, 1));
            script.add(req -> new ModelChunk("final badword 13800138000", List.of(), true, 3, 2));
            long runId = startRun(admin, sessionId, "hi 13800138000 secret-word");
            assertThat(awaitRun(admin, runId)).isEqualTo("COMPLETED");

            String userMessage = jdbcTemplate.queryForObject(
                    "SELECT content FROM messages WHERE session_id = ? AND role = 'USER' ORDER BY id DESC LIMIT 1",
                    String.class, sessionId);
            assertThat(userMessage).isEqualTo("hi *** secret-word".replace("secret-word", "***"));
            assertThat(captured.get(0).messages().toString()).contains("hi *** ***")
                    .doesNotContain("13800138000").doesNotContain("secret-word");

            String toolMessage = lastToolMessage(captured.get(1));
            assertThat(toolMessage).contains("不可信工具输出").contains("tool *** ***")
                    .doesNotContain("badword").doesNotContain("13900139000");

            String assistant = jdbcTemplate.queryForObject(
                    "SELECT content FROM messages WHERE session_id = ? AND role = 'ASSISTANT' ORDER BY id DESC LIMIT 1",
                    String.class, sessionId);
            assertThat(assistant).isEqualTo("final *** ***");
            assertThat(captured.get(1).messages().toString()).doesNotContain("13900139000");

            // 3) 输出 BLOCK：Run 失败并带安全护栏错误信息
            script.add(req -> new ModelChunk("forbidden-out", List.of(), true, 1, 1));
            long blockedRun = startRun(admin, sessionId, "normal question");
            assertThat(awaitRun(admin, blockedRun)).isEqualTo("FAILED");
            String error = jdbcTemplate.queryForObject(
                    "SELECT error_message FROM runs WHERE id = ?", String.class, blockedRun);
            assertThat(error).contains("输出触发安全护栏策略").contains("拦截输出").contains("已中止");
        } finally {
            delete("/api/v1/sessions/" + sessionId, admin);
            delete("/api/v1/agent-profiles/" + agentId, admin);
        }
    }

    private void createPolicy(String admin, String name, String kind, String pattern, String action, String scope)
            throws Exception {
        HttpResponse<String> resp = send("POST", "/api/v1/admin/guardrails/policies",
                Map.of("name", name, "kind", kind, "pattern", pattern, "action", action, "scope", scope), admin);
        assertThat(resp.statusCode()).as(resp.body()).isEqualTo(200);
    }

    private String lastToolMessage(ModelRequest request) {
        List<ChatMessage> messages = request.messages();
        for (int i = messages.size() - 1; i >= 0; i--) {
            if ("tool".equals(messages.get(i).role())) {
                return messages.get(i).content();
            }
        }
        return "";
    }

    private long startRun(String admin, long sessionId, String content) throws Exception {
        HttpResponse<String> started = send("POST", "/api/v1/sessions/" + sessionId + "/runs",
                Map.of("content", content), admin);
        assertThat(started.statusCode()).as(started.body()).isEqualTo(200);
        return JSON.readTree(started.body()).path("id").asLong();
    }

    private String awaitRun(String admin, long runId) throws Exception {
        long deadline = System.currentTimeMillis() + 20_000;
        String status = "RUNNING";
        while (System.currentTimeMillis() < deadline) {
            HttpResponse<String> response = send("GET", "/api/v1/runs/" + runId, null, admin);
            assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
            status = JSON.readTree(response.body()).path("status").asText();
            if ("COMPLETED".equals(status) || "FAILED".equals(status) || "CANCELLED".equals(status)) {
                return status;
            }
            Thread.sleep(100);
        }
        return status;
    }

    private long createAgent(String admin) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "护栏测试 Agent " + System.nanoTime());
        body.put("category", "测试");
        body.put("icon", "🛡️");
        body.put("systemPrompt", "你是护栏测试 Agent");
        body.put("pluginKeys", List.of(PLUGIN));
        HttpResponse<String> created = send("POST", "/api/v1/agent-profiles", body, admin);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).path("id").asLong();
    }

    private long createSession(String admin, long agentId) throws Exception {
        HttpResponse<String> created = send("POST", "/api/v1/sessions",
                Map.of("title", "护栏测试会话 " + System.nanoTime(), "agentProfileId", agentId), admin);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).path("id").asLong();
    }

    private void delete(String path, String admin) throws Exception {
        send("DELETE", path, null, admin);
    }

    private String login() throws Exception {
        HttpResponse<String> login = send("POST", "/api/v1/auth/login",
                Map.of("username", "admin", "password", "plugento-dev"), null);
        assertThat(login.statusCode()).as(login.body()).isEqualTo(200);
        return login.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private HttpResponse<String> send(String method, String path, Object body, String cookie) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(20));
        if (body != null) {
            builder.header("Content-Type", "application/json");
            builder.method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        if (cookie != null) {
            builder.header("Cookie", cookie);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }
}
