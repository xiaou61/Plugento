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

/** 成本与配额治理（ADR-0093）：模型单价（含缓存 token 计价）、用量成本落库、成本归因报表与预算硬停。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class CostGovernanceIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;

    @Autowired
    SlotRegistry slotRegistry;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM cost_budgets WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM model_prices WHERE workspace_id = 1 AND model_pattern LIKE 'cost-model-%'");
        jdbcTemplate.update("DELETE FROM usage_records WHERE workspace_id = 1 AND model LIKE 'cost-model-%'");
        slotRegistry.register(SlotType.MODEL_PROVIDER, "cost-test-stub", ModelProvider.class,
                new ModelProvider() {
                    @Override
                    public void stream(ModelRequest request, ModelEndpoint endpoint, Consumer<ModelChunk> onChunk) {
                        // prompt=1000 completion=500 cached=200 → 费用 = 800*10/1e6 + 200*1/1e6 + 500*20/1e6 = 0.0182
                        onChunk.accept(new ModelChunk("ok", List.of(), true, 1000, 500, 200));
                    }
                });
    }

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM cost_budgets WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM model_prices WHERE workspace_id = 1 AND model_pattern LIKE 'cost-model-%'");
        jdbcTemplate.update("DELETE FROM usage_records WHERE workspace_id = 1 AND model LIKE 'cost-model-%'");
    }

    @Test
    @DisplayName("成本治理：单价计价（cached token）、用量落库、报表归因、预算超限 429 与解除")
    void costGovernanceFlow() throws Exception {
        String admin = login();
        String model = "cost-model-" + System.nanoTime();
        long profileId = createLlmProfile(admin, model);

        // 单价 CRUD 校验：负数 400、重复 400、通配符模式
        assertThat(send("POST", "/api/v1/admin/cost/prices",
                Map.of("modelPattern", model, "inputPricePerM", -1, "outputPricePerM", 2), admin).statusCode())
                .isEqualTo(400);
        HttpResponse<String> priceResp = send("POST", "/api/v1/admin/cost/prices",
                Map.of("modelPattern", "cost-model-*", "inputPricePerM", 10, "outputPricePerM", 20,
                        "cachedInputPricePerM", 1, "currency", "CNY"), admin);
        assertThat(priceResp.statusCode()).as(priceResp.body()).isEqualTo(200);
        long priceId = JSON.readTree(priceResp.body()).path("id").asLong();
        assertThat(send("POST", "/api/v1/admin/cost/prices",
                Map.of("modelPattern", "cost-model-*", "inputPricePerM", 1, "outputPricePerM", 1), admin)
                .statusCode()).isEqualTo(400);

        long agentId = createAgent(admin, model, profileId);
        long sessionId = createSession(admin, agentId);
        long runId = -1;
        try {
            runId = startRun(admin, sessionId, "hi");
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
            assertThat(record.path("cachedTokens").asInt()).isEqualTo(200);
            assertThat(record.path("currency").asText()).isEqualTo("CNY");
            assertThat(record.path("costAmount").decimalValue()).isEqualByComparingTo("0.0182");

            JsonNode summary = JSON.readTree(send("GET", "/api/v1/admin/usage/summary", null, admin).body());
            assertThat(summary.path("cachedTokens").asLong()).isGreaterThanOrEqualTo(200);
            assertThat(summary.path("totalCost").decimalValue()).isGreaterThanOrEqualTo(new java.math.BigDecimal("0.0182"));

            JsonNode report = JSON.readTree(send("GET", "/api/v1/admin/cost/report?days=30", null, admin).body());
            assertThat(report.path("totalCost").decimalValue())
                    .isGreaterThanOrEqualTo(new java.math.BigDecimal("0.0182"));
            assertThat(report.path("byModel").toString()).contains(model).contains("0.018");
            assertThat(report.path("byAgent").toString()).contains(String.valueOf(agentId));
            assertThat(report.path("byUser").toString()).contains("\"id\":1").contains("管理员");

            // 工作区日预算 0.01 < 已用 0.0182 → 超限 429
            HttpResponse<String> budgetResp = send("POST", "/api/v1/admin/cost/budgets",
                    Map.of("scope", "WORKSPACE", "period", "DAILY", "limitAmount", 0.01), admin);
            assertThat(budgetResp.statusCode()).as(budgetResp.body()).isEqualTo(200);
            long budgetId = JSON.readTree(budgetResp.body()).path("id").asLong();
            JsonNode statuses = JSON.readTree(send("GET", "/api/v1/admin/cost/budgets/status", null, admin).body());
            assertThat(statuses.toString()).contains("\"exceeded\":true").contains("工作区");

            HttpResponse<String> blocked = send("POST", "/api/v1/sessions/" + sessionId + "/runs",
                    Map.of("content", "again"), admin);
            assertThat(blocked.statusCode()).isEqualTo(429);
            assertThat(blocked.body()).contains("成本预算已用尽");

            // 放宽预算后可继续运行；停用预算后不拦截
            assertThat(send("PUT", "/api/v1/admin/cost/budgets/" + budgetId,
                    Map.of("limitAmount", 100), admin).statusCode()).isEqualTo(200);
            long run2 = startRun(admin, sessionId, "again");
            assertThat(awaitRun(admin, run2)).isEqualTo("COMPLETED");

            assertThat(send("DELETE", "/api/v1/admin/cost/budgets/" + budgetId, null, admin).statusCode())
                    .isEqualTo(200);
            JsonNode audit = JSON.readTree(send("GET",
                    "/api/v1/admin/audit-logs?page=1&size=10&action=cost-budget.create", null, admin).body());
            assertThat(audit.path("items").toString()).contains("cost-budget.create");

            // 更新并删除单价
            assertThat(send("PUT", "/api/v1/admin/cost/prices/" + priceId,
                    Map.of("outputPricePerM", 30), admin).statusCode()).isEqualTo(200);
            assertThat(send("DELETE", "/api/v1/admin/cost/prices/" + priceId, null, admin).statusCode())
                    .isEqualTo(200);
        } finally {
            delete("/api/v1/sessions/" + sessionId, admin);
            delete("/api/v1/agent-profiles/" + agentId, admin);
            delete("/api/v1/llm-profiles/" + profileId, admin);
        }
    }

    private long createLlmProfile(String admin, String model) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "成本测试模型 " + System.nanoTime());
        body.put("providerKind", "openai");
        body.put("baseUrl", "http://stub.invalid/v1");
        body.put("model", model);
        body.put("contextWindow", 128000);
        body.put("apiKey", "test-key");
        HttpResponse<String> resp = send("POST", "/api/v1/llm-profiles", body, admin);
        assertThat(resp.statusCode()).as(resp.body()).isEqualTo(200);
        return JSON.readTree(resp.body()).path("id").asLong();
    }

    private long createAgent(String admin, String model, long profileId) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "成本测试 Agent " + System.nanoTime());
        body.put("category", "测试");
        body.put("icon", "💰");
        body.put("systemPrompt", "你是成本测试 Agent");
        body.put("modelProfileId", profileId);
        HttpResponse<String> created = send("POST", "/api/v1/agent-profiles", body, admin);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).path("id").asLong();
    }

    private long createSession(String admin, long agentId) throws Exception {
        HttpResponse<String> created = send("POST", "/api/v1/sessions",
                Map.of("title", "成本测试会话 " + System.nanoTime(), "agentProfileId", agentId), admin);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).path("id").asLong();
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
