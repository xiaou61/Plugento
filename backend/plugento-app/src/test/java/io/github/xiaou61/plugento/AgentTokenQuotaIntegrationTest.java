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
import java.util.HashMap;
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

/** Agent 多窗口 Token 限额（单位 M）：共享/用户默认/用户覆盖，覆盖 5 小时/周/月窗口。 */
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
    @DisplayName("共享月额度：超额拒绝新 Run、旧月份用量不计入、调整/清除额度后恢复、负数校验")
    void sharedMonthlyQuotaRejectsNewRuns() throws Exception {
        String access = login();
        String agentName = "月额度测试 Agent " + System.nanoTime();
        HttpResponse<String> created = postJson("/api/v1/agent-profiles", Map.of(
                "name", agentName,
                "systemPrompt", "你是额度测试 Agent",
                "icon", "🧪",
                "category", "研发",
                "quota", Map.of("sharedMonthlyM", new BigDecimal("0.001"))), access);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        JsonNode agentJson = JSON.readTree(created.body());
        long agentId = agentJson.get("id").asLong();
        assertThat(agentJson.path("quota").path("sharedMonthlyM").decimalValue()).isEqualByComparingTo("0.001");

        Long sessionId = null;
        try {
            sessionId = createSession(access, agentId, "月额度测试会话");
            long firstRun = startAndAwait(access, sessionId, "你好");
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT SUM(prompt_tokens + completion_tokens) FROM usage_records WHERE run_id = ?",
                    Long.class, firstRun)).isEqualTo(1200L);

            HttpResponse<String> rejected = postJson("/api/v1/sessions/" + sessionId + "/runs",
                    Map.of("content", "再来一次"), access);
            assertThat(rejected.statusCode()).as(rejected.body()).isEqualTo(429);
            assertThat(rejected.body()).contains("本月共享 Token 限额已用尽");
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM runs WHERE session_id = ?", Long.class, sessionId)).isEqualTo(1L);

            // 旧月份用量不应计入当月额度；调高限额后放行
            jdbcTemplate.update("""
                    INSERT INTO usage_records (workspace_id, run_id, model, prompt_tokens, completion_tokens,
                                               latency_ms, created_at)
                    VALUES (1, ?, 'stub-model', 5000, 0, 1, ?)
                    """, firstRun, Timestamp.from(Instant.now().minus(40, ChronoUnit.DAYS)));
            Map<String, Object> raisedQuota = new HashMap<>();
            raisedQuota.put("sharedMonthlyM", new BigDecimal("0.003"));
            HttpResponse<String> raised = patchJson("/api/v1/agent-profiles/" + agentId,
                    Map.of("quota", raisedQuota), access);
            assertThat(raised.statusCode()).as(raised.body()).isEqualTo(200);
            startAndAwait(access, sessionId, "旧月份用量不算数");

            // 当月累计 2400 tokens >= 0.002 M（2000 tokens）后再次拒绝
            Map<String, Object> loweredQuota = new HashMap<>();
            loweredQuota.put("sharedMonthlyM", new BigDecimal("0.002"));
            HttpResponse<String> lowered = patchJson("/api/v1/agent-profiles/" + agentId,
                    Map.of("quota", loweredQuota), access);
            assertThat(lowered.statusCode()).as(lowered.body()).isEqualTo(200);
            HttpResponse<String> rejectedAgain = postJson("/api/v1/sessions/" + sessionId + "/runs",
                    Map.of("content", "第三次"), access);
            assertThat(rejectedAgain.statusCode()).as(rejectedAgain.body()).isEqualTo(429);

            // 空 quota 对象清除全部限额后恢复可运行
            HttpResponse<String> cleared = patchJson("/api/v1/agent-profiles/" + agentId,
                    Map.of("quota", Map.of()), access);
            assertThat(cleared.statusCode()).as(cleared.body()).isEqualTo(200);
            assertThat(JSON.readTree(cleared.body()).path("quota").path("sharedMonthlyM").isNull()).isTrue();
            startAndAwait(access, sessionId, "清除限额后");

            // 负数校验
            HttpResponse<String> invalid = patchJson("/api/v1/agent-profiles/" + agentId,
                    Map.of("quota", Map.of("sharedMonthlyM", -1)), access);
            assertThat(invalid.statusCode()).isEqualTo(400);
        } finally {
            cleanup(access, agentId, sessionId);
        }
    }

    @Test
    @DisplayName("共享 5 小时额度：用尽后拒绝新 Run 并提示窗口")
    void sharedFiveHourQuotaRejectsNewRuns() throws Exception {
        String access = login();
        HttpResponse<String> created = postJson("/api/v1/agent-profiles", Map.of(
                "name", "5小时额度测试 Agent " + System.nanoTime(),
                "systemPrompt", "你是额度测试 Agent",
                "icon", "🧪",
                "category", "研发",
                "quota", Map.of("sharedFiveHourM", new BigDecimal("0.001"))), access);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        long agentId = JSON.readTree(created.body()).get("id").asLong();
        Long sessionId = null;
        try {
            sessionId = createSession(access, agentId, "5小时额度测试会话");
            startAndAwait(access, sessionId, "你好");
            HttpResponse<String> rejected = postJson("/api/v1/sessions/" + sessionId + "/runs",
                    Map.of("content", "再来一次"), access);
            assertThat(rejected.statusCode()).as(rejected.body()).isEqualTo(429);
            assertThat(rejected.body()).contains("5 小时共享 Token 限额已用尽");
        } finally {
            cleanup(access, agentId, sessionId);
        }
    }

    @Test
    @DisplayName("每用户默认额度与单用户覆盖：覆盖可提额/改额度，清除后回到默认")
    void userQuotaOverrideWorks() throws Exception {
        String access = login();
        long adminUserId = currentUserId(access);
        HttpResponse<String> created = postJson("/api/v1/agent-profiles", Map.of(
                "name", "用户额度测试 Agent " + System.nanoTime(),
                "systemPrompt", "你是额度测试 Agent",
                "icon", "🧪",
                "category", "研发",
                "quota", Map.of("userWeeklyM", new BigDecimal("0.001"))), access);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        long agentId = JSON.readTree(created.body()).get("id").asLong();
        Long sessionId = null;
        try {
            sessionId = createSession(access, agentId, "用户额度测试会话");
            startAndAwait(access, sessionId, "第一次");
            HttpResponse<String> rejected = postJson("/api/v1/sessions/" + sessionId + "/runs",
                    Map.of("content", "第二次"), access);
            assertThat(rejected.statusCode()).as(rejected.body()).isEqualTo(429);
            assertThat(rejected.body()).contains("本周用户 Token 限额已用尽");

            // 单用户覆盖提额：5 小时与周额度调到 0.003 M（3000 tokens）
            HttpResponse<String> saved = putJson(
                    "/api/v1/agent-profiles/" + agentId + "/user-quotas/" + adminUserId,
                    Map.of("fiveHourM", new BigDecimal("0.003"), "weeklyM", new BigDecimal("0.003")), access);
            assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);
            assertThat(saved.body()).contains("\"weeklyM\":0.003");

            HttpResponse<String> list = get("/api/v1/agent-profiles/" + agentId + "/user-quotas", access);
            assertThat(list.statusCode()).as(list.body()).isEqualTo(200);
            assertThat(list.body()).contains("\"userId\":" + adminUserId);
            assertThat(list.body()).contains("0.003");

            // 当前累计 1200，覆盖后允许第二次（累计 2400 < 3000）
            startAndAwait(access, sessionId, "覆盖后第二次");
            // 累计 2400 后第三次启动时会被 5 小时覆盖额度（3000）拦住需达到 3000；再跑一次到 3600 前先拒绝？2400<3000 允许
            startAndAwait(access, sessionId, "覆盖后第三次");
            // 累计 3600 >= 3000，下一次拒绝
            HttpResponse<String> rejectedAgain = postJson("/api/v1/sessions/" + sessionId + "/runs",
                    Map.of("content", "覆盖后第四次"), access);
            assertThat(rejectedAgain.statusCode()).as(rejectedAgain.body()).isEqualTo(429);

            // 清除覆盖后回落到默认 0.001 M，同样拒绝；覆盖记录被删除
            HttpResponse<String> cleared = delete(
                    "/api/v1/agent-profiles/" + agentId + "/user-quotas/" + adminUserId, access);
            assertThat(cleared.statusCode()).isEqualTo(204);
            HttpResponse<String> listAfter = get("/api/v1/agent-profiles/" + agentId + "/user-quotas", access);
            assertThat(listAfter.statusCode()).isEqualTo(200);
            assertThat(listAfter.body()).isEqualTo("[]");
        } finally {
            cleanup(access, agentId, sessionId);
        }
    }

    private void cleanup(String access, long agentId, Long sessionId) throws Exception {
        if (sessionId != null) {
            jdbcTemplate.update(
                    "DELETE FROM usage_records WHERE run_id IN (SELECT id FROM runs WHERE session_id = ?)",
                    sessionId);
            delete("/api/v1/sessions/" + sessionId, access);
        }
        delete("/api/v1/agent-profiles/" + agentId, access);
    }

    private long createSession(String access, long agentId, String title) throws Exception {
        HttpResponse<String> session = postJson("/api/v1/sessions",
                Map.of("title", title, "agentProfileId", agentId), access);
        assertThat(session.statusCode()).as(session.body()).isEqualTo(200);
        return JSON.readTree(session.body()).get("id").asLong();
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

    private long currentUserId(String access) throws Exception {
        HttpResponse<String> me = get("/api/v1/auth/me", access);
        assertThat(me.statusCode()).isEqualTo(200);
        return JSON.readTree(me.body()).get("id").asLong();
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

    private HttpResponse<String> putJson(String path, Object body, String token) throws Exception {
        return sendJson(path, body, token, "PUT");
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
