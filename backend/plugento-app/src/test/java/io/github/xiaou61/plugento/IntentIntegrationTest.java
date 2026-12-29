package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.kernel.api.core.ChatMessage;
import io.github.xiaou61.plugento.kernel.api.core.ToolCall;
import io.github.xiaou61.plugento.kernel.api.core.ToolDescriptor;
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
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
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
    private final List<ModelRequest> mainRequests = Collections.synchronizedList(new ArrayList<>());
    private final Queue<Function<ModelRequest, ModelChunk>> script = new ConcurrentLinkedQueue<>();
    private final AtomicInteger signalCalls = new AtomicInteger();
    private final AtomicBoolean failSignal = new AtomicBoolean(false);
    private final AtomicReference<String> signalOutput = new AtomicReference<>();
    private final AtomicReference<ModelRequest> lastSignalRequest = new AtomicReference<>();

    @BeforeEach
    void setup() {
        cleanupSettings();
        mainRequests.clear();
        script.clear();
        signalCalls.set(0);
        failSignal.set(false);
        lastSignalRequest.set(null);
        signalOutput.set("{\"intent\":\"核对上月对账差异\",\"confidence\":40,\"ambiguous\":true,"
                + "\"missing\":[\"对账月份\"],\"clarifyQuestion\":\"请问要对账哪个月份？\"}");
        slotRegistry.register(SlotType.MODEL_PROVIDER, "test-intent-stub", ModelProvider.class, new ModelProvider() {
            @Override
            public void stream(ModelRequest request, ModelEndpoint endpoint, Consumer<ModelChunk> onChunk) {
                boolean signalCall = request.messages().stream().anyMatch(m -> "system".equals(m.role())
                        && m.content().contains("意图与歧义识别器"));
                if (signalCall) {
                    signalCalls.incrementAndGet();
                    lastSignalRequest.set(request);
                    if (failSignal.get()) {
                        throw new IllegalStateException("意图模型不可用");
                    }
                    onChunk.accept(new ModelChunk(signalOutput.get(), List.of(), false, null, null));
                    onChunk.accept(new ModelChunk("", List.of(), true, 5, 5));
                    return;
                }
                mainRequests.add(request);
                Function<ModelRequest, ModelChunk> step = script.poll();
                if (step == null) {
                    onChunk.accept(new ModelChunk("好的，已处理。", List.of(), true, 3, 4));
                    return;
                }
                ModelChunk chunk = step.apply(request);
                onChunk.accept(chunk);
                if (!chunk.done()) {
                    onChunk.accept(new ModelChunk("", List.of(), true, 3, 4));
                }
            }
        });
    }

    @AfterEach
    void cleanupSettings() {
        jdbcTemplate.update("DELETE FROM workspace_settings WHERE workspace_id = 1 AND ("
                + "setting_key = 'features.intent' OR setting_key LIKE 'intent.%')");
        // 清理测试创建的 Agent，避免无默认 Agent 时 findDefaultByWorkspace 回退选中它污染后续测试
        jdbcTemplate.update("DELETE FROM agent_profiles WHERE workspace_id = 1 AND name LIKE '意图% Agent %'");
    }

    @Test
    @DisplayName("默认关闭与仅开模块（clarify/shadow 均关）：不调模型、无工具、无指引、无 Trace")
    void disabledAndModuleOnlyHaveNoBehavior() throws Exception {
        String access = login();
        long agentId = createAgent(access, "意图测试 Agent");
        long sessionId = createSession(access, agentId);

        long offRun = startAndAwait(access, sessionId, "帮我核对一下上个月的对账差异");
        TraceTestSupport.awaitCount(jdbcTemplate,
                "SELECT COUNT(*) FROM trace_events WHERE run_id = ? AND type = 'run.finished'", 1, offRun);
        assertThat(signalCalls.get()).isZero();
        assertThat(toolNames(lastMain())).doesNotContain("ask_user_question");
        assertThat(mainSystemPrompt()).doesNotContain("【澄清指引】");
        assertThat(intentEventCount(offRun)).isZero();

        updateSettings(access, Map.of("features.intent", true));
        mainRequests.clear();
        long moduleOnlyRun = startAndAwait(access, sessionId, "帮我核对一下上个月的对账差异");
        TraceTestSupport.awaitCount(jdbcTemplate,
                "SELECT COUNT(*) FROM trace_events WHERE run_id = ? AND type = 'run.finished'", 1, moduleOnlyRun);
        assertThat(signalCalls.get()).isZero();
        assertThat(toolNames(lastMain())).doesNotContain("ask_user_question");
        assertThat(mainSystemPrompt()).doesNotContain("【澄清指引】");
        assertThat(intentEventCount(moduleOnlyRun)).isZero();
    }

    @Test
    @DisplayName("intent.clarify：工具可见可调、指引注入、同 Run 仅一次、免确认、不写 context.augmented、不调影子模型")
    void clarifyToolFlow() throws Exception {
        String access = login();
        long agentId = createAgent(access, "意图澄清 Agent");
        long sessionId = createSession(access, agentId);
        updateSettings(access, Map.of("features.intent", true, "intent.clarify", true,
                "intent.maxClarifyQuestions", 1, "intent.shadow", false));

        script.add(req -> callTool("c1", "ask_user_question",
                "{\"questions\":[{\"question\":\"问一\"},{\"question\":\"问二\"}]}"));
        script.add(req -> callTool("c2", "ask_user_question",
                "{\"questions\":[{\"header\":\"对账月份\",\"question\":\"请问要对账哪个月份？\","
                        + "\"options\":[{\"label\":\"上月\"},{\"label\":\"本月\"}]}]}"));
        script.add(req -> callTool("c3", "ask_user_question", "{\"questions\":[{\"question\":\"再问一次\"}]}"));
        long runId = startAndAwait(access, sessionId, "帮我核对一下上个月的对账差异");

        ModelRequest initial = mainRequests.get(0);
        ToolDescriptor tool = initial.tools().stream()
                .filter(candidate -> "ask_user_question".equals(candidate.name())).findFirst().orElseThrow();
        assertThat(tool.readOnly()).isTrue();
        assertThat(tool.destructive()).isFalse();
        assertThat(tool.origin()).isEqualTo("intent");
        assertThat(tool.inputSchemaJson()).contains("\"maxItems\":3");
        assertThat(initial.messages().get(0).content())
                .contains("【澄清指引】")
                .contains("ask_user_question");

        assertThat(mainRequests).hasSizeGreaterThanOrEqualTo(4);
        assertThat(lastToolMessage(mainRequests.get(1))).contains("questions 最多 1 条");
        assertThat(lastToolMessage(mainRequests.get(2)))
                .contains("问题已呈现给用户").contains("请结束本轮等待回答");
        assertThat(lastToolMessage(mainRequests.get(3))).contains("本轮已经向用户提过问题");

        TraceTestSupport.awaitCount(jdbcTemplate,
                "SELECT COUNT(*) FROM trace_spans WHERE run_id = ? AND type = 'TOOL_CALL' "
                        + "AND tool_name = 'ask_user_question'", 3, runId);
        TraceTestSupport.awaitCount(jdbcTemplate,
                "SELECT COUNT(*) FROM trace_events WHERE run_id = ? AND type = 'run.finished'", 1, runId);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM trace_spans WHERE run_id = ? AND tool_name = 'ask_user_question' "
                        + "AND status = 'SUCCESS'", Integer.class, runId)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM trace_events WHERE run_id = ? AND type = 'confirmation.required'",
                Integer.class, runId)).isZero();
        assertThat(signalCalls.get()).isZero();
        assertThat(intentEventCount(runId)).isZero();
    }

    @Test
    @DisplayName("intent.shadow：仅写 Trace（shadow=true）不注入 prompt；clarify 同时开启时两者并存")
    void shadowSignalWritesTraceOnly() throws Exception {
        String access = login();
        long agentId = createAgent(access, "意图影子 Agent");
        long sessionId = createSession(access, agentId);
        updateSettings(access, Map.of("features.intent", true, "intent.clarify", false, "intent.shadow", true));

        long shadowRun = startAndAwait(access, sessionId, "帮我核对一下上个月的对账差异");
        assertThat(signalCalls.get()).isEqualTo(1);
        assertThat(lastSignalRequest.get().runId()).isNull();
        assertThat(lastSignalRequest.get().tools()).isEmpty();
        assertThat(toolNames(lastMain())).doesNotContain("ask_user_question");
        assertThat(mainSystemPrompt()).doesNotContain("【澄清指引】");
        JsonNode attrs = awaitIntentAttributes(shadowRun);
        assertThat(attrs.path("shadow").asBoolean()).isTrue();
        assertThat(attrs.path("ok").asBoolean()).isTrue();
        assertThat(attrs.path("intent").asText()).isEqualTo("核对上月对账差异");
        assertThat(attrs.path("confidence").asInt()).isEqualTo(40);
        assertThat(attrs.path("ambiguous").asBoolean()).isTrue();
        assertThat(attrs.path("missing").get(0).asText()).isEqualTo("对账月份");
        assertThat(attrs.path("clarifyQuestion").asText()).isEqualTo("请问要对账哪个月份？");
        assertThat(attrs.path("clarifyHint").asBoolean()).isTrue();
        assertThat(attrs.path("recognizer").asText()).isEqualTo("llm-default");
        assertThat(attrs.path("latencyMs").asLong()).isGreaterThanOrEqualTo(0);

        updateSettings(access, Map.of("intent.clarify", true));
        signalOutput.set("{\"intent\":\"核对上月对账差异\",\"confidence\":90,\"ambiguous\":false,\"missing\":[]}");
        mainRequests.clear();
        long bothRun = startAndAwait(access, sessionId, "核对上月供应商对账差异");
        assertThat(signalCalls.get()).isEqualTo(2);
        assertThat(mainSystemPrompt()).contains("【澄清指引】");
        assertThat(toolNames(lastMain())).contains("ask_user_question");
        JsonNode bothAttrs = awaitIntentAttributes(bothRun);
        assertThat(bothAttrs.path("shadow").asBoolean()).isTrue();
        assertThat(bothAttrs.path("clarifyHint").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("intent.shadow 模型失败：Run 正常完成，Trace ok=false 附 reason，不阻塞")
    void shadowFailureDoesNotBlockRun() throws Exception {
        String access = login();
        long agentId = createAgent(access, "意图影子失败 Agent");
        long sessionId = createSession(access, agentId);
        updateSettings(access, Map.of("features.intent", true, "intent.shadow", true));
        failSignal.set(true);
        long failedRun = startAndAwait(access, sessionId, "帮我核对一下上个月的对账差异");
        assertThat(signalCalls.get()).isEqualTo(1);
        JsonNode attrs = awaitIntentAttributes(failedRun);
        assertThat(attrs.path("shadow").asBoolean()).isTrue();
        assertThat(attrs.path("ok").asBoolean()).isFalse();
        assertThat(attrs.path("reason").asText()).contains("意图模型不可用");
        assertThat(attrs.path("clarifyHint").asBoolean()).isFalse();
        assertThat(mainSystemPrompt()).doesNotContain("【澄清指引】");
    }

    @Test
    @DisplayName("intent.fastPath：规则命中追加提示与 Trace fastPath 属性，不调模型；明确请求不追加")
    void fastPathRuleHintFlow() throws Exception {
        String access = login();
        long agentId = createAgent(access, "意图快路 Agent");
        long sessionId = createSession(access, agentId);
        updateSettings(access, Map.of("features.intent", true, "intent.clarify", true,
                "intent.fastPath", true, "intent.embeddingRoute", false));

        long vagueRun = startAndAwait(access, sessionId, "帮我处理一下这个");
        assertThat(signalCalls.get()).isZero();
        assertThat(mainSystemPrompt()).contains("【澄清指引】").contains("【澄清快路提示】");
        JsonNode attrs = awaitIntentAttributes(vagueRun);
        assertThat(attrs.path("fastPath").asBoolean()).isTrue();
        assertThat(attrs.path("fastPathSource").asText()).isEqualTo("rule");
        assertThat(attrs.path("fastPathRules").toString()).contains("demonstrative");

        mainRequests.clear();
        long clearRun = startAndAwait(access, sessionId, "把上月供应商对账差异导出为 Excel");
        assertThat(mainSystemPrompt()).contains("【澄清指引】").doesNotContain("【澄清快路提示】");
        assertThat(intentEventCount(clearRun)).isZero();
    }

    private static ModelChunk callTool(String toolCallId, String name, String argumentsJson) {
        return new ModelChunk("", List.of(new ToolCall(toolCallId, name, argumentsJson)), true, 3, 2);
    }

    private ModelRequest lastMain() {
        assertThat(mainRequests).isNotEmpty();
        return mainRequests.get(mainRequests.size() - 1);
    }

    private String mainSystemPrompt() {
        return lastMain().messages().stream()
                .filter(message -> "system".equals(message.role()))
                .map(ChatMessage::content)
                .findFirst()
                .orElse("");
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
