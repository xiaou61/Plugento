package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.xiaou61.plugento.kernel.api.core.ChatMessage;
import io.github.xiaou61.plugento.kernel.api.core.ToolCall;
import io.github.xiaou61.plugento.kernel.api.model.ModelChunk;
import io.github.xiaou61.plugento.kernel.api.model.ModelEndpoint;
import io.github.xiaou61.plugento.kernel.api.model.ModelProvider;
import io.github.xiaou61.plugento.kernel.api.model.ModelRequest;
import io.github.xiaou61.plugento.kernel.api.slot.SlotType;
import io.github.xiaou61.plugento.kernel.slot.SlotRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;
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
        "plugento.im-channel.expiry-scan-seconds=3600"
})
@ActiveProfiles("test")
class ImChannelIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;

    @Autowired
    SlotRegistry slotRegistry;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final List<JsonNode> dingTalkSent = Collections.synchronizedList(new ArrayList<>());
    private final List<JsonNode> feishuSent = Collections.synchronizedList(new ArrayList<>());
    private final AtomicReference<String> feishuAuth = new AtomicReference<>();
    private String run;

    @BeforeEach
    void scriptedProvider() {
        run = Long.toString(System.nanoTime(), 36);
        cleanup();
        slotRegistry.register(SlotType.MODEL_PROVIDER, "test-im-stub", ModelProvider.class, new ModelProvider() {
            @Override
            public void stream(ModelRequest request, ModelEndpoint endpoint, Consumer<ModelChunk> onChunk) {
                List<ChatMessage> messages = request.messages();
                long toolMessages = messages.stream().filter(m -> "tool".equals(m.role())).count();
                if (toolMessages > 0) {
                    onChunk.accept(new ModelChunk("统计完成：hello world", List.of(), true, 2, 3));
                    return;
                }
                String lastUser = "";
                for (int i = messages.size() - 1; i >= 0; i--) {
                    if ("user".equals(messages.get(i).role())) {
                        lastUser = messages.get(i).content() == null ? "" : messages.get(i).content();
                        break;
                    }
                }
                if (lastUser.contains("统计")) {
                    String args = JSON.writeValueAsString(Map.of("text", "hello world"));
                    onChunk.accept(new ModelChunk("", List.of(new ToolCall("call_im", "text-tools__word_count", args)),
                            true, 3, 2));
                } else {
                    onChunk.accept(new ModelChunk("回复：" + lastUser, List.of(), true, 2, 3));
                }
            }
        });
    }

    @AfterEach
    void cleanup() {
        try {
            jdbcTemplate.update("DELETE FROM im_confirmations WHERE workspace_id = 1");
            jdbcTemplate.update("DELETE FROM im_conversations WHERE workspace_id = 1");
            jdbcTemplate.update("DELETE FROM im_inbound_messages WHERE channel_id IN "
                    + "(SELECT id FROM im_channels WHERE workspace_id = 1)");
            jdbcTemplate.update("DELETE FROM im_channels WHERE workspace_id = 1");
            jdbcTemplate.update("DELETE FROM workspace_settings WHERE workspace_id = 1 AND setting_key IN "
                    + "('features.im-channel', 'channels.confirmTimeoutSeconds')");
            List<Long> userIds = jdbcTemplate.queryForList("SELECT user_id FROM external_identities "
                    + "WHERE provider_kind IN ('dingtalk','feishu')", Long.class);
            for (Long userId : userIds) {
                jdbcTemplate.update("DELETE FROM memberships WHERE user_id = ?", userId);
                jdbcTemplate.update("DELETE FROM auth_sessions WHERE user_id = ?", userId);
                jdbcTemplate.update("DELETE FROM users WHERE id = ?", userId);
            }
            jdbcTemplate.update("DELETE FROM external_identities WHERE provider_kind IN ('dingtalk','feishu')");
        } catch (RuntimeException ignored) {
            // 清理失败不阻塞测试结果
        }
    }

    @Test
    @DisplayName("钉钉/飞书渠道：回调验签与去重、消息触发 Run、文本确认同意、飞书 challenge 与 API 回复")
    void imChannelFlow() throws Exception {
        HttpServer dingServer = mockDingTalk(dingTalkSent);
        HttpServer feishuServer = mockFeishu(feishuSent, feishuAuth);
        dingServer.start();
        feishuServer.start();
        String dingWebhook = "http://127.0.0.1:" + dingServer.getAddress().getPort() + "/robot/send?token=abc";
        String feishuBase = "http://127.0.0.1:" + feishuServer.getAddress().getPort();
        try {
            String admin = login();
            assertThat(send("PUT", "/api/v1/admin/settings", Map.of("values", Map.of(
                    "features.im-channel", true, "channels.confirmTimeoutSeconds", 120)), admin, null)
                    .statusCode()).isEqualTo(200);

            String dtKey = "dt-" + run;
            String dtSecret = "dt-secret-" + run;
            HttpResponse<String> dtChannel = send("POST", "/api/v1/admin/im-channels", Map.of(
                    "channelType", "dingtalk", "channelKey", dtKey, "name", "测试钉钉", "enabled", true,
                    "signingSecret", dtSecret), admin, null);
            assertThat(dtChannel.statusCode()).as(dtChannel.body()).isEqualTo(200);
            assertThat(dtChannel.body()).contains("\"hasSecret\":true").doesNotContain(dtSecret);

            String fsKey = "fs-" + run;
            String fsAppId = "cli_test_" + run;
            HttpResponse<String> fsChannel = send("POST", "/api/v1/admin/im-channels", Map.of(
                    "channelType", "feishu", "channelKey", fsKey, "name", "测试飞书", "enabled", true,
                    "appId", fsAppId, "apiBaseUrl", feishuBase, "appSecret", "fs-secret-" + run,
                    "verificationToken", "fs-token-" + run), admin, null);
            assertThat(fsChannel.statusCode()).as(fsChannel.body()).isEqualTo(200);
            assertThat(fsChannel.body()).contains("\"appId\":\"" + fsAppId + "\"").doesNotContain("fs-secret");

            String timestamp = String.valueOf(System.currentTimeMillis() / 1000);
            Map<String, Object> dtBody = new LinkedHashMap<>();
            dtBody.put("msgtype", "text");
            dtBody.put("text", Map.of("content", "统计 hello world"));
            dtBody.put("senderStaffId", "dtuser-" + run);
            dtBody.put("senderNick", "钉钉用户");
            dtBody.put("msgId", "dt-msg-" + run);
            dtBody.put("sessionWebhook", dingWebhook);
            String dtJson = JSON.writeValueAsString(dtBody);

            // 非法签名拒绝
            HttpResponse<String> badSign = sendDingCallback(dtKey, timestamp, "bad-sign", dtJson);
            assertThat(badSign.statusCode()).isEqualTo(400);

            String sign = dingSign(timestamp, dtSecret);
            HttpResponse<String> first = sendDingCallback(dtKey, timestamp, sign, dtJson);
            assertThat(first.statusCode()).as(first.body()).isEqualTo(200);
            // 同一 msgId 重放只处理一次
            assertThat(sendDingCallback(dtKey, timestamp, sign, dtJson).statusCode()).isEqualTo(200);

            JsonNode confirmPrompt = await(() -> dingTalkSent.stream()
                    .filter(m -> m.path("text").path("content").asText().contains("需要确认执行工具")).findFirst().orElse(null));
            assertThat(confirmPrompt.path("text").path("content").asText()).contains("同意");

            // 回复「同意」→ 确认通过 → 最终回复发回钉钉会话 Webhook
            Map<String, Object> approveBody = new LinkedHashMap<>();
            approveBody.put("msgtype", "text");
            approveBody.put("text", Map.of("content", "同意"));
            approveBody.put("senderStaffId", "dtuser-" + run);
            approveBody.put("msgId", "dt-msg-approve-" + run);
            approveBody.put("sessionWebhook", dingWebhook);
            assertThat(sendDingCallback(dtKey, timestamp, sign, JSON.writeValueAsString(approveBody)).statusCode())
                    .isEqualTo(200);
            JsonNode finalReply = await(() -> dingTalkSent.stream()
                    .filter(m -> m.path("text").path("content").asText().contains("统计完成：hello world"))
                    .findFirst().orElse(null));
            assertThat(finalReply).isNotNull();
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM im_confirmations WHERE workspace_id = 1 AND status = 'APPROVED'",
                    Integer.class)).isPositive();

            // 飞书 challenge 与 token 校验
            HttpResponse<String> challenge = sendFeishuCallback(fsKey,
                    JSON.writeValueAsString(Map.of("challenge", "abc-123", "token", "fs-token-" + run)), null);
            assertThat(challenge.statusCode()).as(challenge.body()).isEqualTo(200);
            assertThat(JSON.readTree(challenge.body()).path("challenge").asText()).isEqualTo("abc-123");
            assertThat(sendFeishuCallback(fsKey,
                    JSON.writeValueAsString(Map.of("challenge", "abc", "token", "wrong")), null).statusCode())
                    .isEqualTo(400);

            // 飞书消息事件 → Run → 通过开放平台 API 回复
            Map<String, Object> event = new LinkedHashMap<>();
            event.put("token", "fs-token-" + run);
            event.put("header", Map.of("event_type", "im.message.receive_v1", "token", "fs-token-" + run));
            event.put("event", Map.of(
                    "sender", Map.of("sender_id", Map.of("open_id", "ou_" + run)),
                    "message", Map.of("message_id", "om_" + run, "msg_type", "text",
                            "content", JSON.writeValueAsString(Map.of("text", "飞书你好")))));
            String eventJson = JSON.writeValueAsString(event);
            assertThat(sendFeishuCallback(fsKey, eventJson, null).statusCode()).isEqualTo(200);
            JsonNode sent = await(() -> feishuSent.stream()
                    .filter(m -> {
                        String content = m.path("content").asText();
                        return content.contains("回复：") && content.contains("飞书你好");
                    }).findFirst().orElse(null));
            assertThat(sent.path("receive_id").asText()).isEqualTo("ou_" + run);
            assertThat(sent.path("msg_type").asText()).isEqualTo("text");
            assertThat(feishuAuth.get()).isEqualTo("Bearer fs-token-1");

            // 关闭模块后管理接口 404
            assertThat(send("PUT", "/api/v1/admin/settings", Map.of("values", Map.of("features.im-channel", false)),
                    admin, null).statusCode()).isEqualTo(200);
            assertThat(send("GET", "/api/v1/admin/im-channels", null, admin, null).statusCode()).isEqualTo(404);
        } finally {
            dingServer.stop(0);
            feishuServer.stop(0);
        }
    }

    private HttpServer mockDingTalk(List<JsonNode> sent) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/robot/send", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            sent.add(JSON.readTree(body));
            respond(exchange, 200, "{\"errcode\":0,\"errmsg\":\"ok\"}");
        });
        return server;
    }

    private HttpServer mockFeishu(List<JsonNode> sent, AtomicReference<String> auth) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            if ("/open-apis/auth/v3/tenant_access_token/internal".equals(path)) {
                exchange.getRequestBody().readAllBytes();
                respond(exchange, 200, "{\"code\":0,\"tenant_access_token\":\"fs-token-1\",\"expire\":7200}");
            } else if ("/open-apis/im/v1/messages".equals(path)) {
                auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                sent.add(JSON.readTree(body));
                respond(exchange, 200, "{\"code\":0}");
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

    private static String dingSign(String timestamp, String secret) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String raw = Base64.getEncoder().encodeToString(
                mac.doFinal((timestamp + "\n" + secret).getBytes(StandardCharsets.UTF_8)));
        return URLEncoder.encode(raw, StandardCharsets.UTF_8);
    }

    private HttpResponse<String> sendDingCallback(String key, String timestamp, String sign, String body)
            throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + port + "/api/v1/channels/dingtalk/" + key + "/callback"))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/json")
                .header("timestamp", timestamp)
                .header("sign", sign)
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> sendFeishuCallback(String key, String body, String signature) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + port + "/api/v1/channels/feishu/" + key + "/callback"))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        if (signature != null) {
            builder.header("X-Lark-Signature", signature);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static <T> T await(Supplier<T> supplier) throws Exception {
        long deadline = System.currentTimeMillis() + 15_000;
        while (System.currentTimeMillis() < deadline) {
            T value = supplier.get();
            if (value != null) {
                return value;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("等待条件超时");
    }

    private String login() throws Exception {
        HttpResponse<String> login = send("POST", "/api/v1/auth/login",
                Map.of("username", "admin", "password", "plugento-dev"), null, null);
        assertThat(login.statusCode()).isEqualTo(200);
        return login.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private HttpResponse<String> send(String method, String path, Object body, String cookie, String bearer)
            throws Exception {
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
        if (bearer != null) {
            builder.header("Authorization", "Bearer " + bearer);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }
}
