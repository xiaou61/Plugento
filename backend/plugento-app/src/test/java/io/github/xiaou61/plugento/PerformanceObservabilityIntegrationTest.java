package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

/** 性能可观测与 SLO 门禁（ADR-0094）：TTFT 落 usage、性能聚合（Run/模型/Agent/分解/SLO）。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class PerformanceObservabilityIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;

    @Autowired
    SlotRegistry slotRegistry;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private String model;

    @BeforeEach
    void setUp() {
        model = "perf-model-" + System.nanoTime();
        slotRegistry.register(SlotType.MODEL_PROVIDER, "perf-test-stub", ModelProvider.class,
                new ModelProvider() {
                    @Override
                    public void stream(ModelRequest request, ModelEndpoint endpoint, Consumer<ModelChunk> onChunk) {
                        try {
                            Thread.sleep(30);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                        onChunk.accept(new ModelChunk("perf-ok", List.of(), true, 1000, 500, 200));
                    }
                });
    }

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM usage_records WHERE workspace_id = 1 AND model = ?", model);
        jdbcTemplate.update("DELETE FROM workspace_settings WHERE workspace_id = 1 AND setting_key = 'features.observability'");
    }

    @Test
    @DisplayName("性能可观测：usage 记录 TTFT，性能面板返回 Run/模型/Agent 分位数、分解与 SLO；关闭模块 404")
    void performanceOverview() throws Exception {
        String admin = login();
        long profileId = createLlmProfile(admin, model);
        long agentId = createAgent(admin, profileId);
        long sessionId = createSession(admin, agentId);
        try {
            long runId = startRun(admin, sessionId);
            assertThat(awaitRun(admin, runId)).isEqualTo("COMPLETED");

            JsonNode usage = JSON.readTree(send("GET", "/api/v1/admin/usage?page=1&size=10", null, admin).body());
            JsonNode record = null;
            for (JsonNode item : usage.path("items")) {
                if (model.equals(item.path("model").asText())) {
                    record = item;
                    break;
                }
            }
            assertThat(record).isNotNull();
            assertThat(record.has("ttftMs")).isTrue();
            assertThat(record.path("ttftMs").isNumber()).isTrue();
            assertThat(record.path("ttftMs").asLong()).isGreaterThanOrEqualTo(20);
            assertThat(record.path("cachedTokens").asInt()).isEqualTo(200);

            HttpResponse<String> perfResp = send("GET",
                    "/api/v1/admin/observability/performance?window=60", null, admin);
            assertThat(perfResp.statusCode()).as(perfResp.body()).isEqualTo(200);
            JsonNode perf = JSON.readTree(perfResp.body());
            assertThat(perf.path("windowMinutes").asInt()).isEqualTo(60);
            assertThat(perf.path("runs").path("samples").asInt()).isGreaterThanOrEqualTo(1);
            assertThat(perf.path("runs").path("successRate").asInt()).isGreaterThanOrEqualTo(0);
            assertThat(perf.path("runs").path("durationMs").path("samples").asInt()).isGreaterThanOrEqualTo(1);
            assertThat(perf.path("runs").path("ttftMs").path("samples").asInt()).isGreaterThanOrEqualTo(1);
            // 工作区窗口内包含其他测试的 usage 记录，分位数只校验存在有效样本（单条记录 TTFT 已在上方断言）
            assertThat(perf.path("runs").path("ttftMs").path("p95").asDouble()).isGreaterThanOrEqualTo(0);

            boolean modelFound = false;
            for (JsonNode item : perf.path("models")) {
                if (model.equals(item.path("model").asText())) {
                    modelFound = true;
                    assertThat(item.path("requests").asLong()).isGreaterThanOrEqualTo(1);
                    assertThat(item.path("avgCachedTokens").asDouble()).isGreaterThan(0);
                    assertThat(item.path("latencyMs").path("p95").asDouble()).isGreaterThanOrEqualTo(0);
                }
            }
            assertThat(modelFound).isTrue();
            boolean agentFound = false;
            for (JsonNode item : perf.path("agents")) {
                if (item.path("agentProfileId").asLong() == agentId) {
                    agentFound = true;
                    assertThat(item.path("runs").asInt()).isGreaterThanOrEqualTo(1);
                    assertThat(item.path("avgPromptTokens").asDouble()).isGreaterThan(0);
                }
            }
            assertThat(agentFound).isTrue();
            assertThat(perf.path("breakdown").has("traceAvailable")).isTrue();
            assertThat(perf.path("slos").size()).isEqualTo(4);
            assertThat(perf.path("slos").toString()).contains("run.p95DurationMs").contains("run.p95TtftMs")
                    .contains("run.failureRatePercent").contains("model.p95LatencyMs");
            assertThat(perf.path("sloBreached").isBoolean()).isTrue();

            // 关闭可观测模块后性能接口 404
            assertThat(send("PUT", "/api/v1/admin/settings",
                    Map.of("values", Map.of("features.observability", false)), admin).statusCode()).isEqualTo(200);
            assertThat(send("GET", "/api/v1/admin/observability/performance?window=60", null, admin).statusCode())
                    .isEqualTo(404);
        } finally {
            delete("/api/v1/sessions/" + sessionId, admin);
            delete("/api/v1/agent-profiles/" + agentId, admin);
            delete("/api/v1/llm-profiles/" + profileId, admin);
        }
    }

    private long createLlmProfile(String admin, String modelName) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "性能测试模型 " + System.nanoTime());
        body.put("providerKind", "openai");
        body.put("baseUrl", "http://stub.invalid/v1");
        body.put("model", modelName);
        body.put("contextWindow", 128000);
        body.put("apiKey", "test-key");
        HttpResponse<String> resp = send("POST", "/api/v1/llm-profiles", body, admin);
        assertThat(resp.statusCode()).as(resp.body()).isEqualTo(200);
        return JSON.readTree(resp.body()).path("id").asLong();
    }

    private long createAgent(String admin, long profileId) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "性能测试 Agent " + System.nanoTime());
        body.put("category", "测试");
        body.put("icon", "⏱️");
        body.put("systemPrompt", "你是性能测试 Agent");
        body.put("modelProfileId", profileId);
        HttpResponse<String> created = send("POST", "/api/v1/agent-profiles", body, admin);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).path("id").asLong();
    }

    private long createSession(String admin, long agentId) throws Exception {
        HttpResponse<String> created = send("POST", "/api/v1/sessions",
                Map.of("title", "性能测试会话 " + System.nanoTime(), "agentProfileId", agentId), admin);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).path("id").asLong();
    }

    private long startRun(String admin, long sessionId) throws Exception {
        HttpResponse<String> started = send("POST", "/api/v1/sessions/" + sessionId + "/runs",
                Map.of("content", "perf"), admin);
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
