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

/** 评测中心 2.0（ADR-0095）：LLM Judge / NOT_CONTAINS 匹配、性能基准字段、数据集导出导入与坏例标注队列。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class EvalV2IntegrationTest {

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
        jdbcTemplate.update("DELETE FROM eval_annotations WHERE workspace_id = 1");
        slotRegistry.register(SlotType.MODEL_PROVIDER, "eval2-test-stub", ModelProvider.class,
                new ModelProvider() {
                    @Override
                    public void stream(ModelRequest request, ModelEndpoint endpoint, Consumer<ModelChunk> onChunk) {
                        String system = "";
                        String lastUser = "";
                        for (ChatMessage message : request.messages()) {
                            if ("system".equals(message.role())) {
                                system = message.content() == null ? "" : message.content();
                            }
                            if ("user".equals(message.role())) {
                                lastUser = message.content() == null ? "" : message.content();
                            }
                        }
                        String reply;
                        if (system.contains("评测裁判")) {
                            int marker = lastUser.indexOf("【实际输出】");
                            String actual = marker >= 0 ? lastUser.substring(marker) : lastUser;
                            reply = actual.contains("GOOD") ? "PASS 回答包含 GOOD，符合标准" : "FAIL 回答未包含 GOOD";
                        } else if (lastUser.contains("say good")) {
                            reply = "GOOD answer";
                        } else {
                            reply = "BAD answer";
                        }
                        onChunk.accept(new ModelChunk(reply, List.of(), true, 12, 6));
                    }
                });
    }

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM eval_annotations WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM workspace_settings WHERE workspace_id = 1 AND setting_key = 'features.eval'");
    }

    @Test
    @DisplayName("评测中心 2.0：LLM_JUDGE / NOT_CONTAINS、性能基准字段、导出导入与标注队列 CRUD/认领")
    void evalV2Flow() throws Exception {
        String admin = login();
        assertThat(send("PUT", "/api/v1/admin/settings",
                Map.of("values", Map.of("features.eval", true)), admin).statusCode()).isEqualTo(200);
        HttpResponse<String> agentResp = send("POST", "/api/v1/agent-profiles",
                Map.of("name", "Eval2-Probe-Agent", "category", "测试", "systemPrompt", "你是评测 Agent"), admin);
        assertThat(agentResp.statusCode()).as(agentResp.body()).isEqualTo(200);
        long agentId = JSON.readTree(agentResp.body()).path("id").asLong();
        HttpResponse<String> datasetResp = send("POST", "/api/v1/admin/eval/datasets",
                Map.of("name", "Eval2 回归集", "description", "LLM Judge / NOT_CONTAINS / 标注",
                        "agentProfileId", agentId), admin);
        assertThat(datasetResp.statusCode()).as(datasetResp.body()).isEqualTo(200);
        long datasetId = JSON.readTree(datasetResp.body()).path("id").asLong();
        try {
            addCase(admin, datasetId, Map.of("name", "judge-pass", "input", "say good",
                    "expected", "回答必须包含 GOOD", "matchMode", "LLM_JUDGE"));
            addCase(admin, datasetId, Map.of("name", "judge-fail", "input", "say bad",
                    "expected", "回答必须包含 GOOD", "matchMode", "LLM_JUDGE"));
            addCase(admin, datasetId, Map.of("name", "not-contains", "input", "say bad",
                    "expected", "GOOD", "matchMode", "NOT_CONTAINS"));
            assertThat(send("POST", "/api/v1/admin/eval/datasets/" + datasetId + "/cases",
                    Map.of("name", "bad-mode", "input", "x", "expected", "y", "matchMode", "FUZZY"), admin)
                    .statusCode()).isEqualTo(400);

            HttpResponse<String> started = send("POST", "/api/v1/admin/eval/datasets/" + datasetId + "/runs",
                    Map.of(), admin);
            assertThat(started.statusCode()).as(started.body()).isEqualTo(200);
            long runId = JSON.readTree(started.body()).path("id").asLong();
            JsonNode run = awaitRun(admin, runId);
            assertThat(run.path("status").asText()).as(run.toString()).isEqualTo("COMPLETED");
            assertThat(run.path("totalCases").asInt()).isEqualTo(3);
            assertThat(run.path("passedCases").asInt()).isEqualTo(2);
            assertThat(run.path("p95LatencyMs").isNumber()).isTrue();
            assertThat(run.path("avgTtftMs").isNumber()).isTrue();
            assertThat(run.has("totalCost")).isTrue();
            boolean judgePass = false;
            boolean judgeFail = false;
            boolean notContains = false;
            for (JsonNode result : run.path("results")) {
                String name = result.path("caseName").asText();
                if ("judge-pass".equals(name)) {
                    judgePass = result.path("passed").asBoolean();
                } else if ("judge-fail".equals(name)) {
                    judgeFail = result.path("passed").asBoolean();
                } else if ("not-contains".equals(name)) {
                    notContains = result.path("passed").asBoolean();
                }
            }
            assertThat(judgePass).isTrue();
            assertThat(judgeFail).isFalse();
            assertThat(notContains).isTrue();

            // 导出与导入
            HttpResponse<String> exported = send("GET", "/api/v1/admin/eval/datasets/" + datasetId + "/export",
                    null, admin);
            assertThat(exported.statusCode()).as(exported.body()).isEqualTo(200);
            JsonNode exportBody = JSON.readTree(exported.body());
            assertThat(exportBody.path("dataset").path("name").asText()).isEqualTo("Eval2 回归集");
            assertThat(exportBody.path("cases").size()).isEqualTo(3);

            HttpResponse<String> imported = send("POST", "/api/v1/admin/eval/datasets/" + datasetId + "/import",
                    Map.of("cases", List.of(
                            Map.of("name", "导入-包含", "input", "hello", "expected", "HELLO", "matchMode", "CONTAINS"),
                            Map.of("name", "导入-不包含", "input", "hello", "expected", "BAD", "matchMode", "NOT_CONTAINS"))),
                    admin);
            assertThat(imported.statusCode()).as(imported.body()).isEqualTo(200);
            assertThat(JSON.readTree(imported.body()).size()).isEqualTo(2);
            assertThat(JSON.readTree(send("GET", "/api/v1/admin/eval/datasets/" + datasetId + "/cases",
                    null, admin).body()).size()).isEqualTo(5);
            assertThat(send("POST", "/api/v1/admin/eval/datasets/" + datasetId + "/import",
                    Map.of("cases", List.of(Map.of("input", "x", "expected", "y", "matchMode", "BAD"))), admin)
                    .statusCode()).isEqualTo(400);
            JsonNode importAudit = JSON.readTree(send("GET",
                    "/api/v1/admin/audit-logs?page=1&size=10&action=eval.dataset.import", null, admin).body());
            assertThat(importAudit.path("items").toString()).contains("eval.dataset.import");

            // 坏例标注队列
            HttpResponse<String> created = send("POST", "/api/v1/admin/eval/annotations",
                    Map.of("sourceType", "RUN", "sourceId", 123, "runId", 123, "title", "回答不对",
                            "input", "问题", "actual", "错误回答", "note", "需要改进",
                            "tags", List.of("准确性", "badcase")), admin);
            assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
            JsonNode annotation = JSON.readTree(created.body());
            long annotationId = annotation.path("id").asLong();
            assertThat(annotation.path("status").asText()).isEqualTo("OPEN");
            assertThat(annotation.path("tags").toString()).contains("准确性");

            JsonNode openList = JSON.readTree(send("GET",
                    "/api/v1/admin/eval/annotations?status=OPEN&tag=%E5%87%86%E7%A1%AE%E6%80%A7&page=1&size=10",
                    null, admin).body());
            assertThat(openList.path("items").toString()).contains(String.valueOf(annotationId));

            HttpResponse<String> claimed = send("POST", "/api/v1/admin/eval/annotations/" + annotationId + "/claim",
                    Map.of(), admin);
            assertThat(claimed.statusCode()).as(claimed.body()).isEqualTo(200);
            assertThat(JSON.readTree(claimed.body()).path("status").asText()).isEqualTo("CLAIMED");
            assertThat(JSON.readTree(claimed.body()).path("assigneeId").asLong()).isEqualTo(1);

            HttpResponse<String> updated = send("PUT", "/api/v1/admin/eval/annotations/" + annotationId,
                    Map.of("status", "RESOLVED", "note", "已补回归用例"), admin);
            assertThat(updated.statusCode()).as(updated.body()).isEqualTo(200);
            assertThat(JSON.readTree(updated.body()).path("status").asText()).isEqualTo("RESOLVED");

            assertThat(send("GET", "/api/v1/admin/eval/annotations?status=UNKNOWN", null, admin).statusCode())
                    .isEqualTo(400);
            assertThat(send("POST", "/api/v1/admin/eval/annotations",
                    Map.of("sourceType", "OTHER", "sourceId", 1, "title", "x"), admin).statusCode()).isEqualTo(400);

            assertThat(send("DELETE", "/api/v1/admin/eval/annotations/" + annotationId, null, admin).statusCode())
                    .isEqualTo(204);
            JsonNode afterDelete = JSON.readTree(send("GET",
                    "/api/v1/admin/eval/annotations?page=1&size=10", null, admin).body());
            assertThat(afterDelete.path("total").asLong()).isZero();
            JsonNode annotationAudit = JSON.readTree(send("GET",
                    "/api/v1/admin/audit-logs?page=1&size=10&action=eval.annotation.create", null, admin).body());
            assertThat(annotationAudit.path("items").toString()).contains("eval.annotation.create");
        } finally {
            send("DELETE", "/api/v1/admin/eval/datasets/" + datasetId, null, admin);
            send("DELETE", "/api/v1/agent-profiles/" + agentId, null, admin);
        }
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
