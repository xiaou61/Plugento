package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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

/** 应用包导出/导入（ADR-0082）：Agent + 提示词模板 + 引用它的工作流 往返、模板复用/新建与校验。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class AppPackageIntegrationTest {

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
        jdbcTemplate.update("DELETE FROM workflow_definitions WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM workspace_settings WHERE workspace_id = 1 "
                + "AND setting_key = 'features.workflow'");
        jdbcTemplate.update("DELETE FROM agent_profiles WHERE workspace_id = 1 AND name LIKE '应用包 Agent%'");
    }

    @Test
    @DisplayName("应用包导出/导入：模板复用与新建、工作流 Agent 步骤重映射、审批人清空、校验与模块开关")
    void appPackageRoundTrip() throws Exception {
        String admin = login("admin", "plugento-dev");
        updateSettings(admin, Map.of("features.workflow", true));
        List<Long> workflowIds = new ArrayList<>();
        List<Long> agentIds = new ArrayList<>();
        List<Long> templateIds = new ArrayList<>();
        try {
            String suffix = Long.toString(System.nanoTime(), 36);
            String tplKey = "pkg-tpl-" + suffix;
            HttpResponse<String> tpl = send("POST", "/api/v1/admin/prompts", Map.of(
                    "key", tplKey, "name", "应用包模板", "description", "应用包提示词", "category", "测试",
                    "tags", List.of("pkg"), "content", "你是{{agent_name}}，请回答：{{topic}}",
                    "variables", List.of(Map.of("name", "topic", "label", "主题", "defaultValue", "", "required", false,
                            "description", "")),
                    "changeNote", "init"), admin);
            assertThat(tpl.statusCode()).as(tpl.body()).isEqualTo(200);
            long templateId = JSON.readTree(tpl.body()).path("id").asLong();
            templateIds.add(templateId);

            String agentName = "应用包 Agent " + suffix;
            HttpResponse<String> createdAgent = send("POST", "/api/v1/agent-profiles", Map.of(
                    "name", agentName, "description", "导出源描述", "systemPrompt", "", "category", "测试", "icon", "📦",
                    "skillKeys", List.of(), "promptTemplateId", templateId, "promptVariables", Map.of()), admin);
            assertThat(createdAgent.statusCode()).as(createdAgent.body()).isEqualTo(200);
            long agentId = JSON.readTree(createdAgent.body()).path("id").asLong();
            agentIds.add(agentId);

            String wfName = "应用包工作流 " + suffix;
            HttpResponse<String> wf = send("POST", "/api/v1/admin/workflows", Map.of("name", wfName, "steps", List.of(
                    Map.of("name", "回答", "type", "agent", "agentProfileId", agentId, "prompt", "处理：{{input}}",
                            "timeoutSeconds", 60, "maxRetries", 1),
                    Map.of("name", "人工审批", "type", "approval", "approvalMode", "ANY", "timeoutMinutes", 30))),
                    admin);
            assertThat(wf.statusCode()).as(wf.body()).isEqualTo(200);
            long wfId = JSON.readTree(wf.body()).path("id").asLong();
            workflowIds.add(wfId);

            // 导出：格式/版本/Agent/模板内容/仅引用该 Agent 的工作流（Agent 步骤去 ID、审批人去用户 ID）
            HttpResponse<String> exported = send("GET", "/api/v1/admin/app-packages/" + agentId + "/export", null,
                    admin);
            assertThat(exported.statusCode()).as(exported.body()).isEqualTo(200);
            JsonNode pkg = JSON.readTree(exported.body());
            assertThat(pkg.path("format").asText()).isEqualTo("plugento.app-package");
            assertThat(pkg.path("version").asInt()).isEqualTo(1);
            assertThat(pkg.path("agent").path("name").asText()).isEqualTo(agentName);
            assertThat(pkg.path("agent").path("promptTemplate").path("key").asText()).isEqualTo(tplKey);
            assertThat(pkg.path("agent").path("promptTemplate").path("content").asText()).contains("{{agent_name}}");
            assertThat(pkg.path("workflows").size()).isEqualTo(1);
            assertThat(pkg.path("workflows").get(0).path("name").asText()).isEqualTo(wfName);
            assertThat(pkg.path("workflows").get(0).path("steps").get(0).path("agentProfileId").isNull()).isTrue();

            // 导入（同工作区）：复用已有模板，新建 Agent 与工作流并把 Agent 步骤重映射到新 Agent
            HttpResponse<String> imported = send("POST", "/api/v1/admin/app-packages/import", pkg, admin);
            assertThat(imported.statusCode()).as(imported.body()).isEqualTo(200);
            JsonNode result = JSON.readTree(imported.body());
            long newAgentId = result.path("agent").path("id").asLong();
            agentIds.add(newAgentId);
            assertThat(newAgentId).isNotEqualTo(agentId);
            assertThat(result.path("promptTemplateId").asLong()).isEqualTo(templateId);
            assertThat(result.path("promptTemplateCreated").asBoolean()).isFalse();
            assertThat(result.path("agent").path("name").asText()).isEqualTo(agentName);
            assertThat(result.path("agent").path("description").asText()).isEqualTo("导出源描述");
            assertThat(result.path("agent").path("promptTemplateId").asLong()).isEqualTo(templateId);
            assertThat(result.path("agent").path("enabled").asBoolean()).isTrue();
            assertThat(result.path("agent").path("isDefault").asBoolean()).isFalse();
            assertThat(result.path("agent").path("modelProfileId").isNull()).isTrue();
            assertThat(result.path("workflowIds").size()).isEqualTo(1);
            long newWfId = result.path("workflowIds").get(0).asLong();
            workflowIds.add(newWfId);
            JsonNode newWf = JSON.readTree(send("GET", "/api/v1/admin/workflows/" + newWfId, null, admin).body());
            assertThat(newWf.path("name").asText()).isEqualTo(wfName);
            assertThat(newWf.path("steps").get(0).path("agentProfileId").asLong()).isEqualTo(newAgentId);
            assertThat(newWf.path("steps").get(0).path("timeoutSeconds").asInt()).isEqualTo(60);
            assertThat(newWf.path("steps").get(0).path("maxRetries").asInt()).isEqualTo(1);
            assertThat(newWf.path("steps").get(1).path("approvalMode").asText()).isEqualTo("ANY");
            assertThat(newWf.path("steps").get(1).path("timeoutMinutes").asInt()).isEqualTo(30);
            assertThat(newWf.path("steps").get(1).path("approverUserIds").size()).isZero();

            // 导入到新模板 key：创建的新模板成为线上版本并绑定到新 Agent
            String newKey = "pkg-tpl-new-" + suffix;
            JsonNode exAgent = pkg.path("agent");
            JsonNode exTpl = exAgent.path("promptTemplate");
            Map<String, Object> tplMap = new LinkedHashMap<>();
            tplMap.put("key", newKey);
            tplMap.put("name", exTpl.path("name").asText());
            tplMap.put("description", exTpl.path("description").isNull() ? null : exTpl.path("description").asText());
            tplMap.put("category", exTpl.path("category").asText());
            tplMap.put("tags", List.of("pkg"));
            tplMap.put("content", exTpl.path("content").asText());
            tplMap.put("variables", exTpl.path("variables"));
            Map<String, Object> agentMap = new LinkedHashMap<>();
            agentMap.put("name", "应用包 Agent 导入版 " + suffix);
            agentMap.put("description", "导出源描述");
            agentMap.put("systemPrompt", "");
            agentMap.put("icon", "📦");
            agentMap.put("category", "测试");
            agentMap.put("skillKeys", List.of());
            agentMap.put("runtimeKind", "NATIVE");
            agentMap.put("promptTemplate", tplMap);
            Map<String, Object> pkg2 = new LinkedHashMap<>();
            pkg2.put("format", "plugento.app-package");
            pkg2.put("version", 1);
            pkg2.put("exportedAt", pkg.path("exportedAt").asText());
            pkg2.put("agent", agentMap);
            pkg2.put("workflows", pkg.path("workflows"));
            HttpResponse<String> imported2 = send("POST", "/api/v1/admin/app-packages/import", pkg2, admin);
            assertThat(imported2.statusCode()).as(imported2.body()).isEqualTo(200);
            JsonNode result2 = JSON.readTree(imported2.body());
            assertThat(result2.path("promptTemplateCreated").asBoolean()).isTrue();
            long createdTemplateId = result2.path("promptTemplateId").asLong();
            templateIds.add(createdTemplateId);
            assertThat(createdTemplateId).isNotEqualTo(templateId);
            assertThat(result2.path("agent").path("promptTemplateId").asLong()).isEqualTo(createdTemplateId);
            agentIds.add(result2.path("agent").path("id").asLong());
            for (JsonNode idNode : result2.path("workflowIds")) {
                workflowIds.add(idNode.asLong());
            }
            JsonNode createdTemplate = JSON.readTree(
                    send("GET", "/api/v1/admin/prompts/" + createdTemplateId, null, admin).body());
            assertThat(createdTemplate.path("key").asText()).isEqualTo(newKey);
            assertThat(createdTemplate.path("publishedContent").asText()).contains("{{agent_name}}");

            // 校验失败与模块开关
            assertThat(send("POST", "/api/v1/admin/app-packages/import",
                    Map.of("format", "bad", "version", 1), admin).statusCode()).isEqualTo(400);
            assertThat(send("POST", "/api/v1/admin/app-packages/import",
                    Map.of("format", "plugento.app-package", "version", 2), admin).statusCode()).isEqualTo(400);
            assertThat(send("POST", "/api/v1/admin/app-packages/import",
                    Map.of("format", "plugento.app-package", "version", 1), admin).statusCode()).isEqualTo(400);
            updateSettings(admin, Map.of("features.workflow", false));
            HttpResponse<String> disabled = send("POST", "/api/v1/admin/app-packages/import", pkg, admin);
            assertThat(disabled.statusCode()).isEqualTo(400);
            assertThat(disabled.body()).contains("工作流模块未启用");
            updateSettings(admin, Map.of("features.workflow", true));
        } finally {
            for (Long wf : workflowIds) {
                try {
                    send("DELETE", "/api/v1/admin/workflows/" + wf, null, admin);
                } catch (Exception ignored) {
                    // 清理失败不影响断言
                }
            }
            for (Long agent : agentIds) {
                try {
                    send("DELETE", "/api/v1/agent-profiles/" + agent, null, admin);
                } catch (Exception ignored) {
                    // 清理失败不影响断言
                }
            }
            for (Long template : templateIds) {
                try {
                    send("DELETE", "/api/v1/admin/prompts/" + template, null, admin);
                } catch (Exception ignored) {
                    // 清理失败不影响断言
                }
            }
        }
    }

    private void updateSettings(String admin, Map<String, Object> values) throws Exception {
        HttpResponse<String> response = send("PUT", "/api/v1/admin/settings", Map.of("values", values), admin);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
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
