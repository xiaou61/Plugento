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

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class EvalIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;

    @Autowired
    SlotRegistry slotRegistry;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @BeforeEach
    void setup() {
        cleanup();
        slotRegistry.register(SlotType.MODEL_PROVIDER, "test-eval-stub", ModelProvider.class, new ModelProvider() {
            @Override
            public void stream(ModelRequest request, ModelEndpoint endpoint, Consumer<ModelChunk> onChunk) {
                String last = "";
                List<ChatMessage> messages = request.messages();
                for (int i = messages.size() - 1; i >= 0; i--) {
                    if ("user".equals(messages.get(i).role())) {
                        last = messages.get(i).content() == null ? "" : messages.get(i).content();
                        break;
                    }
                }
                String reply;
                if (last.contains("exact-case")) {
                    reply = "OK";
                } else if (last.contains("regex-case")) {
                    reply = "订单号 A-12345 已创建";
                } else if (last.contains("other-case")) {
                    reply = "其他回复";
                } else {
                    reply = "没有命中";
                }
                onChunk.accept(new ModelChunk(reply, List.of(), true, 3, 3));
            }
        });
    }

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM eval_results WHERE run_id IN (SELECT id FROM eval_runs WHERE workspace_id = 1)");
        jdbcTemplate.update("DELETE FROM eval_runs WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM eval_cases WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM eval_datasets WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM workspace_settings WHERE workspace_id = 1 AND setting_key = 'features.eval'");
        jdbcTemplate.update("DELETE FROM agent_profiles WHERE workspace_id = 1 AND name LIKE 'EvalProbe-%'");
    }

    @Test
    @DisplayName("评测中心：评测集/用例 CRUD，逐用例发起真实 Run 并按 CONTAINS/EXACT/REGEX 统计通过率")
    void evalDatasetRunFlow() throws Exception {
        String admin = login();
        assertThat(send("PUT", "/api/v1/admin/settings", Map.of("values", Map.of("features.eval", true)), admin)
                .statusCode()).isEqualTo(200);
        HttpResponse<String> agentResp = send("POST", "/api/v1/agent-profiles",
                Map.of("name", "EvalProbe-Agent", "category", "测试", "systemPrompt", "你是评测 Agent"), admin);
        assertThat(agentResp.statusCode()).as(agentResp.body()).isEqualTo(200);
        long agentId = JSON.readTree(agentResp.body()).path("id").asLong();

        HttpResponse<String> datasetResp = send("POST", "/api/v1/admin/eval/datasets",
                Map.of("name", "回归集", "description", "基础匹配测试", "agentProfileId", agentId), admin);
        assertThat(datasetResp.statusCode()).as(datasetResp.body()).isEqualTo(200);
        long datasetId = JSON.readTree(datasetResp.body()).path("id").asLong();

        addCase(admin, datasetId, Map.of("name", "包含", "input", "other-case", "expected", "其他", "matchMode", "CONTAINS"));
        addCase(admin, datasetId, Map.of("name", "精确", "input", "exact-case", "expected", "OK", "matchMode", "EXACT"));
        addCase(admin, datasetId, Map.of("name", "正则", "input", "regex-case", "expected", "A-\\d{5}", "matchMode", "REGEX"));
        addCase(admin, datasetId, Map.of("name", "失败", "input", "other-case", "expected", "不会出现", "matchMode", "CONTAINS"));

        HttpResponse<String> listCases = send("GET", "/api/v1/admin/eval/datasets/" + datasetId + "/cases", null, admin);
        assertThat(JSON.readTree(listCases.body()).size()).isEqualTo(4);

        HttpResponse<String> started = send("POST", "/api/v1/admin/eval/datasets/" + datasetId + "/runs", Map.of(), admin);
        assertThat(started.statusCode()).as(started.body()).isEqualTo(200);
        long runId = JSON.readTree(started.body()).path("id").asLong();
        JsonNode run = awaitRun(admin, runId);
        assertThat(run.path("status").asText()).as(run.toString()).isEqualTo("COMPLETED");
        assertThat(run.path("totalCases").asInt()).isEqualTo(4);
        assertThat(run.path("passedCases").asInt()).isEqualTo(3);
        assertThat(run.path("results").size()).isEqualTo(4);
        assertThat(run.path("avgLatencyMs").isNumber()).isTrue();
        int passed = 0;
        for (JsonNode result : run.path("results")) {
            if (result.path("passed").asBoolean()) {
                passed++;
            }
        }
        assertThat(passed).isEqualTo(3);

        // 清理会话：评测运行完成后不应遗留评测会话
        Integer sessions = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sessions WHERE workspace_id = 1 AND title LIKE '评测「%'", Integer.class);
        assertThat(sessions).isZero();

        // 关闭模块 → 404
        send("PUT", "/api/v1/admin/settings", Map.of("values", Map.of("features.eval", false)), admin);
        assertThat(send("GET", "/api/v1/admin/eval/datasets?page=1&size=10", null, admin).statusCode()).isEqualTo(404);
    }

    private void addCase(String admin, long datasetId, Map<String, Object> body) throws Exception {
        HttpResponse<String> resp = send("POST", "/api/v1/admin/eval/datasets/" + datasetId + "/cases", body, admin);
        assertThat(resp.statusCode()).as(resp.body()).isEqualTo(200);
    }

    private JsonNode awaitRun(String admin, long runId) throws Exception {
        long deadline = System.currentTimeMillis() + 30_000;
        JsonNode last = null;
        while (System.currentTimeMillis() < deadline) {
            HttpResponse<String> resp = send("GET", "/api/v1/admin/eval/runs/" + runId, null, admin);
            assertThat(resp.statusCode()).as(resp.body()).isEqualTo(200);
            last = JSON.readTree(resp.body());
            if ("COMPLETED".equals(last.path("status").asText())) {
                return last;
            }
            if ("FAILED".equals(last.path("status").asText())) {
                throw new AssertionError("eval run failed: " + last.path("errorMessage").asText());
            }
            Thread.sleep(200);
        }
        throw new AssertionError("评测运行超时：" + (last == null ? "无" : last.toString()));
    }

    private String login() throws Exception {
        HttpResponse<String> login = send("POST", "/api/v1/auth/login",
                Map.of("username", "admin", "password", "plugento-dev"), null);
        assertThat(login.statusCode()).isEqualTo(200);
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
