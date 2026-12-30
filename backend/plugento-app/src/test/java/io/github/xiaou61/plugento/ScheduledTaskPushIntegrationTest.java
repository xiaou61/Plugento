package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.xiaou61.plugento.kernel.api.model.ModelChunk;
import io.github.xiaou61.plugento.kernel.api.model.ModelEndpoint;
import io.github.xiaou61.plugento.kernel.api.model.ModelProvider;
import io.github.xiaou61.plugento.kernel.api.model.ModelRequest;
import io.github.xiaou61.plugento.kernel.api.slot.SlotType;
import io.github.xiaou61.plugento.kernel.application.PushDeliveryService;
import io.github.xiaou61.plugento.kernel.application.ScheduledTaskScheduler;
import io.github.xiaou61.plugento.kernel.slot.SlotRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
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

/** 主动推送（ADR-0081）：定时任务结果推送到飞书渠道 + 投递记录 + 失败重试。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class ScheduledTaskPushIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;

    @Autowired
    SlotRegistry slotRegistry;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    ScheduledTaskScheduler scheduler;

    @Autowired
    PushDeliveryService pushDeliveryService;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final List<JsonNode> sentMessages = Collections.synchronizedList(new ArrayList<>());
    private final AtomicInteger failMessages = new AtomicInteger(0);

    @BeforeEach
    void setup() {
        cleanup();
        sentMessages.clear();
        failMessages.set(0);
        slotRegistry.register(SlotType.MODEL_PROVIDER, "test-scheduled-push-stub", ModelProvider.class,
                new ModelProvider() {
                    @Override
                    public void stream(ModelRequest request, ModelEndpoint endpoint,
                            Consumer<ModelChunk> onChunk) {
                        onChunk.accept(new ModelChunk("日报内容：一切正常", List.of(), true, 2, 2));
                    }
                });
    }

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM push_deliveries WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM scheduled_tasks WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM workspace_settings WHERE workspace_id = 1 "
                + "AND setting_key = 'features.im-channel'");
        jdbcTemplate.update("DELETE FROM im_channels WHERE workspace_id = 1 AND channel_key LIKE 'fs-push-%'");
        jdbcTemplate.update("DELETE FROM agent_profiles WHERE workspace_id = 1 AND name LIKE '推送测试 Agent%'");
    }

    @Test
    @DisplayName("定时任务推送：飞书渠道定时汇报、投递记录查询、失败重试与路径校验")
    void scheduledTaskPushFlow() throws Exception {
        HttpServer feishu = mockFeishu();
        feishu.start();
        String feishuBase = "http://127.0.0.1:" + feishu.getAddress().getPort();
        String admin = login();
        long agentId = -1;
        long sessionId = -1;
        long taskId = -1;
        long channelId = -1;
        try {
            updateSettings(admin, Map.of("features.im-channel", true));
            String channelKey = "fs-push-" + Long.toString(System.nanoTime(), 36);
            HttpResponse<String> channel = send("POST", "/api/v1/admin/im-channels", Map.of(
                    "channelType", "feishu", "channelKey", channelKey, "name", "推送测试飞书", "enabled", true,
                    "appId", "cli_push_" + channelKey, "apiBaseUrl", feishuBase, "appSecret", "fs-secret-push",
                    "verificationToken", "fs-token-push"), admin);
            assertThat(channel.statusCode()).as(channel.body()).isEqualTo(200);
            channelId = JSON.readTree(channel.body()).path("id").asLong();

            agentId = createAgent(admin);
            HttpResponse<String> session = send("POST", "/api/v1/sessions",
                    Map.of("title", "推送测试会话 " + System.nanoTime(), "agentProfileId", agentId), admin);
            assertThat(session.statusCode()).as(session.body()).isEqualTo(200);
            sessionId = JSON.readTree(session.body()).path("id").asLong();

            // 校验：仅填部分推送字段 / 非法渠道类型 400
            assertThat(send("POST", "/api/v1/admin/scheduled-tasks", Map.of(
                    "name", "推送校验", "sessionId", sessionId, "cronExpression", "0 0 9 * * *", "prompt", "x",
                    "pushChannelType", "feishu"), admin).statusCode()).isEqualTo(400);
            assertThat(send("POST", "/api/v1/admin/scheduled-tasks", Map.of(
                    "name", "推送校验", "sessionId", sessionId, "cronExpression", "0 0 9 * * *", "prompt", "x",
                    "pushChannelType", "email", "pushChannelKey", channelKey, "pushTarget", "ou_x"), admin)
                    .statusCode()).isEqualTo(400);

            // 建定时任务（绑定飞书推送：类型/渠道 key/外部用户 open_id）
            String taskName = "推送测试日报 " + System.nanoTime();
            Map<String, Object> input = new LinkedHashMap<>();
            input.put("name", taskName);
            input.put("sessionId", sessionId);
            input.put("cronExpression", "0 0 9 * * *");
            input.put("prompt", "生成每日日报");
            input.put("enabled", true);
            input.put("pushChannelType", "feishu");
            input.put("pushChannelKey", channelKey);
            input.put("pushTarget", "ou_report");
            HttpResponse<String> created = send("POST", "/api/v1/admin/scheduled-tasks", input, admin);
            assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
            JsonNode createdNode = JSON.readTree(created.body());
            taskId = createdNode.path("id").asLong();
            assertThat(createdNode.path("pushChannelType").asText()).isEqualTo("feishu");
            assertThat(createdNode.path("pushChannelKey").asText()).isEqualTo(channelKey);
            assertThat(createdNode.path("pushTarget").asText()).isEqualTo("ou_report");

            // 触发到期任务：Run 完成 → 推送「任务名 + 状态 + 最终助手回复」到飞书
            assertThat(scheduler.runDue(Instant.now().plus(Duration.ofDays(3)))).isGreaterThanOrEqualTo(1);
            JsonNode pushed = awaitMessage("ou_report");
            String contentJson = pushed.path("content").asText("");
            assertThat(contentJson).contains("【定时任务】").contains(taskName).contains("COMPLETED")
                    .contains("日报内容：一切正常");
            assertThat(pushed.path("msg_type").asText()).isEqualTo("text");
            assertThat(pushed.path("receive_id").asText()).isEqualTo("ou_report");
            Map<String, Object> delivery = awaitDelivery(taskId);
            assertThat(delivery.get("status")).isEqualTo("SUCCESS");
            assertThat(((Number) delivery.get("attempts")).intValue()).isEqualTo(1);
            assertThat(delivery.get("channel_type")).isEqualTo("feishu");
            assertThat(delivery.get("target")).isEqualTo("ou_report");
            assertThat(delivery.get("source_type")).isEqualTo("scheduled-task");
            assertThat(String.valueOf(delivery.get("content"))).contains(taskName).contains("日报内容：一切正常");

            // 投递记录接口
            HttpResponse<String> list = send("GET", "/api/v1/admin/push-deliveries?page=1&size=10&status=SUCCESS",
                    null, admin);
            assertThat(list.statusCode()).as(list.body()).isEqualTo(200);
            assertThat(list.body()).contains("ou_report").contains("\"channelType\":\"feishu\"");
            assertThat(send("GET", "/api/v1/admin/push-deliveries?status=FAILED", null, admin).body())
                    .doesNotContain("ou_report");
            assertThat(send("GET", "/api/v1/admin/push-deliveries?status=WHATEVER", null, admin).statusCode())
                    .isEqualTo(400);
            // 按来源过滤（ADR-0086）：sourceType + sourceId 精确命中该任务；不匹配的 sourceId 返回空
            HttpResponse<String> bySource = send("GET", "/api/v1/admin/push-deliveries?sourceType=scheduled-task"
                    + "&sourceId=" + taskId + "&page=1&size=10", null, admin);
            assertThat(bySource.statusCode()).as(bySource.body()).isEqualTo(200);
            assertThat(bySource.body()).contains("ou_report");
            HttpResponse<String> otherSource = send("GET", "/api/v1/admin/push-deliveries?sourceType=scheduled-task"
                    + "&sourceId=" + (taskId + 999999) + "&page=1&size=10", null, admin);
            assertThat(otherSource.statusCode()).as(otherSource.body()).isEqualTo(200);
            assertThat(JSON.readTree(otherSource.body()).path("total").asLong()).isZero();

            // 失败重试：飞书首次返回业务错误 → 重试一次成功（attempts=2）
            int before = sentMessages.size();
            failMessages.set(1);
            var retried = pushDeliveryService.deliver(1L, "manual", null, "feishu", channelKey, "ou_retry", "重试内容");
            assertThat(retried.status()).isEqualTo("SUCCESS");
            assertThat(retried.attempts()).isEqualTo(2);
            assertThat(retried.lastError()).isNull();
            assertThat(sentMessages.size()).isEqualTo(before + 2);
            assertThat(sentMessages.get(sentMessages.size() - 1).path("receive_id").asText()).isEqualTo("ou_retry");

            // 重试耗尽：飞书连续 3 次业务错误 → FAILED 并保留最后错误
            failMessages.set(3);
            var failed = pushDeliveryService.deliver(1L, "manual", null, "feishu", channelKey, "ou_fail3",
                    "失败内容");
            assertThat(failed.status()).isEqualTo("FAILED");
            assertThat(failed.attempts()).isEqualTo(3);
            assertThat(failed.lastError()).contains("飞书消息发送失败");
            // 手动重投：按原内容新建一条投递并成功；不存在记录 404
            HttpResponse<String> retryResp = send("POST",
                    "/api/v1/admin/push-deliveries/" + failed.id() + "/retry", Map.of(), admin);
            assertThat(retryResp.statusCode()).as(retryResp.body()).isEqualTo(200);
            JsonNode retriedView = JSON.readTree(retryResp.body());
            assertThat(retriedView.path("status").asText()).isEqualTo("SUCCESS");
            assertThat(retriedView.path("target").asText()).isEqualTo("ou_fail3");
            assertThat(retriedView.path("sourceType").asText()).isEqualTo("manual");
            assertThat(retriedView.path("id").asLong()).isNotEqualTo(failed.id());
            assertThat(send("POST", "/api/v1/admin/push-deliveries/999999999/retry", Map.of(), admin).statusCode())
                    .isEqualTo(404);
            // 渠道不存在：重试耗尽 FAILED（渠道校验错误）
            var missing = pushDeliveryService.deliver(1L, "manual", null, "feishu", "missing-channel-key", "ou_x",
                    "失败内容");
            assertThat(missing.status()).isEqualTo("FAILED");
            assertThat(missing.attempts()).isEqualTo(3);
            assertThat(missing.lastError()).contains("IM 渠道不存在或已停用");
            assertThatThrownBy(() -> pushDeliveryService.deliver(1L, "manual", null, "slack", channelKey, "ou_x", "x"))
                    .isInstanceOf(IllegalArgumentException.class);
            // 邮件通道（ADR-0086）：测试环境未配置 SMTP 主机 → 投递记录 FAILED 且 lastError 明确
            var emailFailed = pushDeliveryService.deliver(1L, "email-test", 42L, "email", "",
                    "oncall@example.com", "邮件推送测试内容");
            assertThat(emailFailed.status()).isEqualTo("FAILED");
            assertThat(emailFailed.channelType()).isEqualTo("email");
            assertThat(emailFailed.lastError()).contains("未配置 SMTP 主机");
            assertThatThrownBy(() -> pushDeliveryService.deliver(1L, "manual", null, "email", "", "x", "y"))
                    .isInstanceOf(IllegalArgumentException.class);

            // 更新任务清空推送配置
            HttpResponse<String> cleared = send("PATCH", "/api/v1/admin/scheduled-tasks/" + taskId,
                    Map.of("pushChannelType", "", "pushChannelKey", "", "pushTarget", ""), admin);
            assertThat(cleared.statusCode()).as(cleared.body()).isEqualTo(200);
            assertThat(JSON.readTree(cleared.body()).path("pushChannelType").isNull()).isTrue();
        } finally {
            if (taskId > 0) {
                send("DELETE", "/api/v1/admin/scheduled-tasks/" + taskId, null, admin);
            }
            if (sessionId > 0) {
                send("DELETE", "/api/v1/sessions/" + sessionId, null, admin);
            }
            if (agentId > 0) {
                send("DELETE", "/api/v1/agent-profiles/" + agentId, null, admin);
            }
            if (channelId > 0) {
                send("DELETE", "/api/v1/admin/im-channels/" + channelId, null, admin);
            }
            feishu.stop(0);
        }
    }

    private HttpServer mockFeishu() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            if ("/open-apis/auth/v3/tenant_access_token/internal".equals(path)) {
                exchange.getRequestBody().readAllBytes();
                respond(exchange, 200, "{\"code\":0,\"tenant_access_token\":\"fs-push-token\",\"expire\":7200}");
            } else if ("/open-apis/im/v1/messages".equals(path)) {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                sentMessages.add(JSON.readTree(body));
                if (failMessages.getAndUpdate((value) -> value > 0 ? value - 1 : 0) > 0) {
                    respond(exchange, 200, "{\"code\":99999,\"msg\":\"mock failure\"}");
                } else {
                    respond(exchange, 200, "{\"code\":0}");
                }
            } else {
                respond(exchange, 404, "{}");
            }
        });
        return server;
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private JsonNode awaitMessage(String receiveId) throws Exception {
        long deadline = System.currentTimeMillis() + 15_000;
        while (System.currentTimeMillis() < deadline) {
            synchronized (sentMessages) {
                for (JsonNode message : sentMessages) {
                    if (receiveId.equals(message.path("receive_id").asText())) {
                        return message;
                    }
                }
            }
            Thread.sleep(150);
        }
        throw new AssertionError("未等到推送到 " + receiveId + " 的飞书消息");
    }

    private Map<String, Object> awaitDelivery(long sourceId) throws Exception {
        long deadline = System.currentTimeMillis() + 15_000;
        while (System.currentTimeMillis() < deadline) {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                    "SELECT status, attempts, channel_type, target, source_type, content FROM push_deliveries "
                            + "WHERE source_type = 'scheduled-task' AND source_id = ? ORDER BY id DESC LIMIT 1",
                    sourceId);
            if (!rows.isEmpty() && !"PENDING".equals(rows.get(0).get("status"))) {
                return rows.get(0);
            }
            Thread.sleep(150);
        }
        throw new AssertionError("未等到定时任务推送投递记录");
    }

    private void updateSettings(String admin, Map<String, Object> values) throws Exception {
        HttpResponse<String> response = send("PUT", "/api/v1/admin/settings", Map.of("values", values), admin);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    }

    private long createAgent(String admin) throws Exception {
        HttpResponse<String> created = send("POST", "/api/v1/agent-profiles",
                Map.of("name", "推送测试 Agent " + System.nanoTime(), "category", "测试", "systemPrompt",
                        "你是测试 Agent"), admin);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).path("id").asLong();
    }

    private String login() throws Exception {
        HttpResponse<String> login = send("POST", "/api/v1/auth/login",
                Map.of("username", "admin", "password", "plugento-dev"), null);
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
