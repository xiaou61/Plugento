package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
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
class WebhookTriggerIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    @Test
    @DisplayName("Webhook 触发器：创建返回 token 一次、公开入口无需登录、停用后 404")
    void webhookTriggerFlow() throws Exception {
        String token = login();
        HttpResponse<String> session = send("POST", "/api/v1/sessions", Map.of("title", "Webhook 测试"), token);
        assertThat(session.statusCode()).isEqualTo(200);
        long sessionId = JSON.readTree(session.body()).get("id").asLong();

        long triggerId = 0;
        try {
            Map<String, Object> input = new LinkedHashMap<>();
            input.put("name", "订单事件");
            input.put("sessionId", sessionId);
            input.put("prompt", "处理订单事件");
            HttpResponse<String> created = send("POST", "/api/v1/admin/webhook-triggers", input, token);
            assertThat(created.statusCode()).isEqualTo(200);
            JsonNode createdNode = JSON.readTree(created.body());
            triggerId = createdNode.get("trigger").get("id").asLong();
            String webhookToken = createdNode.get("token").asText();
            assertThat(webhookToken).startsWith("wht_");
            assertThat(createdNode.get("trigger").path("tokenPrefix").asText()).isNotBlank();

            HttpResponse<String> page = send("GET", "/api/v1/admin/webhook-triggers?page=1&size=20", null, token);
            assertThat(page.statusCode()).isEqualTo(200);
            assertThat(page.body()).contains("订单事件").doesNotContain(webhookToken);

            HttpResponse<String> fired = send("POST", "/api/v1/triggers/webhook/" + webhookToken,
                    Map.of("event", "order.created"), null);
            assertThat(fired.statusCode()).isEqualTo(200);
            assertThat(JSON.readTree(fired.body()).get("runId").asLong()).isPositive();

            // 外部系统调用 Webhook 会携带自己的 Origin，公开回调入口不应被同源校验拦截
            HttpRequest externalOrigin = HttpRequest.newBuilder(
                            URI.create("http://127.0.0.1:" + port + "/api/v1/triggers/webhook/" + webhookToken))
                    .timeout(Duration.ofSeconds(20))
                    .header("Content-Type", "application/json")
                    .header("Origin", "https://hooks.example.com")
                    .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(Map.of("event", "order.paid"))))
                    .build();
            assertThat(http.send(externalOrigin, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(200);

            // 平台设置生效：把限流调为 1 次/分钟后，同一窗口内再次触发返回 429
            try {
                assertThat(send("PUT", "/api/v1/admin/settings",
                        Map.of("values", Map.of("webhook.rateLimitPerMin", 1)), token).statusCode()).isEqualTo(200);
                HttpResponse<String> limited = send("POST", "/api/v1/triggers/webhook/" + webhookToken,
                        Map.of("event", "order.created"), null);
                assertThat(limited.statusCode()).isEqualTo(429);
            } finally {
                jdbcTemplate.update("DELETE FROM workspace_settings WHERE workspace_id = 1 "
                        + "AND setting_key = 'webhook.rateLimitPerMin'");
            }

            // 单触发器限流覆盖优先于平台设置：固定 1 次/分 → 429；改 0 关闭限流 → 放行；恢复跟随平台
            HttpResponse<String> overrideOne = send("PATCH", "/api/v1/admin/webhook-triggers/" + triggerId,
                    Map.of("rateLimitPerMinute", 1), token);
            assertThat(overrideOne.statusCode()).isEqualTo(200);
            assertThat(JSON.readTree(overrideOne.body()).path("rateLimitPerMinute").asInt()).isEqualTo(1);
            assertThat(send("POST", "/api/v1/triggers/webhook/" + webhookToken,
                    Map.of("event", "order.created"), null).statusCode()).isEqualTo(429);
            assertThat(send("PATCH", "/api/v1/admin/webhook-triggers/" + triggerId,
                    Map.of("rateLimitPerMinute", 0), token).statusCode()).isEqualTo(200);
            assertThat(send("POST", "/api/v1/triggers/webhook/" + webhookToken,
                    Map.of("event", "order.created"), null).statusCode()).isEqualTo(200);
            HttpResponse<String> followPlatform = send("PATCH", "/api/v1/admin/webhook-triggers/" + triggerId,
                    Map.of("usePlatformRateLimit", true), token);
            assertThat(followPlatform.statusCode()).isEqualTo(200);
            assertThat(JSON.readTree(followPlatform.body()).path("rateLimitPerMinute").isNull()).isTrue();
            assertThat(send("PATCH", "/api/v1/admin/webhook-triggers/" + triggerId,
                    Map.of("rateLimitPerMinute", 601), token).statusCode()).isEqualTo(400);

            // 公开入口请求体上限：超过 1MB 直接拒绝，不进入解析/触发
            Map<String, Object> hugeBody = new LinkedHashMap<>();
            hugeBody.put("blob", "x".repeat(1024 * 1024 + 100));
            assertThat(send("POST", "/api/v1/triggers/webhook/" + webhookToken, hugeBody, null).statusCode())
                    .isEqualTo(400);

            HttpResponse<String> fireLogs = send("GET",
                    "/api/v1/admin/audit-logs?page=1&size=10&action=webhook-trigger.fire", null, token);
            assertThat(fireLogs.statusCode()).isEqualTo(200);
            assertThat(fireLogs.body()).contains("webhook-trigger.fire").doesNotContain(webhookToken);

            HttpResponse<String> missing = send("POST", "/api/v1/triggers/webhook/not-a-token", Map.of(), null);
            assertThat(missing.statusCode()).isEqualTo(404);

            assertThat(send("PATCH", "/api/v1/admin/webhook-triggers/" + triggerId, Map.of("enabled", false), token)
                    .statusCode()).isEqualTo(200);
            assertThat(send("POST", "/api/v1/triggers/webhook/" + webhookToken, Map.of(), null).statusCode())
                    .isEqualTo(404);

            HttpResponse<String> logs = send("GET",
                    "/api/v1/admin/audit-logs?page=1&size=10&action=webhook-trigger.create", null, token);
            assertThat(logs.statusCode()).isEqualTo(200);
            assertThat(logs.body()).contains("webhook-trigger.create").contains("订单事件");

            assertThat(send("DELETE", "/api/v1/admin/webhook-triggers/" + triggerId, null, token).statusCode())
                    .isEqualTo(204);
            triggerId = 0;
        } finally {
            if (triggerId != 0) {
                send("DELETE", "/api/v1/admin/webhook-triggers/" + triggerId, null, token);
            }
            send("DELETE", "/api/v1/sessions/" + sessionId, null, token);
        }
    }

    @Test
    @DisplayName("绑定的会话被删除后：公开入口返回 404，审计记录真实状态码与 lastError")
    void failedFireRecordsRealStatusAndAudit() throws Exception {
        String token = login();
        HttpResponse<String> session = send("POST", "/api/v1/sessions", Map.of("title", "Webhook 失败测试"), token);
        assertThat(session.statusCode()).isEqualTo(200);
        long sessionId = JSON.readTree(session.body()).get("id").asLong();

        Map<String, Object> input = new LinkedHashMap<>();
        input.put("name", "会话删除后触发");
        input.put("sessionId", sessionId);
        input.put("prompt", "处理事件");
        HttpResponse<String> created = send("POST", "/api/v1/admin/webhook-triggers", input, token);
        assertThat(created.statusCode()).isEqualTo(200);
        JsonNode createdNode = JSON.readTree(created.body());
        long triggerId = createdNode.get("trigger").get("id").asLong();
        String webhookToken = createdNode.get("token").asText();
        try {
            assertThat(send("DELETE", "/api/v1/sessions/" + sessionId, null, token).statusCode()).isEqualTo(204);

            HttpResponse<String> failed = send("POST", "/api/v1/triggers/webhook/" + webhookToken,
                    Map.of("event", "order.cancelled"), null);
            assertThat(failed.statusCode()).isEqualTo(404);

            Map<String, Object> row = jdbcTemplate.queryForMap(
                    "SELECT status_code, success FROM audit_logs WHERE action = 'webhook-trigger.fire' "
                            + "AND target_id = ? ORDER BY id DESC LIMIT 1",
                    String.valueOf(triggerId));
            assertThat(((Number) row.get("status_code")).intValue()).isEqualTo(404);
            assertThat(((Number) row.get("success")).intValue()).isZero();
            Map<String, Object> trigger = jdbcTemplate.queryForMap(
                    "SELECT last_error, last_triggered_at FROM webhook_triggers WHERE id = ?", triggerId);
            assertThat(String.valueOf(trigger.get("last_error"))).contains("会话不存在");
            assertThat(trigger.get("last_triggered_at")).isNotNull();
        } finally {
            send("DELETE", "/api/v1/admin/webhook-triggers/" + triggerId, null, token);
        }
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
