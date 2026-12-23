package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.kernel.api.model.ModelChunk;
import io.github.xiaou61.plugento.kernel.api.model.ModelEndpoint;
import io.github.xiaou61.plugento.kernel.api.model.ModelProvider;
import io.github.xiaou61.plugento.kernel.api.model.ModelRequest;
import io.github.xiaou61.plugento.kernel.api.slot.SlotType;
import io.github.xiaou61.plugento.kernel.slot.SlotRegistry;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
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

/** Agent 月 Token 限额（单位 M）：当月用量达到限额后拒绝新 Run，运行中的 Run 不被打断。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class AgentTokenQuotaIntegrationTest {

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

    @BeforeEach
    void registerStubModel() {
        slotRegistry.register(SlotType.MODEL_PROVIDER, "quota-test-stub", ModelProvider.class, new ModelProvider() {
            @Override
            public void stream(ModelRequest request, ModelEndpoint endpoint, Consumer<ModelChunk> onChunk) {
                onChunk.accept(new ModelChunk("完成", List.of(), false, null, null));
                // 每次模型调用固定消耗 1000 prompt + 200 completion = 1200 tokens
                onChunk.accept(new ModelChunk("", List.of(), true, 1000, 200));
            }
        });
    }

    @Test
    @DisplayName("月 Token 限额：超额拒绝新 Run、旧月份用量不计入、调整/清除限额后恢复")
    void monthlyTokenQuotaRejectsNewRuns() throws Exception {
        String access = login();
        String agentName = "限额测试 Agent " + System.nanoTime();
        HttpResponse<String> created = postJson("/api/v1/agent-profiles", Map.of(
                "name", agentName,
                "systemPrompt", "你是限额测试 Agent",
                "icon", "🧪",
                "category", "研发",
                "tokenQuotaM", new BigDecimal("0.001")), access);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        JsonNode agentJson = JSON.readTree(created.body());
        long agentId = agentJson.get("id").asLong();
        assertThat(agentJson.get("tokenQuotaM").decimalValue()).isEqualByComparingTo("0.001");

        Long sessionId = null;
        try {
            HttpResponse<String> session = postJson("/api/v1/sessions",
                    Map.of("title", "限额测试会话", "agentProfileId", agentId), access);
            assertThat(session.statusCode()).as(session.body()).isEqualTo(200);
            sessionId = JSON.readTree(session.body()).get("id").asLong();

            // 第一次运行消耗 1200 tokens，超过 0.001 M（1000 tokens）限额；运行本身正常完成
            long firstRun = startAndAwait(access, sessionId, "你好");
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT SUM(prompt_tokens + completion_tokens) FROM usage_records WHERE run_id = ?",
                    Long.class, firstRun)).isEqualTo(1200L);

            // 已超额：拒绝新的 Run，且不产生新的 Run 记录
            HttpResponse<String> rejected = postJson("/api/v1/sessions/" + sessionId + "/runs",
                    Map.of("content", "再来一次"), access);
            assertThat(rejected.statusCode()).as(rejected.body()).isEqualTo(429);
            assertThat(rejected.body()).contains("本月 Token 限额已用尽");
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM runs WHERE session_id = ?", Long.class, sessionId)).isEqualTo(1L);

            // 旧月份用量不应计入当月额度；调高限额后放行
            jdbcTemplate.update("""
                    INSERT INTO usage_records (workspace_id, run_id, model, prompt_tokens, completion_tokens,
                                               latency_ms, created_at)
                    VALUES (1, ?, 'stub-model', 5000, 0, 1, ?)
                    """, firstRun, Timestamp.from(Instant.now().minus(40, ChronoUnit.DAYS)));
            HttpResponse<String> raised = patchJson("/api/v1/agent-profiles/" + agentId,
                    Map.of("tokenQuotaM", new BigDecimal("0.003")), access);
            assertThat(raised.statusCode()).as(raised.body()).isEqualTo(200);
            startAndAwait(access, sessionId, "旧月份用量不算数");

            // 当月累计 2400 tokens >= 0.002 M（2000 tokens）后再次拒绝
            HttpResponse<String> lowered = patchJson("/api/v1/agent-profiles/" + agentId,
                    Map.of("tokenQuotaM", new BigDecimal("0.002")), access);
            assertThat(lowered.statusCode()).as(lowered.body()).isEqualTo(200);
            HttpResponse<String> rejectedAgain = postJson("/api/v1/sessions/" + sessionId + "/runs",
                    Map.of("content", "第三次"), access);
            assertThat(rejectedAgain.statusCode()).as(rejectedAgain.body()).isEqualTo(429);

            // tokenQuotaM=0 清除限额后恢复可运行
            HttpResponse<String> cleared = patchJson("/api/v1/agent-profiles/" + agentId,
                    Map.of("tokenQuotaM", 0), access);
            assertThat(cleared.statusCode()).as(cleared.body()).isEqualTo(200);
            assertThat(JSON.readTree(cleared.body()).get("tokenQuotaM").isNull()).isTrue();
            startAndAwait(access, sessionId, "清除限额后");

            // 负数校验
            HttpResponse<String> invalid = patchJson("/api/v1/agent-profiles/" + agentId,
                    Map.of("tokenQuotaM", -1), access);
            assertThat(invalid.statusCode()).isEqualTo(400);
        } finally {
            if (sessionId != null) {
                jdbcTemplate.update(
                        "DELETE FROM usage_records WHERE run_id IN (SELECT id FROM runs WHERE session_id = ?)",
                        sessionId);
                delete("/api/v1/sessions/" + sessionId, access);
            }
            delete("/api/v1/agent-profiles/" + agentId, access);
        }
    }

    private long startAndAwait(String access, long sessionId, String content) throws Exception {
        HttpResponse<String> started = postJson("/api/v1/sessions/" + sessionId + "/runs",
                Map.of("content", content), access);
        assertThat(started.statusCode()).as(started.body()).isEqualTo(200);
        long runId = JSON.readTree(started.body()).get("id").asLong();
        long deadline = System.currentTimeMillis() + 20_000;
        String status = "RUNNING";
        while (System.currentTimeMillis() < deadline) {
            HttpResponse<String> response = get("/api/v1/runs/" + runId, access);
            assertThat(response.statusCode()).isEqualTo(200);
            status = JSON.readTree(response.body()).path("status").asText();
            if ("COMPLETED".equals(status) || "FAILED".equals(status) || "CANCELLED".equals(status)) {
                break;
            }
            Thread.sleep(100);
        }
        assertThat(status).isEqualTo("COMPLETED");
        return runId;
    }

    private String login() throws Exception {
        HttpResponse<String> login = postJson("/api/v1/auth/login",
                Map.of("username", "admin", "password", "plugento-dev"), null);
        assertThat(login.statusCode()).isEqualTo(200);
        return login.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private HttpResponse<String> postJson(String path, Object body, String token) throws Exception {
        return sendJson(path, body, token, "POST");
    }

    private HttpResponse<String> patchJson(String path, Object body, String token) throws Exception {
        return sendJson(path, body, token, "PATCH");
    }

    private HttpResponse<String> sendJson(String path, Object body, String token, String method) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        if (token != null) {
            builder.header("Cookie", token);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(20)).GET();
        if (token != null) {
            builder.header("Cookie", token);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> delete(String path, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(20)).DELETE();
        if (token != null) {
            builder.header("Cookie", token);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }
}
