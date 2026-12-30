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

/** 多渠道群聊机器人（ADR-0086）：@ 触发、群会话归属、去重、限流、群内确认权限与飞书交互卡片回调。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "plugento.im-channel.expiry-scan-seconds=3600"
})
@ActiveProfiles("test")
class GroupChatIntegrationTest {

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
    private final List<String> feishuPaths = Collections.synchronizedList(new ArrayList<>());
    private final AtomicReference<String> feishuAuth = new AtomicReference<>();
    private String run;

    @BeforeEach
    void setup() {
        run = Long.toString(System.nanoTime(), 36);
        cleanup();
        slotRegistry.register(SlotType.MODEL_PROVIDER, "test-group-chat-stub", ModelProvider.class, new ModelProvider() {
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
                    onChunk.accept(new ModelChunk("", List.of(new ToolCall("call_group", "text-tools__word_count", args)),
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
            jdbcTemplate.update("DELETE FROM im_group_sessions WHERE workspace_id = 1");
            jdbcTemplate.update("DELETE FROM im_inbound_messages WHERE channel_id IN "
                    + "(SELECT id FROM im_channels WHERE workspace_id = 1)");
            jdbcTemplate.update("DELETE FROM im_channels WHERE workspace_id = 1");
            jdbcTemplate.update("DELETE FROM workspace_settings WHERE workspace_id = 1 AND setting_key IN "
                    + "('features.im-channel', 'channels.confirmTimeoutSeconds', 'channels.groupRateLimitPerMinute')");
            List<Long> userIds = jdbcTemplate.queryForList("SELECT DISTINCT user_id FROM external_identities "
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
        dingTalkSent.clear();
        feishuSent.clear();
        feishuPaths.clear();
    }

    @Test
    @DisplayName("群聊机器人：@ 触发 Run、去重与限流、群内确认仅原触发者可操作、飞书群聊交互卡片与回调")
    void groupChatFlow() throws Exception {
        HttpServer dingServer = mockDingTalk();
        HttpServer feishuServer = mockFeishu();
        dingServer.start();
        feishuServer.start();
        String dingWebhook = "http://127.0.0.1:" + dingServer.getAddress().getPort() + "/robot/send?token=grp";
        String feishuBase = "http://127.0.0.1:" + feishuServer.getAddress().getPort();
        try {
            String admin = login();
            assertThat(send("PUT", "/api/v1/admin/settings", Map.of("values", Map.of(
                    "features.im-channel", true, "channels.confirmTimeoutSeconds", 120,
                    "channels.groupRateLimitPerMinute", 50)), admin).statusCode()).isEqualTo(200);

            // 钉钉群聊渠道（botName + 前缀触发）
            String dtKey = "dtg-" + run;
            String dtSecret = "dtg-secret-" + run;
            HttpResponse<String> dtChannel = send("POST", "/api/v1/admin/im-channels", Map.of(
                    "channelType", "dingtalk", "channelKey", dtKey, "name", "群聊钉钉", "enabled", true,
                    "signingSecret", dtSecret, "botName", "群助手", "groupTriggerPrefix", "!ai"), admin);
            assertThat(dtChannel.statusCode()).as(dtChannel.body()).isEqualTo(200);
            assertThat(dtChannel.body()).contains("\"botName\":\"群助手\"");
            long dtChannelId = JSON.readTree(dtChannel.body()).path("id").asLong();
            String timestamp = String.valueOf(System.currentTimeMillis() / 1000);
            String sign = dingSign(timestamp, dtSecret);
            String convId = "cid_group_" + run;

            // 1) 非 @ 消息忽略（不入去重表、不回复）
            Map<String, Object> plain = dingGroupBody("随便聊聊", "dtu-trigger-" + run, "dt-msg-plain-" + run,
                    dingWebhook, convId, false);
            assertThat(sendDingCallback(dtKey, timestamp, sign, JSON.writeValueAsString(plain)).statusCode())
                    .isEqualTo(200);
            Thread.sleep(300);
            assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM im_inbound_messages WHERE channel_id = ?",
                    Integer.class, dtChannelId)).isZero();
            assertThat(dingTalkSent).isEmpty();

            // 2) @机器人 触发 Run → 群会话归属创建 → 群内弹出确认提示
            Map<String, Object> trigger = dingGroupBody("@群助手 统计 hello world", "dtu-trigger-" + run,
                    "dt-g1-" + run, dingWebhook, convId, true);
            String triggerJson = JSON.writeValueAsString(trigger);
            assertThat(sendDingCallback(dtKey, timestamp, sign, triggerJson).statusCode()).isEqualTo(200);
            JsonNode confirmPrompt = await(() -> dingTalkSent.stream()
                    .filter(m -> m.path("text").path("content").asText().contains("需要确认执行工具"))
                    .findFirst().orElse(null));
            assertThat(confirmPrompt.path("text").path("content").asText()).contains("同意").contains("拒绝");
            Map<String, Object> groupRow = jdbcTemplate.queryForMap(
                    "SELECT session_id, owner_user_id FROM im_group_sessions WHERE channel_type = 'dingtalk' "
                            + "AND channel_key = ? AND conversation_id = ?", dtKey, convId);
            assertThat(((Number) groupRow.get("session_id")).longValue()).isPositive();
            assertThat(((Number) groupRow.get("owner_user_id")).longValue()).isPositive();
            // 同一 msgId 重放：去重忽略
            assertThat(sendDingCallback(dtKey, timestamp, sign, triggerJson).statusCode()).isEqualTo(200);
            Thread.sleep(300);
            assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM im_inbound_messages WHERE channel_id = ?",
                    Integer.class, dtChannelId)).isEqualTo(1L);

            // 3) 群内其他成员回复「同意」被忽略（无权操作）
            Map<String, Object> otherApprove = dingGroupBody("@群助手 同意", "dtu-other-" + run,
                    "dt-g2-" + run, dingWebhook, convId, true);
            assertThat(sendDingCallback(dtKey, timestamp, sign, JSON.writeValueAsString(otherApprove)).statusCode())
                    .isEqualTo(200);
            await(() -> dingTalkSent.stream()
                    .filter(m -> m.path("text").path("content").asText().contains("无权操作"))
                    .findFirst().orElse(null));
            assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM im_confirmations "
                    + "WHERE channel_id = ? AND status = 'PENDING'", Integer.class, dtChannelId)).isPositive();

            // 4) 原触发者回复「同意」→ 确认通过 → 群内收到最终结果
            Map<String, Object> ownerApprove = dingGroupBody("@群助手 同意", "dtu-trigger-" + run,
                    "dt-g3-" + run, dingWebhook, convId, true);
            assertThat(sendDingCallback(dtKey, timestamp, sign, JSON.writeValueAsString(ownerApprove)).statusCode())
                    .isEqualTo(200);
            await(() -> "APPROVED".equals(jdbcTemplate.queryForObject("SELECT status FROM im_confirmations "
                    + "WHERE channel_id = ? ORDER BY id DESC LIMIT 1", String.class, dtChannelId))
                    ? Boolean.TRUE : null);
            await(() -> dingTalkSent.stream()
                    .filter(m -> m.path("text").path("content").asText().contains("统计完成：hello world"))
                    .findFirst().orElse(null));

            // 5) 群聊限流：窗口内超过每分钟上限 → 回复提示并忽略
            assertThat(send("PUT", "/api/v1/admin/settings", Map.of("values", Map.of(
                    "channels.groupRateLimitPerMinute", 1)), admin).statusCode()).isEqualTo(200);
            Map<String, Object> limited = dingGroupBody("@群助手 你好", "dtu-trigger-" + run,
                    "dt-g4-" + run, dingWebhook, convId, true);
            assertThat(sendDingCallback(dtKey, timestamp, sign, JSON.writeValueAsString(limited)).statusCode())
                    .isEqualTo(200);
            await(() -> dingTalkSent.stream()
                    .filter(m -> m.path("text").path("content").asText().contains("过于频繁"))
                    .findFirst().orElse(null));

            // 6) 飞书群聊：mentions @机器人触发 → 回复到群 chat_id（交互卡片）→ 卡片回调确认 → 群内收到结果
            assertThat(send("PUT", "/api/v1/admin/settings", Map.of("values", Map.of(
                    "channels.groupRateLimitPerMinute", 50)), admin).statusCode()).isEqualTo(200);
            String fsKey = "fsg-" + run;
            String fsToken = "fsg-token-" + run;
            String fsAppId = "cli_grp_" + run;
            HttpResponse<String> fsChannel = send("POST", "/api/v1/admin/im-channels", Map.of(
                    "channelType", "feishu", "channelKey", fsKey, "name", "群聊飞书", "enabled", true,
                    "appId", fsAppId, "apiBaseUrl", feishuBase, "appSecret", "fsg-secret-" + run,
                    "verificationToken", fsToken, "botName", "飞书助手"), admin);
            assertThat(fsChannel.statusCode()).as(fsChannel.body()).isEqualTo(200);
            long fsChannelId = JSON.readTree(fsChannel.body()).path("id").asLong();
            String chatId = "oc_group_" + run;
            String feishuUser = "ou_trigger_" + run;
            // 群内未 @ 机器人的消息忽略
            Map<String, Object> silentEvent = feishuGroupEvent(fsToken, feishuUser, "om_silent_" + run, chatId,
                    "路人聊天", null);
            assertThat(sendFeishuCallback(fsKey, JSON.writeValueAsString(silentEvent)).statusCode()).isEqualTo(200);
            Thread.sleep(300);
            assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM im_inbound_messages WHERE channel_id = ?",
                    Integer.class, fsChannelId)).isZero();

            Map<String, Object> fsEvent = feishuGroupEvent(fsToken, feishuUser, "om_g1_" + run, chatId,
                    "@_user_1 统计 hello world",
                    List.of(Map.of("key", "@_user_1", "name", "飞书助手", "id", Map.of("open_id", "ou_bot_" + run))));
            assertThat(sendFeishuCallback(fsKey, JSON.writeValueAsString(fsEvent)).statusCode()).isEqualTo(200);
            JsonNode cardMessage = await(() -> feishuSent.stream()
                    .filter(m -> chatId.equals(m.path("receive_id").asText())
                            && "interactive".equals(m.path("msg_type").asText()))
                    .findFirst().orElse(null));
            assertThat(feishuPaths).anyMatch(path -> path.contains("receive_id_type=chat_id"));
            assertThat(cardMessage.path("content").asText()).contains("需要确认执行工具");
            String taskId = jdbcTemplate.queryForObject("SELECT task_id FROM im_confirmations WHERE channel_id = ? "
                    + "AND conversation_id = ? AND status = 'PENDING' ORDER BY id DESC LIMIT 1",
                    String.class, fsChannelId, chatId);
            // 卡片回调（验签/Token 与解密链路一致；event_id 去重）
            Map<String, Object> cardCallback = new LinkedHashMap<>();
            cardCallback.put("token", fsToken);
            cardCallback.put("header", Map.of("event_type", "card.action.trigger", "token", fsToken,
                    "event_id", "evt_card_" + run));
            cardCallback.put("event", Map.of(
                    "operator", Map.of("open_id", feishuUser),
                    "action", Map.of("value", Map.of("action", "CONFIRM", "payload", taskId)),
                    "context", Map.of("open_chat_id", chatId)));
            String callbackJson = JSON.writeValueAsString(cardCallback);
            assertThat(sendFeishuCallback(fsKey, callbackJson).statusCode()).isEqualTo(200);
            assertThat(sendFeishuCallback(fsKey, callbackJson).statusCode()).isEqualTo(200);
            await(() -> "APPROVED".equals(jdbcTemplate.queryForObject(
                    "SELECT status FROM im_confirmations WHERE task_id = ?", String.class, taskId))
                    ? Boolean.TRUE : null);
            await(() -> feishuSent.stream()
                    .filter(m -> chatId.equals(m.path("receive_id").asText())
                            && m.path("content").asText().contains("统计完成：hello world"))
                    .findFirst().orElse(null));
            assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM im_group_sessions "
                    + "WHERE channel_type = 'feishu' AND channel_key = ? AND conversation_id = ?",
                    Integer.class, fsKey, chatId)).isEqualTo(1);
            assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM im_inbound_messages WHERE channel_id = ? "
                    + "AND msg_id = ?", Integer.class, fsChannelId, "card:evt_card_" + run)).isEqualTo(1);
        } finally {
            dingServer.stop(0);
            feishuServer.stop(0);
        }
    }

    private Map<String, Object> dingGroupBody(String content, String sender, String msgId, String webhook,
            String conversationId, boolean at) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("msgtype", "text");
        body.put("text", Map.of("content", content));
        body.put("senderStaffId", sender);
        body.put("senderNick", sender);
        body.put("msgId", msgId);
        body.put("sessionWebhook", webhook);
        body.put("conversationType", "2");
        body.put("conversationId", conversationId);
        body.put("isInAtList", at);
        return body;
    }

    private Map<String, Object> feishuGroupEvent(String token, String openId, String messageId, String chatId,
            String text, List<Map<String, Object>> mentions) throws Exception {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("message_id", messageId);
        message.put("msg_type", "text");
        message.put("chat_type", "group");
        message.put("chat_id", chatId);
        message.put("content", JSON.writeValueAsString(Map.of("text", text)));
        if (mentions != null) {
            message.put("mentions", mentions);
        }
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("token", token);
        event.put("header", Map.of("event_type", "im.message.receive_v1", "token", token));
        event.put("event", Map.of(
                "sender", Map.of("sender_type", "user", "sender_id", Map.of("open_id", openId)),
                "message", message));
        return event;
    }

    private HttpServer mockDingTalk() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/robot/send", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            dingTalkSent.add(JSON.readTree(body));
            respond(exchange, 200, "{\"errcode\":0,\"errmsg\":\"ok\"}");
        });
        return server;
    }

    private HttpServer mockFeishu() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            if ("/open-apis/auth/v3/tenant_access_token/internal".equals(path)) {
                exchange.getRequestBody().readAllBytes();
                respond(exchange, 200, "{\"code\":0,\"tenant_access_token\":\"fs-token-grp\",\"expire\":7200}");
            } else if ("/open-apis/im/v1/messages".equals(path)) {
                String query = exchange.getRequestURI().getQuery();
                feishuPaths.add(query == null ? "" : query);
                feishuAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                feishuSent.add(JSON.readTree(body));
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

    private HttpResponse<String> sendFeishuCallback(String key, String body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + port + "/api/v1/channels/feishu/" + key + "/callback"))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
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
