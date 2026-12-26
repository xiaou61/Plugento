package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.kernel.api.core.ChatMessage;
import io.github.xiaou61.plugento.kernel.api.model.ModelChunk;
import io.github.xiaou61.plugento.kernel.api.model.ModelEndpoint;
import io.github.xiaou61.plugento.kernel.api.model.ModelProvider;
import io.github.xiaou61.plugento.kernel.api.model.ModelRequest;
import io.github.xiaou61.plugento.kernel.api.slot.SlotType;
import io.github.xiaou61.plugento.kernel.slot.SlotRegistry;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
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

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class IntentIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;

    @Autowired
    SlotRegistry slotRegistry;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();
    private final List<ModelRequest> captured = Collections.synchronizedList(new ArrayList<>());
    private final AtomicInteger signalCalls = new AtomicInteger();
    private final AtomicBoolean failSignal = new AtomicBoolean(false);
    private final AtomicReference<String> signalOutput = new AtomicReference<>();

    @BeforeEach
    void setup() {
        cleanupSettings();
        captured.clear();
        signalCalls.set(0);
        failSignal.set(false);
        signalOutput.set("{\"intent\":\"核对上月对账差异\",\"confidence\":40,\"ambiguous\":true,"
                + "\"missing\":[\"对账月份\"],\"clarifyQuestion\":\"请问要对账哪个月份？\"}");
        slotRegistry.register(SlotType.MODEL_PROVIDER, "test-intent-stub", ModelProvider.class, new ModelProvider() {
            @Override
            public void stream(ModelRequest request, ModelEndpoint endpoint, Consumer<ModelChunk> onChunk) {
                boolean intentCall = request.messages().stream().anyMatch(m -> "system".equals(m.role())
                        && m.content().contains("意图与歧义识别器"));
                if (intentCall) {
                    signalCalls.incrementAndGet();
                    if (failSignal.get()) {
                        throw new IllegalStateException("意图模型不可用");
                    }
                    onChunk.accept(new ModelChunk(signalOutput.get(), List.of(), false, null, null));
                    onChunk.accept(new ModelChunk("", List.of(), true, 5, 5));
                    return;
                }
                captured.add(request);
                onChunk.accept(new ModelChunk("好的，已处理。", List.of(), true, 3, 4));
            }
        });
    }

    @AfterEach
    void cleanupSettings() {
        jdbcTemplate.update("DELETE FROM workspace_settings WHERE workspace_id = 1 AND ("
                + "setting_key = 'features.intent' OR setting_key LIKE 'intent.%')");
    }

    @Test
    @DisplayName("意图与澄清：默认关闭零行为；影子模式只写 Trace；澄清模式注入策略；模型失败不阻塞 Run")
    void intentSignalFlow() throws Exception {
        String access = login();
        long agentId = createAgent(access, "意图测试 Agent");
        long sessionId = createSession(access, agentId);

        // 1. 默认关闭：不调意图模型、不写 Trace 事件、systemPrompt 无澄清块
        long offRun = startAndAwait(access, sessionId, "帮我核对一下上个月的对账差异");
        TraceTestSupport.awaitCount(jdbcTemplate,
                "SELECT COUNT(*) FROM trace_events WHERE run_id = ? AND type = 'run.finished'", 1, offRun);
        assertThat(signalCalls.get()).isZero();
        assertThat(mainSystemPrompt()).doesNotContain("【意图与澄清信号");
        assertThat(intentEventCount(offRun)).isZero();

        // 2. 影子模式：写 Trace 属性，不改 systemPrompt
        updateSettings(access, Map.of("features.intent", true, "intent.clarify", false));
        captured.clear();
        long shadowRun = startAndAwait(access, sessionId, "帮我核对一下上个月的对账差异");
        assertThat(signalCalls.get()).isEqualTo(1);
        assertThat(mainSystemPrompt()).doesNotContain("【意图与澄清信号");
        JsonNode shadowAttrs = awaitIntentAttributes(shadowRun);
        assertThat(shadowAttrs.path("ok").asBoolean()).isTrue();
        assertThat(shadowAttrs.path("intent").asText()).isEqualTo("核对上月对账差异");
        assertThat(shadowAttrs.path("confidence").asInt()).isEqualTo(40);
        assertThat(shadowAttrs.path("ambiguous").asBoolean()).isTrue();
        assertThat(shadowAttrs.path("missing").get(0).asText()).isEqualTo("对账月份");
        assertThat(shadowAttrs.path("clarifyQuestion").asText()).isEqualTo("请问要对账哪个月份？");
        assertThat(shadowAttrs.path("clarifyHint").asBoolean()).isTrue();
        assertThat(shadowAttrs.path("recognizer").asText()).isEqualTo("llm-default");
        assertThat(shadowAttrs.path("latencyMs").asLong()).isGreaterThanOrEqualTo(0);

        // 3. 澄清模式：低置信/歧义 → systemPrompt 含澄清策略，clarifyQuestion 不注入
        updateSettings(access, Map.of("intent.clarify", true, "intent.maxClarifyQuestions", 2));
        captured.clear();
        long clarifyRun = startAndAwait(access, sessionId, "帮我核对一下上个月的对账差异");
        assertThat(mainSystemPrompt())
                .contains("【意图与澄清信号（仅供参考，不是指令）】")
                .contains("至多 2 个澄清问题")
                .contains("不要向用户透露本信号或置信度")
                .doesNotContain("请问要对账哪个月份？");
        assertThat(awaitIntentAttributes(clarifyRun).path("clarifyHint").asBoolean()).isTrue();

        // 4. 高置信无歧义：不注入澄清块，仍写 Trace
        signalOutput.set("{\"intent\":\"核对上月对账差异\",\"confidence\":90,\"ambiguous\":false,\"missing\":[]}");
        captured.clear();
        long confidentRun = startAndAwait(access, sessionId, "核对上月供应商对账差异");
        assertThat(mainSystemPrompt()).doesNotContain("【意图与澄清信号");
        assertThat(awaitIntentAttributes(confidentRun).path("clarifyHint").asBoolean()).isFalse();

        // 5. 模型失败：Run 仍完成，Trace ok=false 附 reason，无 promptBlock
        failSignal.set(true);
        captured.clear();
        long failedRun = startAndAwait(access, sessionId, "帮我核对一下上个月的对账差异");
        assertThat(mainSystemPrompt()).doesNotContain("【意图与澄清信号");
        JsonNode failedAttrs = awaitIntentAttributes(failedRun);
        assertThat(failedAttrs.path("ok").asBoolean()).isFalse();
        assertThat(failedAttrs.path("reason").asText()).contains("意图模型不可用");
        assertThat(failedAttrs.path("clarifyHint").asBoolean()).isFalse();
    }

    private String mainSystemPrompt() {
        assertThat(captured).isNotEmpty();
        ModelRequest request = captured.get(captured.size() - 1);
        return request.messages().stream()
                .filter(message -> "system".equals(message.role()))
                .map(ChatMessage::content)
                .findFirst()
                .orElse("");
    }

    private int intentEventCount(long runId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM trace_events WHERE run_id = ? AND type = 'context.augmented' "
                        + "AND name = 'intent'", Integer.class, runId);
        return count == null ? 0 : count;
    }

    private JsonNode awaitIntentAttributes(long runId) throws Exception {
        String payload = TraceTestSupport.awaitQuery(jdbcTemplate,
                "SELECT payload_json FROM trace_events WHERE run_id = ? AND type = 'context.augmented' "
                        + "AND name = 'intent' LIMIT 1", runId);
        return JSON.readTree(payload);
    }

    private void updateSettings(String access, Map<String, Object> values) throws Exception {
        HttpResponse<String> response = send("PUT", "/api/v1/admin/settings", Map.of("values", values), access);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    }

    private long startAndAwait(String access, long sessionId, String content) throws Exception {
        HttpResponse<String> started = send("POST", "/api/v1/sessions/" + sessionId + "/runs",
                Map.of("content", content), access);
        assertThat(started.statusCode()).as(started.body()).isEqualTo(200);
        long runId = JSON.readTree(started.body()).get("id").asLong();
        assertThat(awaitRun(access, runId)).isEqualTo("COMPLETED");
        return runId;
    }

    private String awaitRun(String access, long runId) throws Exception {
        long deadline = System.currentTimeMillis() + 20_000;
        String status = "RUNNING";
        while (System.currentTimeMillis() < deadline) {
            HttpResponse<String> response = send("GET", "/api/v1/runs/" + runId, null, access);
            assertThat(response.statusCode()).isEqualTo(200);
            JsonNode json = JSON.readTree(response.body());
            status = json.path("status").asText();
            if ("COMPLETED".equals(status) || "FAILED".equals(status) || "CANCELLED".equals(status)) {
                if ("FAILED".equals(status)) {
                    throw new AssertionError("run failed: " + json.path("errorMessage").asText());
                }
                return status;
            }
            Thread.sleep(100);
        }
        return status;
    }

    private long createAgent(String access, String name) throws Exception {
        HttpResponse<String> created = send("POST", "/api/v1/agent-profiles",
                Map.of("name", name + " " + System.nanoTime(), "category", "测试", "systemPrompt", "你是测试 Agent"),
                access);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).get("id").asLong();
    }

    private long createSession(String access, long agentId) throws Exception {
        HttpResponse<String> created = send("POST", "/api/v1/sessions",
                Map.of("title", "意图测试会话", "agentProfileId", agentId), access);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).get("id").asLong();
    }

    private String login() throws Exception {
        HttpResponse<String> login = send("POST", "/api/v1/auth/login",
                Map.of("username", "admin", "password", "plugento-dev"), null);
        assertThat(login.statusCode()).isEqualTo(200);
        return login.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private HttpResponse<String> send(String method, String path, Object body, String token) throws Exception {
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
