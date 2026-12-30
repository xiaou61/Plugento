package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import io.github.xiaou61.plugento.kernel.api.admin.OutboundWebhookApi;
import io.github.xiaou61.plugento.kernel.api.model.ModelChunk;
import io.github.xiaou61.plugento.kernel.api.model.ModelEndpoint;
import io.github.xiaou61.plugento.kernel.api.model.ModelProvider;
import io.github.xiaou61.plugento.kernel.api.model.ModelRequest;
import io.github.xiaou61.plugento.kernel.api.slot.SlotType;
import io.github.xiaou61.plugento.kernel.application.OutboundWebhookDispatcher;
import io.github.xiaou61.plugento.kernel.event.EventBus;
import io.github.xiaou61.plugento.kernel.event.RunTerminalEvent;
import io.github.xiaou61.plugento.kernel.slot.SlotRegistry;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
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

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "plugento.outbound-webhook.allow-private=true",
        "plugento.outbound-webhook.poll-interval-ms=600000"})
@ActiveProfiles("test")
class OutboundWebhookIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;

    @Autowired
    SlotRegistry slotRegistry;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    OutboundWebhookDispatcher dispatcher;

    @Autowired
    OutboundWebhookApi outboundWebhookApi;

    @Autowired
    EventBus eventBus;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @BeforeEach
    void registerStubModel() {
        slotRegistry.register(SlotType.MODEL_PROVIDER, "outbound-webhook-test-stub", ModelProvider.class,
                new ModelProvider() {
                    @Override
                    public void stream(ModelRequest request, ModelEndpoint endpoint,
                            java.util.function.Consumer<ModelChunk> onChunk) {
                        onChunk.accept(new ModelChunk("完成", List.of(), false, null, null));
                        onChunk.accept(new ModelChunk("", List.of(), true, 1, 1));
                    }
                });
    }

    @AfterEach
    void resetSettings() {
        jdbcTemplate.update("DELETE FROM workspace_settings WHERE workspace_id = 1 AND setting_key IN "
                + "('knowledge.queryRewrite','knowledge.rerank')");
    }

    private record Captured(Map<String, String> headers, String body) {}

    @Test
    @DisplayName("出站 Webhook：事件签名投递、失败重试与终态失败、停用与删除、审计无密钥明文")
    void outboundWebhookFlow() throws Exception {
        String admin = login("admin", "plugento-dev");
        List<Captured> received = new CopyOnWriteArrayList<>();
        AtomicInteger status = new AtomicInteger(200);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/hook", exchange -> {
            byte[] body = exchange.getRequestBody().readAllBytes();
            Map<String, String> headers = new LinkedHashMap<>();
            for (String name : List.of("X-Plugento-Event", "X-Plugento-Delivery", "X-Plugento-Timestamp",
                    "X-Plugento-Signature")) {
                String value = exchange.getRequestHeaders().getFirst(name);
                headers.put(name.toLowerCase(Locale.ROOT), value == null ? "" : value);
            }
            received.add(new Captured(headers, new String(body, StandardCharsets.UTF_8)));
            int code = status.get();
            byte[] response = (code >= 200 && code < 300 ? "ok" : "err").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(code, response.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(response);
            }
        });
        server.start();
        String hookUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/hook";

        long webhookId = -1;
        long agentId = -1;
        long sessionId = -1;
        try {
            // 参数校验：事件白名单、URL scheme 与内嵌口令
            assertThat(postJson("/api/v1/admin/outbound-webhooks",
                    Map.of("name", "非法事件", "url", hookUrl, "events", List.of("workflow.done")), admin)
                    .statusCode()).isEqualTo(400);
            assertThat(postJson("/api/v1/admin/outbound-webhooks",
                    Map.of("name", "空事件", "url", hookUrl, "events", List.of()), admin).statusCode()).isEqualTo(400);
            assertThat(postJson("/api/v1/admin/outbound-webhooks",
                    Map.of("name", "非法协议", "url", "ftp://127.0.0.1/hook", "events", List.of("run.completed")),
                    admin).statusCode()).isEqualTo(400);
            assertThat(postJson("/api/v1/admin/outbound-webhooks",
                    Map.of("name", "内嵌口令", "url", "http://user:pass@127.0.0.1/hook",
                            "events", List.of("run.completed")), admin).statusCode()).isEqualTo(400);

            // 创建：secret 仅返回一次，库内只存密文与前缀
            HttpResponse<String> created = postJson("/api/v1/admin/outbound-webhooks",
                    Map.of("name", "运行事件订阅", "url", hookUrl,
                            "events", List.of("run.completed", "run.failed")), admin);
            assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
            JsonNode createdNode = JSON.readTree(created.body());
            webhookId = createdNode.path("webhook").path("id").asLong();
            String secret = createdNode.path("secret").asText();
            assertThat(secret).startsWith("whsec_");
            assertThat(createdNode.path("webhook").path("secretPrefix").asText()).isEqualTo(secret.substring(0, 10));
            assertThat(createdNode.path("webhook").path("events").toString())
                    .contains("run.completed").contains("run.failed");
            String secretEnc = jdbcTemplate.queryForObject(
                    "SELECT secret_enc FROM outbound_webhooks WHERE id = ?", String.class, webhookId);
            assertThat(secretEnc).startsWith("enc:v1:").doesNotContain(secret);
            assertThat(get("/api/v1/admin/outbound-webhooks?page=1&size=20", admin).body())
                    .contains("\"id\":" + webhookId).doesNotContain(secret);

            // 运行成功 → 入队 run.completed → 签名投递
            agentId = createAgent(admin, "出站 Webhook 测试 Agent");
            HttpResponse<String> sessionResp = postJson("/api/v1/sessions",
                    Map.of("title", "出站 Webhook 会话 " + System.nanoTime(), "agentProfileId", agentId), admin);
            assertThat(sessionResp.statusCode()).as(sessionResp.body()).isEqualTo(200);
            sessionId = JSON.readTree(sessionResp.body()).path("id").asLong();
            HttpResponse<String> started = postJson("/api/v1/sessions/" + sessionId + "/runs",
                    Map.of("content", "你好"), admin);
            assertThat(started.statusCode()).as(started.body()).isEqualTo(200);
            long runId = JSON.readTree(started.body()).path("id").asLong();
            assertThat(awaitRun(admin, runId)).isEqualTo("COMPLETED");
            long deliveryId = awaitDelivery(webhookId, "run.completed");
            assertThat(deliveriesCount(webhookId)).isEqualTo(1);

            assertThat(dispatcher.deliverDue()).isGreaterThanOrEqualTo(1);
            assertThat(received).hasSize(1);
            Captured first = received.get(0);
            assertThat(first.headers().get("x-plugento-event")).isEqualTo("run.completed");
            String timestamp = first.headers().get("x-plugento-timestamp");
            assertThat(timestamp).matches("\\d+");
            assertThat(first.headers().get("x-plugento-signature"))
                    .isEqualTo("sha256=" + hmacHex(secret, timestamp + "." + first.body()));
            JsonNode payload = JSON.readTree(first.body());
            assertThat(payload.path("event").asText()).isEqualTo("run.completed");
            assertThat(payload.path("eventId").asText()).isEqualTo(first.headers().get("x-plugento-delivery"));
            assertThat(payload.path("data").path("runId").asLong()).isEqualTo(runId);
            assertThat(payload.path("data").path("sessionId").asLong()).isEqualTo(sessionId);
            assertThat(payload.path("data").path("status").asText()).isEqualTo("COMPLETED");

            JsonNode deliveryPage = JSON.readTree(get("/api/v1/admin/outbound-webhooks/" + webhookId
                    + "/deliveries?page=1&size=10", admin).body());
            assertThat(deliveryPage.path("total").asLong()).isEqualTo(1);
            JsonNode delivered = deliveryPage.path("items").get(0);
            assertThat(delivered.path("id").asLong()).isEqualTo(deliveryId);
            assertThat(delivered.path("status").asText()).isEqualTo("SUCCESS");
            assertThat(delivered.path("attempts").asInt()).isEqualTo(1);
            assertThat(delivered.path("responseStatus").asInt()).isEqualTo(200);
            assertThat(delivered.path("deliveredAt").isNull()).isFalse();

            // run.failed 事件（经事件总线）：携带 errorCode
            eventBus.publish(new RunTerminalEvent(1L, sessionId, 987654321L, "FAILED", "TEST_ERROR"));
            awaitDelivery(webhookId, "run.failed");
            assertThat(dispatcher.deliverDue()).isGreaterThanOrEqualTo(1);
            Captured failed = received.get(received.size() - 1);
            assertThat(failed.headers().get("x-plugento-event")).isEqualTo("run.failed");
            JsonNode failedPayload = JSON.readTree(failed.body());
            assertThat(failedPayload.path("data").path("runId").asLong()).isEqualTo(987654321L);
            assertThat(failedPayload.path("data").path("errorCode").asText()).isEqualTo("TEST_ERROR");

            // 测试事件：首次 500 失败进入 PENDING 等待重试，到期后重投成功
            status.set(500);
            HttpResponse<String> testResp = postJson("/api/v1/admin/outbound-webhooks/" + webhookId + "/test",
                    Map.of(), admin);
            assertThat(testResp.statusCode()).as(testResp.body()).isEqualTo(200);
            long pingId = JSON.readTree(testResp.body()).path("id").asLong();
            assertThat(JSON.readTree(testResp.body()).path("eventType").asText()).isEqualTo("ping");
            assertThat(dispatcher.deliverDue()).isGreaterThanOrEqualTo(1);
            Map<String, Object> pingRow = jdbcTemplate.queryForMap(
                    "SELECT status, attempts, response_status, last_error, next_attempt_at FROM "
                            + "outbound_webhook_deliveries WHERE id = ?", pingId);
            assertThat(pingRow.get("status")).isEqualTo("PENDING");
            assertThat(((Number) pingRow.get("attempts")).intValue()).isEqualTo(1);
            assertThat(((Number) pingRow.get("response_status")).intValue()).isEqualTo(500);
            assertThat(String.valueOf(pingRow.get("last_error"))).contains("HTTP 500");
            assertThat(pingRow.get("next_attempt_at")).isNotNull();
            jdbcTemplate.update("UPDATE outbound_webhook_deliveries SET next_attempt_at = DATE_SUB(NOW(3), "
                    + "INTERVAL 1 MINUTE) WHERE id = ?", pingId);
            status.set(200);
            assertThat(dispatcher.deliverDue()).isGreaterThanOrEqualTo(1);
            Map<String, Object> pingDone = jdbcTemplate.queryForMap(
                    "SELECT status, attempts, response_status, delivered_at FROM outbound_webhook_deliveries "
                            + "WHERE id = ?", pingId);
            assertThat(pingDone.get("status")).isEqualTo("SUCCESS");
            assertThat(((Number) pingDone.get("attempts")).intValue()).isEqualTo(2);
            assertThat(((Number) pingDone.get("response_status")).intValue()).isEqualTo(200);
            assertThat(pingDone.get("delivered_at")).isNotNull();
            Captured ping = received.get(received.size() - 1);
            assertThat(ping.headers().get("x-plugento-event")).isEqualTo("ping");
            assertThat(JSON.readTree(ping.body()).path("event").asText()).isEqualTo("ping");

            // 连续失败达到 5 次后置 FAILED 不再重试
            status.set(500);
            long failingId = JSON.readTree(postJson("/api/v1/admin/outbound-webhooks/" + webhookId + "/test",
                    Map.of(), admin).body()).path("id").asLong();
            for (int attempt = 1; attempt <= 5; attempt++) {
                jdbcTemplate.update("UPDATE outbound_webhook_deliveries SET next_attempt_at = DATE_SUB(NOW(3), "
                        + "INTERVAL 1 MINUTE) WHERE id = ?", failingId);
                dispatcher.deliverDue();
            }
            Map<String, Object> failedRow = jdbcTemplate.queryForMap(
                    "SELECT status, attempts, last_error, next_attempt_at FROM outbound_webhook_deliveries "
                            + "WHERE id = ?", failingId);
            assertThat(failedRow.get("status")).isEqualTo("FAILED");
            assertThat(((Number) failedRow.get("attempts")).intValue()).isEqualTo(5);
            assertThat(String.valueOf(failedRow.get("last_error"))).contains("HTTP 500");
            assertThat(failedRow.get("next_attempt_at")).isNull();

            // 停用：测试事件 400，新事件不再入队
            HttpResponse<String> disabled = sendJson("PATCH", "/api/v1/admin/outbound-webhooks/" + webhookId,
                    Map.of("enabled", false), admin);
            assertThat(disabled.statusCode()).as(disabled.body()).isEqualTo(200);
            assertThat(JSON.readTree(disabled.body()).path("enabled").asBoolean()).isFalse();
            assertThat(postJson("/api/v1/admin/outbound-webhooks/" + webhookId + "/test", Map.of(), admin)
                    .statusCode()).isEqualTo(400);
            long beforeEnqueue = deliveriesCount(webhookId);
            outboundWebhookApi.enqueue(1L, "run.completed", Map.of("runId", 1L));
            assertThat(deliveriesCount(webhookId)).isEqualTo(beforeEnqueue);

            // 删除：204，投递记录随删，再查 404
            long createdWebhookId = webhookId;
            assertThat(delete("/api/v1/admin/outbound-webhooks/" + webhookId, admin).statusCode()).isEqualTo(204);
            assertThat(get("/api/v1/admin/outbound-webhooks/" + webhookId + "/deliveries", admin).statusCode())
                    .isEqualTo(404);
            assertThat(deliveriesCount(webhookId)).isZero();
            webhookId = -1;

            // 审计动作齐全且不含密钥明文
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM audit_logs WHERE action = 'outbound-webhook.create' AND target_id = ?",
                    Long.class, String.valueOf(createdWebhookId))).isGreaterThanOrEqualTo(1);
            for (String action : List.of("outbound-webhook.update", "outbound-webhook.delete",
                    "outbound-webhook.test")) {
                assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM audit_logs WHERE action = ?", Long.class, action))
                        .as(action).isGreaterThanOrEqualTo(1);
            }
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM audit_logs WHERE action LIKE 'outbound-webhook.%' "
                            + "AND (request_json LIKE ? OR changes_json LIKE ?)",
                    Long.class, "%" + secret + "%", "%" + secret + "%")).isZero();
        } finally {
            server.stop(0);
            if (webhookId > 0) {
                jdbcTemplate.update("DELETE FROM outbound_webhook_deliveries WHERE webhook_id = ?", webhookId);
                jdbcTemplate.update("DELETE FROM outbound_webhooks WHERE id = ?", webhookId);
            }
            if (sessionId > 0) {
                delete("/api/v1/sessions/" + sessionId, admin);
            }
            if (agentId > 0) {
                delete("/api/v1/agent-profiles/" + agentId, admin);
            }
        }
    }

    private long awaitDelivery(long webhookId, String eventType) throws Exception {
        long deadline = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < deadline) {
            Long count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM outbound_webhook_deliveries "
                    + "WHERE webhook_id = ? AND event_type = ?", Long.class, webhookId, eventType);
            if (count != null && count > 0) {
                return jdbcTemplate.queryForObject("SELECT MIN(id) FROM outbound_webhook_deliveries "
                        + "WHERE webhook_id = ? AND event_type = ?", Long.class, webhookId, eventType);
            }
            Thread.sleep(100);
        }
        throw new AssertionError("未等到出站 Webhook 投递记录：" + eventType);
    }

    private long deliveriesCount(long webhookId) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbound_webhook_deliveries WHERE webhook_id = ?", Long.class, webhookId);
        return count == null ? 0 : count;
    }

    private static String hmacHex(String secret, String message) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return java.util.HexFormat.of().formatHex(mac.doFinal(message.getBytes(StandardCharsets.UTF_8)));
    }

    private long createAgent(String admin, String name) throws Exception {
        HttpResponse<String> created = postJson("/api/v1/agent-profiles", Map.of(
                "name", name + " " + System.nanoTime(), "category", "测试", "icon", "🧪",
                "systemPrompt", "你是测试 Agent", "skillKeys", List.of()), admin);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).path("id").asLong();
    }

    private String awaitRun(String token, long runId) throws Exception {
        long deadline = System.currentTimeMillis() + 20_000;
        String status = "RUNNING";
        while (System.currentTimeMillis() < deadline) {
            HttpResponse<String> response = get("/api/v1/runs/" + runId, token);
            assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
            status = JSON.readTree(response.body()).path("status").asText();
            if ("COMPLETED".equals(status) || "FAILED".equals(status) || "CANCELLED".equals(status)) {
                return status;
            }
            Thread.sleep(100);
        }
        return status;
    }

    private String login(String username, String password) throws Exception {
        HttpResponse<String> login = postJson("/api/v1/auth/login",
                Map.of("username", username, "password", password), null);
        assertThat(login.statusCode()).as(login.body()).isEqualTo(200);
        return login.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private HttpResponse<String> postJson(String path, Object body, String token) throws Exception {
        return sendJson("POST", path, body, token);
    }

    private HttpResponse<String> sendJson(String method, String path, Object body, String token) throws Exception {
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
