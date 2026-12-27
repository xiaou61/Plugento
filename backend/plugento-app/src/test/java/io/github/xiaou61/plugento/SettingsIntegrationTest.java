package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.kernel.api.core.ToolDescriptor;
import io.github.xiaou61.plugento.kernel.tool.ToolRegistry;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
class SettingsIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    ToolRegistry toolRegistry;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    @BeforeEach
    @AfterEach
    void cleanupSettings() {
        jdbcTemplate.update("""
                DELETE FROM workspace_settings WHERE workspace_id = 1 AND (
                  setting_key LIKE 'features.%' OR setting_key LIKE 'knowledge.%'
                  OR setting_key LIKE 'memory.%' OR setting_key LIKE 'webhook.%'
                  OR setting_key LIKE 'wecom.%' OR setting_key LIKE 'intent.%')
                """);
    }

    @Test
    @DisplayName("系统设置：白名单与范围校验、运行时开关联动能力清单与接口、审计与恢复默认")
    void settingsFlow() throws Exception {
        String adminToken = login();

        HttpResponse<String> initial = send("GET", "/api/v1/admin/settings", null, adminToken);
        assertThat(initial.statusCode()).isEqualTo(200);
        assertThat(initial.body())
                .contains("features.knowledge", "features.wecom-channel", "features.code-sandbox", "features.intent",
                        "features.workflow",
                        "intent.clarify", "intent.shadow", "intent.maxClarifyQuestions",
                        "intent.fastPath", "intent.embeddingRoute",
                        "knowledge.topK",
                        "memory.summaryThreshold", "webhook.rateLimitPerMin", "wecom.confirmTimeoutSeconds")
                .contains("功能开关", "知识库与记忆", "触发与渠道", "意图与澄清")
                .doesNotContain("intent.minConfidence")
                .contains("\"defaultValue\":5");
        JsonNode initialView = JSON.readTree(initial.body());
        assertThat(item(initialView, "knowledge.topK").path("value").asInt()).isEqualTo(5);
        assertThat(item(initialView, "features.knowledge").path("value").asBoolean()).isFalse();
        assertThat(item(initialView, "features.code-sandbox").path("value").asBoolean()).isFalse();
        assertThat(item(initialView, "features.intent").path("value").asBoolean()).isFalse();
        assertThat(item(initialView, "features.workflow").path("value").asBoolean()).isFalse();
        assertThat(item(initialView, "intent.clarify").path("value").asBoolean()).isFalse();
        assertThat(item(initialView, "intent.shadow").path("value").asBoolean()).isFalse();
        assertThat(item(initialView, "intent.fastPath").path("value").asBoolean()).isFalse();
        assertThat(item(initialView, "intent.embeddingRoute").path("value").asBoolean()).isFalse();
        assertThat(item(initialView, "intent.maxClarifyQuestions").path("value").asInt()).isEqualTo(1);
        assertThat(item(initialView, "knowledge.topK").path("overridden").asBoolean()).isFalse();

        // 默认关闭：能力清单不含模块，对应接口 404
        assertThat(send("GET", "/api/v1/capabilities", null, adminToken).body())
                .doesNotContain("\"knowledge\"").doesNotContain("\"wecom-channel\"")
                .doesNotContain("\"code-sandbox\"").doesNotContain("\"intent\"");
        assertThat(send("GET", "/api/v1/admin/knowledge-bases", null, adminToken).statusCode()).isEqualTo(404);
        assertThat(send("GET", "/api/v1/memory", null, adminToken).statusCode()).isEqualTo(404);
        assertThat(send("GET", "/api/v1/admin/wecom-channels", null, adminToken).statusCode()).isEqualTo(404);
        assertThat(toolRegistry.listDescriptors(1L, null)).extracting(ToolDescriptor::name)
                .doesNotContain("knowledge_search", "memory_save", "python_run", "ask_user_question");

        // 校验：范围、未知 key、交叉字段，且失败不产生部分写入
        assertThat(send("PUT", "/api/v1/admin/settings",
                Map.of("values", Map.of("knowledge.topK", 99)), adminToken).statusCode()).isEqualTo(400);
        assertThat(send("PUT", "/api/v1/admin/settings",
                Map.of("values", Map.of("not.exists", 1)), adminToken).statusCode()).isEqualTo(400);
        assertThat(send("PUT", "/api/v1/admin/settings",
                Map.of("values", Map.of("memory.keepRecent", 6, "memory.summaryThreshold", 6)),
                adminToken).statusCode()).isEqualTo(400);
        assertThat(send("PUT", "/api/v1/admin/settings",
                Map.of("values", Map.of("knowledge.chunkMaxChars", 300, "knowledge.chunkOverlap", 300)),
                adminToken).statusCode()).isEqualTo(400);
        // intent.minConfidence 已按 ADR-0044 废弃并移出白名单：按未知 key 拒绝
        assertThat(send("PUT", "/api/v1/admin/settings",
                Map.of("values", Map.of("intent.minConfidence", 70)), adminToken).statusCode()).isEqualTo(400);
        assertThat(send("PUT", "/api/v1/admin/settings",
                Map.of("values", Map.of("intent.maxClarifyQuestions", 0)), adminToken).statusCode()).isEqualTo(400);
        assertThat(send("PUT", "/api/v1/admin/settings",
                Map.of("values", Map.of("intent.maxClarifyQuestions", 4)), adminToken).statusCode()).isEqualTo(400);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM workspace_settings WHERE workspace_id = 1", Long.class)).isZero();

        // 启用模块并改参数：即时生效，无需重启
        Map<String, Object> update = new LinkedHashMap<>();
        update.put("features.knowledge", true);
        update.put("features.wecom-channel", true);
        update.put("features.code-sandbox", true);
        update.put("features.intent", true);
        update.put("intent.clarify", true);
        update.put("intent.shadow", true);
        update.put("intent.fastPath", true);
        update.put("intent.embeddingRoute", true);
        update.put("intent.maxClarifyQuestions", 2);
        update.put("knowledge.topK", 3);
        HttpResponse<String> updated = send("PUT", "/api/v1/admin/settings", Map.of("values", update), adminToken);
        assertThat(updated.statusCode()).isEqualTo(200);
        JsonNode updatedView = JSON.readTree(updated.body());
        assertThat(item(updatedView, "features.knowledge").path("value").asBoolean()).isTrue();
        assertThat(item(updatedView, "features.knowledge").path("overridden").asBoolean()).isTrue();
        assertThat(item(updatedView, "knowledge.topK").path("value").asInt()).isEqualTo(3);
        assertThat(item(updatedView, "knowledge.topK").path("overridden").asBoolean()).isTrue();

        HttpResponse<String> caps = send("GET", "/api/v1/capabilities", null, adminToken);
        assertThat(caps.body()).contains("\"knowledge\"").contains("\"wecom-channel\"").contains("\"code-sandbox\"")
                .contains("\"intent\"");
        assertThat(item(updatedView, "intent.shadow").path("value").asBoolean()).isTrue();
        assertThat(item(updatedView, "intent.clarify").path("value").asBoolean()).isTrue();
        assertThat(item(updatedView, "intent.fastPath").path("value").asBoolean()).isTrue();
        assertThat(item(updatedView, "intent.embeddingRoute").path("value").asBoolean()).isTrue();
        assertThat(item(updatedView, "intent.maxClarifyQuestions").path("value").asInt()).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE action = 'settings.update' AND success = 1 "
                        + "AND changes_json LIKE '%features.intent%'", Long.class)).isPositive();
        assertThat(send("GET", "/api/v1/admin/knowledge-bases", null, adminToken).statusCode()).isEqualTo(200);
        assertThat(send("GET", "/api/v1/memory", null, adminToken).statusCode()).isEqualTo(200);
        assertThat(send("GET", "/api/v1/admin/wecom-channels", null, adminToken).statusCode()).isEqualTo(200);
        assertThat(toolRegistry.listDescriptors(1L, null)).extracting(ToolDescriptor::name)
                .contains("knowledge_search", "memory_save", "python_run", "ask_user_question");
        assertThat(toolRegistry.listDescriptors(1L, List.of())).extracting(ToolDescriptor::name)
                .contains("knowledge_search", "memory_save", "python_run", "ask_user_question");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE action = 'settings.update' AND success = 1 "
                        + "AND changes_json LIKE '%knowledge.topK%'", Long.class)).isPositive();

        // 单独关闭知识库：只影响该模块，企业微信与意图澄清仍启用
        assertThat(send("PUT", "/api/v1/admin/settings",
                Map.of("values", Map.of("features.knowledge", false)), adminToken).statusCode()).isEqualTo(200);
        assertThat(send("GET", "/api/v1/capabilities", null, adminToken).body())
                .doesNotContain("\"knowledge\"").contains("\"wecom-channel\"").contains("\"intent\"");
        assertThat(send("GET", "/api/v1/admin/knowledge-bases", null, adminToken).statusCode()).isEqualTo(404);
        assertThat(send("GET", "/api/v1/memory", null, adminToken).statusCode()).isEqualTo(404);
        assertThat(toolRegistry.listDescriptors(1L, null)).extracting(ToolDescriptor::name)
                .doesNotContain("knowledge_search", "memory_save").contains("python_run", "ask_user_question");
        HttpResponse<String> reset = send("POST", "/api/v1/admin/settings/reset",
                Map.of("keys", List.of("knowledge.topK", "features.wecom-channel")), adminToken);
        assertThat(reset.statusCode()).isEqualTo(200);
        JsonNode resetView = JSON.readTree(reset.body());
        assertThat(item(resetView, "knowledge.topK").path("value").asInt()).isEqualTo(5);
        assertThat(item(resetView, "knowledge.topK").path("overridden").asBoolean()).isFalse();
        assertThat(item(resetView, "features.wecom-channel").path("value").asBoolean()).isFalse();
        assertThat(send("GET", "/api/v1/capabilities", null, adminToken).body())
                .doesNotContain("\"wecom-channel\"");
    }

    private static JsonNode item(JsonNode view, String key) {
        for (JsonNode group : view.path("groups")) {
            for (JsonNode item : group.path("items")) {
                if (key.equals(item.path("key").asText())) {
                    return item;
                }
            }
        }
        throw new AssertionError("设置视图缺少 " + key);
    }

    private String login() throws Exception {
        HttpResponse<String> response = send("POST", "/api/v1/auth/login",
                Map.of("username", "admin", "password", "plugento-dev"), null);
        assertThat(response.statusCode()).isEqualTo(200);
        return response.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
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
