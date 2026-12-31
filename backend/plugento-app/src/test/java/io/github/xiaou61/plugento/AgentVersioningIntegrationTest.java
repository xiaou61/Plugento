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

/** Agent 版本化与发布门禁（ADR-0096）：自动版本快照、diff、评测门禁发布、灰度、回滚与审计。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class AgentVersioningIntegrationTest {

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
        cleanup();
        slotRegistry.register(SlotType.MODEL_PROVIDER, "ver-test-stub", ModelProvider.class,
                new ModelProvider() {
                    @Override
                    public void stream(ModelRequest request, ModelEndpoint endpoint, Consumer<ModelChunk> onChunk) {
                        String last = "";
                        for (int i = request.messages().size() - 1; i >= 0; i--) {
                            if ("user".equals(request.messages().get(i).role())) {
                                last = request.messages().get(i).content() == null ? ""
                                        : request.messages().get(i).content();
                                break;
                            }
                        }
                        String reply = last.contains("say good") ? "GOOD answer" : "BAD answer";
                        onChunk.accept(new ModelChunk(reply, List.of(), true, 12, 6));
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
        jdbcTemplate.update("DELETE FROM agent_profile_versions WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM agent_profiles WHERE workspace_id = 1 AND name LIKE 'VerProbe-%'");
    }

    @Test
    @DisplayName("版本化：创建生成 v1、更新生成 v2、diff、评测门禁发布、灰度设置、回滚恢复配置并生成新版本")
    void versioningFlow() throws Exception {
        String admin = login();
        assertThat(send("PUT", "/api/v1/admin/settings",
                Map.of("values", Map.of("features.eval", true)), admin).statusCode()).isEqualTo(200);
        HttpResponse<String> agentResp = send("POST", "/api/v1/agent-profiles",
                Map.of("name", "VerProbe-Agent", "category", "测试", "systemPrompt", "v1 prompt"), admin);
        assertThat(agentResp.statusCode()).as(agentResp.body()).isEqualTo(200);
        long agentId = JSON.readTree(agentResp.body()).path("id").asLong();
        long failDatasetId = 0;
        long passDatasetId = 0;
        try {
            JsonNode release = release(admin, agentId);
            assertThat(release.path("publishedVersionNo").asInt()).isEqualTo(1);
            assertThat(release.path("latestVersionNo").asInt()).isEqualTo(1);
            assertThat(release.path("canaryPercent").asInt()).isZero();

            JsonNode versions = listVersions(admin, agentId);
            assertThat(versions.path("total").asInt()).isEqualTo(1);
            JsonNode first = versions.path("items").get(0);
            assertThat(first.path("versionNo").asInt()).isEqualTo(1);
            assertThat(first.path("published").asBoolean()).isTrue();
            assertThat(first.path("changeNote").asText()).isEqualTo("创建 Agent");

            HttpResponse<String> updated = send("PATCH", "/api/v1/agent-profiles/" + agentId,
                    Map.of("systemPrompt", "v2 prompt", "description", "第二版"), admin);
            assertThat(updated.statusCode()).as(updated.body()).isEqualTo(200);
            versions = listVersions(admin, agentId);
            assertThat(versions.path("total").asInt()).isEqualTo(2);
            assertThat(versions.path("items").get(0).path("versionNo").asInt()).isEqualTo(2);
            assertThat(versions.path("items").get(0).path("published").asBoolean()).isFalse();
            assertThat(versions.path("items").get(1).path("versionNo").asInt()).isEqualTo(1);

            JsonNode v1 = JSON.readTree(send("GET", "/api/v1/agent-profiles/" + agentId + "/versions/1",
                    null, admin).body());
            assertThat(v1.path("snapshotJson").asText()).contains("v1 prompt");
            JsonNode v2 = JSON.readTree(send("GET", "/api/v1/agent-profiles/" + agentId + "/versions/2",
                    null, admin).body());
            assertThat(v2.path("snapshotJson").asText()).contains("v2 prompt");
            assertThat(send("GET", "/api/v1/agent-profiles/" + agentId + "/versions/99", null, admin).statusCode())
                    .isEqualTo(404);

            HttpResponse<String> diffResp = send("GET",
                    "/api/v1/agent-profiles/" + agentId + "/versions/diff?from=1&to=2", null, admin);
            assertThat(diffResp.statusCode()).as(diffResp.body()).isEqualTo(200);
            JsonNode diff = JSON.readTree(diffResp.body());
            assertThat(diff.path("fromVersionNo").asInt()).isEqualTo(1);
            assertThat(diff.path("toVersionNo").asInt()).isEqualTo(2);
            boolean promptChanged = false;
            boolean descChanged = false;
            for (JsonNode change : diff.path("changes")) {
                if ("systemPrompt".equals(change.path("field").asText())) {
                    promptChanged = true;
                    assertThat(change.path("fromValue").asText()).isEqualTo("v1 prompt");
                    assertThat(change.path("toValue").asText()).isEqualTo("v2 prompt");
                }
                if ("description".equals(change.path("field").asText())) {
                    descChanged = true;
                }
            }
            assertThat(promptChanged).isTrue();
            assertThat(descChanged).isTrue();

            // 发布门禁：未运行评测的评测集拒绝发布
            failDatasetId = createDataset(admin, agentId, "Ver Gate Fail");
            addCase(admin, failDatasetId, Map.of("name", "失败用例", "input", "say bad",
                    "expected", "GOOD", "matchMode", "CONTAINS"));
            HttpResponse<String> premature = send("POST", "/api/v1/agent-profiles/" + agentId + "/publish",
                    Map.of("versionNo", 2, "gateDatasetId", failDatasetId), admin);
            assertThat(premature.statusCode()).isEqualTo(400);
            assertThat(premature.body()).contains("尚未运行评测");

            awaitEvalRun(admin, failDatasetId);
            HttpResponse<String> failedGate = send("POST", "/api/v1/agent-profiles/" + agentId + "/publish",
                    Map.of("versionNo", 2, "gateDatasetId", failDatasetId), admin);
            assertThat(failedGate.statusCode()).isEqualTo(400);
            assertThat(failedGate.body()).contains("未全部通过");

            // 通过门禁的评测集允许发布
            passDatasetId = createDataset(admin, agentId, "Ver Gate Pass");
            addCase(admin, passDatasetId, Map.of("name", "通过用例", "input", "say good",
                    "expected", "GOOD", "matchMode", "CONTAINS"));
            awaitEvalRun(admin, passDatasetId);
            HttpResponse<String> published = send("POST", "/api/v1/agent-profiles/" + agentId + "/publish",
                    Map.of("versionNo", 2, "gateDatasetId", passDatasetId), admin);
            assertThat(published.statusCode()).as(published.body()).isEqualTo(200);
            assertThat(JSON.readTree(published.body()).path("publishedVersionNo").asInt()).isEqualTo(2);
            assertThat(listVersions(admin, agentId).path("items").get(0).path("published").asBoolean()).isTrue();

            // 灰度设置与校验
            assertThat(send("POST", "/api/v1/agent-profiles/" + agentId + "/canary",
                    Map.of("versionNo", 1, "percent", 101), admin).statusCode()).isEqualTo(400);
            HttpResponse<String> canary = send("POST", "/api/v1/agent-profiles/" + agentId + "/canary",
                    Map.of("versionNo", 1, "percent", 50), admin);
            assertThat(canary.statusCode()).as(canary.body()).isEqualTo(200);
            JsonNode canaryRelease = JSON.readTree(canary.body());
            assertThat(canaryRelease.path("canaryVersionNo").asInt()).isEqualTo(1);
            assertThat(canaryRelease.path("canaryPercent").asInt()).isEqualTo(50);
            JsonNode versionsWithCanary = listVersions(admin, agentId);
            assertThat(versionsWithCanary.path("items").get(1).path("canary").asBoolean()).isTrue();
            HttpResponse<String> closeCanary = send("POST", "/api/v1/agent-profiles/" + agentId + "/canary",
                    Map.of("percent", 0), admin);
            assertThat(closeCanary.statusCode()).as(closeCanary.body()).isEqualTo(200);
            assertThat(JSON.readTree(closeCanary.body()).path("canaryPercent").asInt()).isZero();

            // 回滚：恢复 v1 配置并生成 v3
            HttpResponse<String> rolledBack = send("POST",
                    "/api/v1/agent-profiles/" + agentId + "/versions/1/rollback", Map.of(), admin);
            assertThat(rolledBack.statusCode()).as(rolledBack.body()).isEqualTo(200);
            JsonNode rolled = JSON.readTree(rolledBack.body());
            assertThat(rolled.path("systemPrompt").asText()).isEqualTo("v1 prompt");
            assertThat(rolled.path("description").isNull() || rolled.path("description").isMissingNode()).isTrue();
            JsonNode versionsAfterRollback = listVersions(admin, agentId);
            assertThat(versionsAfterRollback.path("total").asInt()).isEqualTo(3);
            assertThat(versionsAfterRollback.path("items").get(0).path("versionNo").asInt()).isEqualTo(3);
            assertThat(versionsAfterRollback.path("items").get(0).path("changeNote").asText()).isEqualTo("回滚至 v1");
            assertThat(versionsAfterRollback.path("items").get(0).path("published").asBoolean()).isFalse();
            assertThat(release(admin, agentId).path("publishedVersionNo").asInt()).isEqualTo(2);

            // 审计动作
            for (String action : List.of("agent.publish", "agent.canary.update", "agent.rollback")) {
                JsonNode audit = JSON.readTree(send("GET",
                        "/api/v1/admin/audit-logs?page=1&size=10&action=" + action, null, admin).body());
                assertThat(audit.path("items").toString()).contains(action);
            }
        } finally {
            if (passDatasetId > 0) {
                send("DELETE", "/api/v1/admin/eval/datasets/" + passDatasetId, null, admin);
            }
            if (failDatasetId > 0) {
                send("DELETE", "/api/v1/admin/eval/datasets/" + failDatasetId, null, admin);
            }
            send("DELETE", "/api/v1/agent-profiles/" + agentId, null, admin);
        }
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM agent_profile_versions WHERE agent_profile_id = ?", Long.class, agentId))
                .isZero();
    }

    private JsonNode release(String admin, long agentId) throws Exception {
        HttpResponse<String> resp = send("GET", "/api/v1/agent-profiles/" + agentId + "/release", null, admin);
        assertThat(resp.statusCode()).as(resp.body()).isEqualTo(200);
        return JSON.readTree(resp.body());
    }

    private JsonNode listVersions(String admin, long agentId) throws Exception {
        HttpResponse<String> resp = send("GET",
                "/api/v1/agent-profiles/" + agentId + "/versions?page=1&size=20", null, admin);
        assertThat(resp.statusCode()).as(resp.body()).isEqualTo(200);
        return JSON.readTree(resp.body());
    }

    private long createDataset(String admin, long agentId, String name) throws Exception {
        HttpResponse<String> resp = send("POST", "/api/v1/admin/eval/datasets",
                Map.of("name", name, "description", "发布门禁", "agentProfileId", agentId), admin);
        assertThat(resp.statusCode()).as(resp.body()).isEqualTo(200);
        return JSON.readTree(resp.body()).path("id").asLong();
    }

    private void addCase(String admin, long datasetId, Map<String, Object> body) throws Exception {
        HttpResponse<String> resp = send("POST", "/api/v1/admin/eval/datasets/" + datasetId + "/cases", body, admin);
        assertThat(resp.statusCode()).as(resp.body()).isEqualTo(200);
    }

    private void awaitEvalRun(String admin, long datasetId) throws Exception {
        HttpResponse<String> started = send("POST", "/api/v1/admin/eval/datasets/" + datasetId + "/runs",
                Map.of(), admin);
        assertThat(started.statusCode()).as(started.body()).isEqualTo(200);
        long runId = JSON.readTree(started.body()).path("id").asLong();
        long deadline = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < deadline) {
            JsonNode run = JSON.readTree(send("GET", "/api/v1/admin/eval/runs/" + runId, null, admin).body());
            if ("COMPLETED".equals(run.path("status").asText())) {
                return;
            }
            if ("FAILED".equals(run.path("status").asText())) {
                throw new AssertionError("eval run failed: " + run.path("errorMessage").asText());
            }
            Thread.sleep(200);
        }
        throw new AssertionError("评测运行超时");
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
