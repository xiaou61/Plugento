package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.kernel.api.admin.PromptTemplateApi;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
class PromptTemplateIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;

    @Autowired
    PromptTemplateApi promptTemplateApi;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    @Test
    @DisplayName("提示词模板库：变量 / 片段引用 / 版本发布与恢复 / 绑定校验 / 引用保护 / 运行时渲染")
    void promptTemplateLibraryFlow() throws Exception {
        String token = login();
        List<Long> templateIds = new ArrayList<>();
        List<Long> agentIds = new ArrayList<>();
        long workflowId = 0;
        long taskId = 0;
        long triggerId = 0;
        try {
            // 1. 创建含必填变量的共享片段模板
            long sharedId = createTemplate(token, templateIds, Map.of(
                    "key", "shared-rules",
                    "name", "统一输出规则",
                    "category", "通用",
                    "tags", List.of("规则", "输出"),
                    "content", "统一规则：使用 {{language}} 输出。",
                    "variables", List.of(variable("language", "输出语言", null, true))));
            JsonNode sharedNode = JSON.readTree(send("GET", "/api/v1/admin/prompts/" + sharedId, null, token).body());
            assertThat(sharedNode.get("currentVersion").asInt()).isEqualTo(1);
            assertThat(sharedNode.get("publishedVersion").asInt()).isEqualTo(1);
            assertThat(sharedNode.get("publishedContent").asText()).isEqualTo("统一规则：使用 {{language}} 输出。");

            // 校验：不存在的片段引用 / 自引用 / 保留变量名 / 重复 Key
            Map<String, Object> badInclude = new LinkedHashMap<>();
            badInclude.put("key", "bad-include");
            badInclude.put("name", "坏引用");
            badInclude.put("content", "前缀 {{> missing-template}}");
            HttpResponse<String> missingInclude = send("POST", "/api/v1/admin/prompts", badInclude, token);
            assertThat(missingInclude.statusCode()).isEqualTo(400);
            assertThat(missingInclude.body()).contains("引用的提示词模板不存在");

            Map<String, Object> selfInclude = new LinkedHashMap<>();
            selfInclude.put("key", "self-include");
            selfInclude.put("name", "自引用");
            selfInclude.put("content", "{{> self-include}}");
            HttpResponse<String> selfResp = send("POST", "/api/v1/admin/prompts", selfInclude, token);
            assertThat(selfResp.statusCode()).isEqualTo(400);
            assertThat(selfResp.body()).contains("不能引用自身");

            Map<String, Object> reservedVar = new LinkedHashMap<>();
            reservedVar.put("key", "reserved-var");
            reservedVar.put("name", "保留变量");
            reservedVar.put("content", "{{date}}");
            reservedVar.put("variables", List.of(variable("date", "日期", null, false)));
            assertThat(send("POST", "/api/v1/admin/prompts", reservedVar, token).statusCode()).isEqualTo(400);

            Map<String, Object> duplicateKey = new LinkedHashMap<>();
            duplicateKey.put("key", "shared-rules");
            duplicateKey.put("name", "重复");
            duplicateKey.put("content", "重复 key");
            assertThat(send("POST", "/api/v1/admin/prompts", duplicateKey, token).statusCode()).isEqualTo(400);

            // 2. 创建周报模板并编辑出草稿 v2（引用共享片段 + 内置变量 date）
            long weeklyId = createTemplate(token, templateIds, Map.of(
                    "key", "weekly-summary",
                    "name", "周报助手",
                    "category", "办公",
                    "description", "按团队生成周报",
                    "content", "请为 {{team}} 生成周报。",
                    "variables", List.of(variable("team", "团队", "研发部", false))));
            Map<String, Object> weeklyUpdate = new LinkedHashMap<>();
            weeklyUpdate.put("content", "请为 {{team}} 生成周报。\n{{> shared-rules}}\n日期：{{date}}");
            weeklyUpdate.put("variables", List.of(variable("team", "团队", "研发部", false)));
            weeklyUpdate.put("changeNote", "接入统一规则片段");
            weeklyUpdate.put("key", "renamed-key");
            HttpResponse<String> keyChange = send("PATCH", "/api/v1/admin/prompts/" + weeklyId, weeklyUpdate, token);
            assertThat(keyChange.statusCode()).isEqualTo(400);
            assertThat(keyChange.body()).contains("Key 创建后不可修改");
            weeklyUpdate.remove("key");
            HttpResponse<String> patched = send("PATCH", "/api/v1/admin/prompts/" + weeklyId, weeklyUpdate, token);
            assertThat(patched.statusCode()).isEqualTo(200);
            JsonNode patchedNode = JSON.readTree(patched.body());
            assertThat(patchedNode.get("currentVersion").asInt()).isEqualTo(2);
            assertThat(patchedNode.get("publishedVersion").asInt()).isEqualTo(1);
            assertThat(patchedNode.get("content").asText()).contains("{{> shared-rules}}");
            assertThat(patchedNode.get("publishedContent").asText()).isEqualTo("请为 {{team}} 生成周报。");

            // 版本历史：v2 草稿、v1 线上
            HttpResponse<String> versionsResp = send("GET",
                    "/api/v1/admin/prompts/" + weeklyId + "/versions?page=1&size=10", null, token);
            assertThat(versionsResp.statusCode()).isEqualTo(200);
            JsonNode versions = JSON.readTree(versionsResp.body());
            assertThat(versions.get("total").asInt()).isEqualTo(2);
            assertThat(versions.get("items").get(0).get("versionNo").asInt()).isEqualTo(2);
            assertThat(versions.get("items").get(0).get("published").asBoolean()).isFalse();
            assertThat(versions.get("items").get(0).get("changeNote").asText()).isEqualTo("接入统一规则片段");
            assertThat(versions.get("items").get(1).get("versionNo").asInt()).isEqualTo(1);
            assertThat(versions.get("items").get(1).get("published").asBoolean()).isTrue();

            // 发布 v2 → 线上切换为 v2
            HttpResponse<String> published = send("POST",
                    "/api/v1/admin/prompts/" + weeklyId + "/versions/2/publish", null, token);
            assertThat(published.statusCode()).isEqualTo(200);
            assertThat(JSON.readTree(published.body()).get("publishedVersion").asInt()).isEqualTo(2);

            // 3. 试渲染：嵌套片段 + 变量值 + 默认值 + 内置 context
            Map<String, Object> preview = new LinkedHashMap<>();
            preview.put("content", "{{> weekly-summary}}");
            preview.put("variables", List.of());
            preview.put("values", Map.of("team", "市场部", "language", "中文"));
            preview.put("context", Map.of("date", "2026-12-29"));
            HttpResponse<String> previewResp = send("POST", "/api/v1/admin/prompts/preview", preview, token);
            assertThat(previewResp.statusCode()).isEqualTo(200);
            JsonNode previewNode = JSON.readTree(previewResp.body());
            assertThat(previewNode.get("rendered").asText())
                    .contains("请为 市场部 生成周报").contains("使用 中文 输出").contains("日期：2026-12-29");
            assertThat(previewNode.get("unresolved").size()).isZero();

            // 试渲染：缺少必填变量时保留占位符并上报
            Map<String, Object> missingPreview = new LinkedHashMap<>();
            missingPreview.put("content", "{{> shared-rules}} 你好 {{nickname}}");
            missingPreview.put("values", Map.of());
            HttpResponse<String> missingPreviewResp = send("POST", "/api/v1/admin/prompts/preview", missingPreview, token);
            assertThat(missingPreviewResp.statusCode()).isEqualTo(200);
            JsonNode missingNode = JSON.readTree(missingPreviewResp.body());
            assertThat(missingNode.get("rendered").asText()).contains("{{language}}").contains("{{nickname}}");
            assertThat(missingNode.get("unresolved").toString()).contains("language").contains("nickname");

            // 4. 恢复 v1 为新的草稿 v3（线上仍为 v2）
            HttpResponse<String> restored = send("POST",
                    "/api/v1/admin/prompts/" + weeklyId + "/versions/1/restore", null, token);
            assertThat(restored.statusCode()).isEqualTo(200);
            JsonNode restoredNode = JSON.readTree(restored.body());
            assertThat(restoredNode.get("currentVersion").asInt()).isEqualTo(3);
            assertThat(restoredNode.get("publishedVersion").asInt()).isEqualTo(2);
            assertThat(restoredNode.get("content").asText()).isEqualTo("请为 {{team}} 生成周报。");

            // 再编辑回引用共享片段的草稿 v4（供后续引用列表检查片段引用）
            HttpResponse<String> reInclude = send("PATCH", "/api/v1/admin/prompts/" + weeklyId,
                    Map.of("content", "请为 {{team}} 生成周报。\n{{> shared-rules}}"), token);
            assertThat(reInclude.statusCode()).isEqualTo(200);
            assertThat(JSON.readTree(reInclude.body()).get("currentVersion").asInt()).isEqualTo(4);

            // 运行时渲染：versionNo=null 走线上 v2；固定 v3 走恢复后的旧内容
            String liveRendered = promptTemplateApi.renderTemplate(1L, weeklyId, null,
                    Map.of("language", "English"), Map.of("date", "2026-01-01"));
            assertThat(liveRendered).contains("使用 English 输出").contains("日期：2026-01-01");
            String pinnedRendered = promptTemplateApi.renderTemplate(1L, weeklyId, 3, Map.of(), Map.of());
            assertThat(pinnedRendered).isEqualTo("请为 研发部 生成周报。");

            // 5. Agent 绑定：缺必填变量报错；绑定成功后视图回填；清除引用需有自定义提示词
            Map<String, Object> missingVarAgent = new LinkedHashMap<>();
            missingVarAgent.put("name", "缺变量 Agent");
            missingVarAgent.put("runtimeKind", "NATIVE");
            missingVarAgent.put("systemPrompt", "");
            missingVarAgent.put("promptTemplateId", sharedId);
            HttpResponse<String> missingVarResp = send("POST", "/api/v1/agent-profiles", missingVarAgent, token);
            assertThat(missingVarResp.statusCode()).isEqualTo(400);
            assertThat(missingVarResp.body()).contains("缺少必填变量");

            HttpResponse<String> agentResp = send("POST", "/api/v1/agent-profiles", Map.of(
                    "name", "规则引用 Agent",
                    "category", "通用",
                    "runtimeKind", "NATIVE",
                    "systemPrompt", "",
                    "promptTemplateId", sharedId,
                    "promptVariables", Map.of("language", "中文")), token);
            assertThat(agentResp.statusCode()).as(agentResp.body()).isEqualTo(200);
            JsonNode agentNode = JSON.readTree(agentResp.body());
            long agentId = agentNode.get("id").asLong();
            agentIds.add(agentId);
            assertThat(agentNode.get("promptTemplateId").asLong()).isEqualTo(sharedId);
            assertThat(agentNode.get("promptVariables").get("language").asText()).isEqualTo("中文");
            assertThat(agentNode.path("promptVersionNo").isNull()).isTrue();

            HttpResponse<String> clearWithoutPrompt = send("PATCH", "/api/v1/agent-profiles/" + agentId,
                    Map.of("promptTemplateId", 0), token);
            assertThat(clearWithoutPrompt.statusCode()).isEqualTo(400);
            HttpResponse<String> cleared = send("PATCH", "/api/v1/agent-profiles/" + agentId,
                    Map.of("promptTemplateId", 0, "systemPrompt", "自定义系统提示词"), token);
            assertThat(cleared.statusCode()).isEqualTo(200);
            assertThat(JSON.readTree(cleared.body()).path("promptTemplateId").isNull()).isTrue();

            // 另建一个引用了共享片段的 Agent（上面那个已改回自定义提示词）
            HttpResponse<String> refAgentResp = send("POST", "/api/v1/agent-profiles", Map.of(
                    "name", "引用列表 Agent",
                    "category", "通用",
                    "runtimeKind", "NATIVE",
                    "systemPrompt", "",
                    "promptTemplateId", sharedId,
                    "promptVariables", Map.of("language", "中文")), token);
            assertThat(refAgentResp.statusCode()).as(refAgentResp.body()).isEqualTo(200);
            agentIds.add(JSON.readTree(refAgentResp.body()).get("id").asLong());

            // 6. 定时任务 / Webhook / 工作流引用同一模板
            HttpResponse<String> sessionResp = send("POST", "/api/v1/sessions",
                    Map.of("title", "提示词引用测试"), token);
            assertThat(sessionResp.statusCode()).isEqualTo(200);
            long sessionId = JSON.readTree(sessionResp.body()).get("id").asLong();

            Map<String, Object> taskInput = new LinkedHashMap<>();
            taskInput.put("name", "模板定时任务");
            taskInput.put("sessionId", sessionId);
            taskInput.put("cronExpression", "0 9 * * * *");
            taskInput.put("prompt", "");
            taskInput.put("promptTemplateId", sharedId);
            taskInput.put("promptVariables", Map.of("language", "中文"));
            HttpResponse<String> taskResp = send("POST", "/api/v1/admin/scheduled-tasks", taskInput, token);
            assertThat(taskResp.statusCode()).isEqualTo(200);
            JsonNode taskNode = JSON.readTree(taskResp.body());
            taskId = taskNode.get("id").asLong();
            assertThat(taskNode.get("promptTemplateId").asLong()).isEqualTo(sharedId);
            assertThat(taskNode.get("promptVariables").get("language").asText()).isEqualTo("中文");

            Map<String, Object> missingTaskInput = new LinkedHashMap<>(taskInput);
            missingTaskInput.put("name", "缺变量定时任务");
            missingTaskInput.put("promptVariables", Map.of());
            HttpResponse<String> missingTask = send("POST", "/api/v1/admin/scheduled-tasks", missingTaskInput, token);
            assertThat(missingTask.statusCode()).isEqualTo(400);
            assertThat(missingTask.body()).contains("缺少必填变量");

            Map<String, Object> webhookInput = new LinkedHashMap<>();
            webhookInput.put("name", "模板 Webhook");
            webhookInput.put("sessionId", sessionId);
            webhookInput.put("prompt", "");
            webhookInput.put("promptTemplateId", sharedId);
            webhookInput.put("promptVariables", Map.of("language", "中文"));
            HttpResponse<String> webhookResp = send("POST", "/api/v1/admin/webhook-triggers", webhookInput, token);
            assertThat(webhookResp.statusCode()).isEqualTo(200);
            JsonNode webhookNode = JSON.readTree(webhookResp.body());
            triggerId = webhookNode.get("trigger").get("id").asLong();
            assertThat(webhookNode.get("trigger").get("promptTemplateId").asLong()).isEqualTo(sharedId);

            HttpResponse<String> enableWorkflow = send("PUT", "/api/v1/admin/settings",
                    Map.of("values", Map.of("features.workflow", true)), token);
            assertThat(enableWorkflow.statusCode()).as(enableWorkflow.body()).isEqualTo(200);
            HttpResponse<String> workflowResp = send("POST", "/api/v1/admin/workflows", Map.of(
                    "name", "提示词引用工作流",
                    "steps", List.of(Map.of(
                            "name", "第一步",
                            "type", "agent",
                            "agentProfileId", agentId,
                            "prompt", "{{input}}\n{{> shared-rules}}"))), token);
            assertThat(workflowResp.statusCode()).isEqualTo(200);
            workflowId = JSON.readTree(workflowResp.body()).get("id").asLong();

            // 7. 引用列表覆盖五类引用，删除被拦截
            HttpResponse<String> refsResp = send("GET",
                    "/api/v1/admin/prompts/" + sharedId + "/references", null, token);
            assertThat(refsResp.statusCode()).isEqualTo(200);
            JsonNode refs = JSON.readTree(refsResp.body());
            String refsText = refs.toString();
            assertThat(refsText).contains("AGENT").contains("引用列表 Agent")
                    .contains("SCHEDULED_TASK").contains("模板定时任务")
                    .contains("WEBHOOK").contains("模板 Webhook")
                    .contains("PROMPT_TEMPLATE").contains("周报助手")
                    .contains("WORKFLOW").contains("提示词引用工作流");

            HttpResponse<String> deleteBlocked = send("DELETE", "/api/v1/admin/prompts/" + sharedId, null, token);
            assertThat(deleteBlocked.statusCode()).isEqualTo(400);
            assertThat(deleteBlocked.body()).contains("仍被引用");

            // 8. 列表筛选 & 绑定选项
            HttpResponse<String> keywordPage = send("GET",
                    "/api/v1/admin/prompts?page=1&size=10&keyword=周报", null, token);
            assertThat(keywordPage.statusCode()).isEqualTo(200);
            JsonNode keywordNode = JSON.readTree(keywordPage.body());
            assertThat(keywordNode.get("total").asInt()).isEqualTo(1);
            assertThat(keywordNode.get("items").get(0).get("key").asText()).isEqualTo("weekly-summary");

            HttpResponse<String> categoryPage = send("GET",
                    "/api/v1/admin/prompts?page=1&size=10&category=办公", null, token);
            assertThat(categoryPage.statusCode()).isEqualTo(200);
            JsonNode categoryNode = JSON.readTree(categoryPage.body());
            assertThat(categoryNode.get("total").asInt()).isEqualTo(1);
            assertThat(categoryNode.get("items").get(0).get("key").asText()).isEqualTo("weekly-summary");

            HttpResponse<String> optionsResp = send("GET", "/api/v1/admin/prompts/options", null, token);
            assertThat(optionsResp.statusCode()).isEqualTo(200);
            assertThat(optionsResp.body()).contains("weekly-summary").contains("shared-rules").contains("language");

            // 9. 内置模板：列表与安装（再删掉，保持工作区干净）
            HttpResponse<String> builtinResp = send("GET", "/api/v1/admin/prompts/builtin", null, token);
            assertThat(builtinResp.statusCode()).isEqualTo(200);
            assertThat(builtinResp.body()).contains("general-assistant").contains("customer-service");
            HttpResponse<String> installed = send("POST",
                    "/api/v1/admin/prompts/builtin/general-assistant/install", null, token);
            assertThat(installed.statusCode()).isEqualTo(200);
            long builtinId = JSON.readTree(installed.body()).get("id").asLong();
            templateIds.add(builtinId);
            assertThat(JSON.readTree(installed.body()).get("publishedVersion").asInt()).isEqualTo(1);
            HttpResponse<String> reinstall = send("POST",
                    "/api/v1/admin/prompts/builtin/general-assistant/install", null, token);
            assertThat(reinstall.statusCode()).isEqualTo(400);
        } finally {
            if (workflowId > 0) {
                send("DELETE", "/api/v1/admin/workflows/" + workflowId, null, token);
            }
            if (triggerId > 0) {
                send("DELETE", "/api/v1/admin/webhook-triggers/" + triggerId, null, token);
            }
            if (taskId > 0) {
                send("DELETE", "/api/v1/admin/scheduled-tasks/" + taskId, null, token);
            }
            for (long agentId : agentIds) {
                send("DELETE", "/api/v1/agent-profiles/" + agentId, null, token);
            }
            for (long templateId : templateIds) {
                jdbcTemplate.update("DELETE FROM prompt_template_versions WHERE template_id = ?", templateId);
                jdbcTemplate.update("DELETE FROM prompt_templates WHERE id = ?", templateId);
            }
            jdbcTemplate.update("DELETE FROM workspace_settings WHERE workspace_id = 1 "
                    + "AND setting_key = 'features.workflow'");
        }
    }

    private static Map<String, Object> variable(String name, String label, String defaultValue, boolean required) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("name", name);
        map.put("label", label);
        map.put("defaultValue", defaultValue);
        map.put("required", required);
        map.put("description", "");
        return map;
    }

    private long createTemplate(String token, List<Long> templateIds, Map<String, Object> input) throws Exception {
        HttpResponse<String> response = send("POST", "/api/v1/admin/prompts", input, token);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        long id = JSON.readTree(response.body()).get("id").asLong();
        templateIds.add(id);
        return id;
    }

    private long createAgent(String token, List<Long> agentIds, Map<String, Object> input) throws Exception {
        HttpResponse<String> response = send("POST", "/api/v1/agent-profiles", input, token);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        long id = JSON.readTree(response.body()).get("id").asLong();
        agentIds.add(id);
        return id;
    }

    private String login() throws Exception {
        HttpResponse<String> response = send("POST", "/api/v1/auth/login",
                Map.of("username", "admin", "password", "plugento-dev"), null);
        assertThat(response.statusCode()).isEqualTo(200);
        String setCookie = response.headers().firstValue("Set-Cookie").orElseThrow();
        return setCookie.split(";", 2)[0];
    }

    private HttpResponse<String> send(String method, String path, Object body, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(20));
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

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }
}
