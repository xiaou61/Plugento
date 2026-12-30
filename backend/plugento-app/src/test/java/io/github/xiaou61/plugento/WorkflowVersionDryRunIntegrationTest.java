package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 工作流 2.0（ADR-0077）：定义版本历史/回滚与试运行 dry-run。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class WorkflowVersionDryRunIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM workflow_run_steps WHERE run_id IN "
                + "(SELECT id FROM workflow_runs WHERE workspace_id = 1)");
        jdbcTemplate.update("DELETE FROM workflow_runs WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM workflow_definition_versions WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM workflow_definitions WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM workspace_settings WHERE workspace_id = 1 "
                + "AND setting_key = 'features.workflow'");
        jdbcTemplate.update("DELETE FROM agent_profiles WHERE workspace_id = 1 AND name LIKE '版本测试 Agent %'");
    }

    @Test
    @DisplayName("工作流版本历史/回滚与试运行：创建/更新/回滚追加版本、回滚恢复旧提示词、dry-run 渲染不落库与校验")
    void workflowVersionsAndDryRun() throws Exception {
        String admin = login("admin", "plugento-dev");
        updateSettings(admin, Map.of("features.workflow", true));
        long agentId = createAgent(admin, "版本测试 Agent");
        long adminId = jdbcTemplate.queryForObject("SELECT id FROM users WHERE username = 'admin'", Long.class);
        long workflowId = -1;
        try {
            String v1Name = "版本测试工作流 " + System.nanoTime();
            Map<String, Object> v1AgentStep = Map.of("name", "第一步", "type", "agent", "agentProfileId", agentId,
                    "prompt", "旧提示词 {{input}} / {{agent_name}}");
            Map<String, Object> v1ApprovalStep = Map.of("name", "人工审批", "type", "approval",
                    "approvalMode", "ANY", "timeoutMinutes", 30);
            HttpResponse<String> created = send("POST", "/api/v1/admin/workflows",
                    Map.of("name", v1Name, "steps", List.of(v1AgentStep, v1ApprovalStep)), admin);
            assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
            workflowId = JSON.readTree(created.body()).path("id").asLong();

            // 创建即版本 1
            JsonNode versions1 = JSON.readTree(send("GET",
                    "/api/v1/admin/workflows/" + workflowId + "/versions?page=1&size=10", null, admin).body());
            assertThat(versions1.path("total").asLong()).isEqualTo(1);
            assertThat(versions1.path("items").get(0).path("versionNo").asInt()).isEqualTo(1);
            assertThat(versions1.path("items").get(0).path("name").asText()).isEqualTo(v1Name);
            assertThat(versions1.path("items").get(0).path("steps").get(0).path("prompt").asText())
                    .contains("旧提示词");

            // 更新为 v2（会签 + 新提示词 + 新名称）
            String v2Name = v1Name + " v2";
            Map<String, Object> v2AgentStep = Map.of("name", "第一步", "type", "agent", "agentProfileId", agentId,
                    "prompt", "新提示词 {{input}}");
            Map<String, Object> v2ApprovalStep = Map.of("name", "人工审批", "type", "approval",
                    "approvalMode", "ALL", "approverUserIds", List.of(adminId), "timeoutMinutes", 10);
            HttpResponse<String> updated = send("PUT", "/api/v1/admin/workflows/" + workflowId,
                    Map.of("name", v2Name, "steps", List.of(v2AgentStep, v2ApprovalStep)), admin);
            assertThat(updated.statusCode()).as(updated.body()).isEqualTo(200);
            JsonNode versions2 = JSON.readTree(send("GET",
                    "/api/v1/admin/workflows/" + workflowId + "/versions?page=1&size=10", null, admin).body());
            assertThat(versions2.path("total").asLong()).isEqualTo(2);
            assertThat(versions2.path("items").get(0).path("versionNo").asInt()).isEqualTo(2);
            assertThat(versions2.path("items").get(0).path("steps").get(0).path("prompt").asText())
                    .contains("新提示词");
            JsonNode page2 = JSON.readTree(send("GET",
                    "/api/v1/admin/workflows/" + workflowId + "/versions?page=2&size=1", null, admin).body());
            assertThat(page2.path("items").size()).isEqualTo(1);
            assertThat(page2.path("items").get(0).path("versionNo").asInt()).isEqualTo(1);

            // 回滚到 v1：恢复旧名称与旧提示词，并追加版本 3；不存在的版本 404
            HttpResponse<String> rolled = send("POST",
                    "/api/v1/admin/workflows/" + workflowId + "/versions/1/rollback", Map.of(), admin);
            assertThat(rolled.statusCode()).as(rolled.body()).isEqualTo(200);
            JsonNode rolledView = JSON.readTree(rolled.body());
            assertThat(rolledView.path("name").asText()).isEqualTo(v1Name);
            assertThat(rolledView.path("steps").get(0).path("prompt").asText()).contains("旧提示词");
            assertThat(rolledView.path("steps").get(1).path("approvalMode").asText()).isEqualTo("ANY");
            assertThat(rolledView.path("steps").get(1).path("approverUserIds").size()).isZero();
            JsonNode versions3 = JSON.readTree(send("GET",
                    "/api/v1/admin/workflows/" + workflowId + "/versions?page=1&size=10", null, admin).body());
            assertThat(versions3.path("total").asLong()).isEqualTo(3);
            assertThat(versions3.path("items").get(0).path("versionNo").asInt()).isEqualTo(3);
            assertThat(versions3.path("items").get(0).path("steps").get(0).path("prompt").asText())
                    .contains("旧提示词");
            assertThat(send("POST", "/api/v1/admin/workflows/" + workflowId + "/versions/99/rollback", Map.of(),
                    admin).statusCode()).isEqualTo(404);

            // 试运行：渲染 Agent 提示词与审批说明，不创建会话/运行、不写 workflow_runs
            long runsBefore = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM workflow_runs WHERE workflow_id = ?",
                    Long.class, workflowId);
            long sessionsBefore = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM sessions WHERE workspace_id = 1",
                    Long.class);
            HttpResponse<String> dry = send("POST", "/api/v1/admin/workflows/" + workflowId + "/dry-run",
                    Map.of("input", "季度报告"), admin);
            assertThat(dry.statusCode()).as(dry.body()).isEqualTo(200);
            JsonNode dryView = JSON.readTree(dry.body());
            assertThat(dryView.path("workflowId").asLong()).isEqualTo(workflowId);
            assertThat(dryView.path("steps").size()).isEqualTo(2);
            JsonNode dryAgent = dryView.path("steps").get(0);
            assertThat(dryAgent.path("type").asText()).isEqualTo("agent");
            assertThat(dryAgent.path("renderedPrompt").asText()).contains("旧提示词 季度报告")
                    .contains("版本测试 Agent");
            assertThat(dryAgent.path("note").asText()).contains("不调用模型");
            JsonNode dryApproval = dryView.path("steps").get(1);
            assertThat(dryApproval.path("type").asText()).isEqualTo("approval");
            assertThat(dryApproval.path("renderedPrompt").isNull()).isTrue();
            assertThat(dryApproval.path("note").asText()).contains("ANY").contains("未指定审批人")
                    .contains("超时 30 分钟自动拒绝");
            assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM workflow_runs WHERE workflow_id = ?",
                    Long.class, workflowId)).isEqualTo(runsBefore);
            assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM sessions WHERE workspace_id = 1",
                    Long.class)).isEqualTo(sessionsBefore);

            // dry-run 校验
            assertThat(send("POST", "/api/v1/admin/workflows/" + workflowId + "/dry-run",
                    Map.of("input", " "), admin).statusCode()).isEqualTo(400);
            assertThat(send("POST", "/api/v1/admin/workflows/" + workflowId + "/dry-run",
                    Map.of("input", "x".repeat(8001)), admin).statusCode()).isEqualTo(400);
            assertThat(send("POST", "/api/v1/admin/workflows/999999999/dry-run",
                    Map.of("input", "x"), admin).statusCode()).isEqualTo(404);
            assertThat(send("GET", "/api/v1/admin/workflows/999999999/versions", null, admin).statusCode())
                    .isEqualTo(404);

            // 审计：回滚与试运行留痕
            long deadline = System.currentTimeMillis() + 5000;
            while (System.currentTimeMillis() < deadline) {
                Long count = jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM audit_logs WHERE action IN ('workflow.rollback','workflow.dry-run') "
                                + "AND target_type = 'workflow' AND target_id = ?", Long.class,
                        String.valueOf(workflowId));
                if (count != null && count >= 4) {
                    break;
                }
                Thread.sleep(100);
            }
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM audit_logs WHERE action = 'workflow.rollback' AND target_id = ?", Long.class,
                    String.valueOf(workflowId))).isGreaterThanOrEqualTo(1);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM audit_logs WHERE action = 'workflow.dry-run' AND target_id = ?", Long.class,
                    String.valueOf(workflowId))).isGreaterThanOrEqualTo(1);
        } finally {
            if (workflowId > 0) {
                send("DELETE", "/api/v1/admin/workflows/" + workflowId, null, admin);
            }
            send("DELETE", "/api/v1/agent-profiles/" + agentId, null, admin);
        }
    }

    private void updateSettings(String admin, Map<String, Object> values) throws Exception {
        HttpResponse<String> response = send("PUT", "/api/v1/admin/settings", Map.of("values", values), admin);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    }

    private long createAgent(String admin, String name) throws Exception {
        HttpResponse<String> created = send("POST", "/api/v1/agent-profiles",
                Map.of("name", name + " " + System.nanoTime(), "category", "测试", "systemPrompt", "你是测试 Agent"),
                admin);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).get("id").asLong();
    }

    private String login(String username, String password) throws Exception {
        HttpResponse<String> login = send("POST", "/api/v1/auth/login",
                Map.of("username", username, "password", password), null);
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
