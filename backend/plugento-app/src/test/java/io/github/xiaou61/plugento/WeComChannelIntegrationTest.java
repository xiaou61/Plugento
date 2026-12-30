package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.xiaou61.plugento.channel.wecom.WeComChannelService;
import io.github.xiaou61.plugento.channel.wecom.WeComCrypto;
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
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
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
        "plugento.wecom-channel.enabled=true",
        "plugento.wecom-channel.confirm-timeout-seconds=540",
        "plugento.wecom-channel.expiry-scan-seconds=3600"
})
@ActiveProfiles("test")
class WeComChannelIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String CORP_ID = "corp-wecom-test";
    private static final String AGENT_ID = "1000002";
    private static final String CHANNEL_KEY = "test-wecom";
    private static final String CALLBACK_TOKEN = "callback-token-test";
    private static final String AES_KEY = randomAesKey();

    @LocalServerPort
    int port;

    @Autowired
    SlotRegistry slotRegistry;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    WeComChannelService channelService;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();
    private final List<JsonNode> sentMessages = new CopyOnWriteArrayList<>();
    private final AtomicReference<Function<ModelRequest, ModelChunk>> customModel = new AtomicReference<>();

    @BeforeEach
    void scriptedProvider() {
        customModel.set(null);
        slotRegistry.register(SlotType.MODEL_PROVIDER, "test-wecom-stub", ModelProvider.class, new ModelProvider() {
            @Override
            public void stream(ModelRequest request, ModelEndpoint endpoint, Consumer<ModelChunk> onChunk) {
                Function<ModelRequest, ModelChunk> custom = customModel.get();
                if (custom != null) {
                    ModelChunk chunk = custom.apply(request);
                    if (chunk != null) {
                        onChunk.accept(chunk);
                        if (!chunk.done()) {
                            onChunk.accept(new ModelChunk("", List.of(), true, 3, 2));
                        }
                        return;
                    }
                }
                List<ChatMessage> messages = request.messages();
                long toolMessages = messages.stream().filter(m -> "tool".equals(m.role())).count();
                if (toolMessages == 0) {
                    String args = JSON.writeValueAsString(Map.of("text", "hello world"));
                    onChunk.accept(new ModelChunk("", List.of(new ToolCall("call_wc", "text-tools__word_count", args)),
                            true, 3, 2));
                } else {
                    onChunk.accept(new ModelChunk("统计完成：hello world", List.of(), true, 2, 3));
                }
            }
        });
    }

    @Test
    @DisplayName("企业微信双向渠道：回调验签解密、消息触发 Run、互动卡片确认、越权/重复/文本确认与超时")
    void wecomChannelFlow() throws Exception {
        cleanup();
        HttpServer wecom = mockWeCom();
        wecom.start();
        String apiBase = "http://127.0.0.1:" + wecom.getAddress().getPort();
        try {
            String adminToken = login();
            Map<String, Object> providerConfig = new LinkedHashMap<>();
            providerConfig.put("corpId", CORP_ID);
            providerConfig.put("agentId", AGENT_ID);
            providerConfig.put("apiBase", apiBase);
            providerConfig.put("autoProvision", true);
            HttpResponse<String> provider = send("POST", "/api/v1/admin/sso-providers", Map.of(
                    "key", "wecom-channel-test", "kind", "wecom", "name", "企业微信渠道",
                    "enabled", true, "config", providerConfig, "secret", "wecom-secret"), adminToken);
            assertThat(provider.statusCode()).isEqualTo(200);
            long providerId = JSON.readTree(provider.body()).get("id").asLong();
            jdbcTemplate.update("UPDATE sso_providers SET enabled = 1 WHERE id = ?", providerId);

            HttpResponse<String> channel = send("POST", "/api/v1/admin/wecom-channels", Map.of(
                    "channelKey", CHANNEL_KEY, "name", "测试企业微信渠道", "providerId", providerId,
                    "enabled", true, "callbackToken", CALLBACK_TOKEN, "encodingAesKey", AES_KEY), adminToken);
            assertThat(channel.statusCode()).isEqualTo(200);
            assertThat(channel.body()).contains(CHANNEL_KEY).contains("\"hasCallbackToken\":true")
                    .doesNotContain(CALLBACK_TOKEN).doesNotContain(AES_KEY);
            // 平台设置生效：确认超时改为 120 秒
            assertThat(send("PUT", "/api/v1/admin/settings",
                    Map.of("values", Map.of("wecom.confirmTimeoutSeconds", 120)), adminToken).statusCode())
                    .isEqualTo(200);

            WeComCrypto crypto = new WeComCrypto(CALLBACK_TOKEN, AES_KEY, CORP_ID);
            String echostr = crypto.encrypt("hello-wecom");
            HttpResponse<String> verify = send("GET", callbackPath(crypto, "1700000000", "n0", echostr), null, null);
            assertThat(verify.statusCode()).isEqualTo(200);
            assertThat(verify.body()).isEqualTo("hello-wecom");

            // 1) 文本消息触发 Run → 弹出互动卡片确认 → 卡片按钮同意 → 最终回复发回
            HttpResponse<String> msg1 = postMessage(crypto, textXml("zhangsan", "统计 hello world", "msg-1"), "1700000001");
            assertThat(msg1.statusCode()).isEqualTo(200);
            assertThat(msg1.body()).isEqualTo("success");
            // 同一 MsgId 重试只处理一次
            assertThat(postMessage(crypto, textXml("zhangsan", "统计 hello world", "msg-1"), "1700000002")
                    .statusCode()).isEqualTo(200);

            JsonNode card = await(() -> sentMessages.stream()
                    .filter(m -> "template_card".equals(m.path("msgtype").asText()))
                    .findFirst().orElse(null), 15_000);
            String taskId = card.path("template_card").path("task_id").asText();
            assertThat(taskId).startsWith("cf_");
            assertThat(card.path("touser").asText()).isEqualTo("zhangsan");
            assertThat(card.path("template_card").path("card_type").asText()).isEqualTo("button_interaction");
            Long timeoutSeconds = jdbcTemplate.queryForObject(
                    "SELECT TIMESTAMPDIFF(SECOND, created_at, expires_at) FROM channel_confirmations "
                            + "WHERE task_id = ?", Long.class, taskId);
            assertThat(timeoutSeconds).isBetween(115L, 125L);

            assertThat(postCardEvent(crypto, "zhangsan", taskId, "approve", "1700000003").statusCode())
                    .isEqualTo(200);

            await(() -> sentMessages.stream().anyMatch(m -> textOf(m).contains("已同意执行")), 10_000);
            await(() -> sentMessages.stream().anyMatch(m -> textOf(m).contains("统计完成：hello world")), 15_000);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT status FROM channel_confirmations WHERE task_id = ?", String.class, taskId))
                    .isEqualTo("APPROVED");
            Map<String, Object> conv = jdbcTemplate.queryForMap(
                    "SELECT user_id, session_id, last_run_id FROM channel_conversations WHERE external_user_id = 'zhangsan'");
            long runId1 = ((Number) conv.get("last_run_id")).longValue();
            assertThat(jdbcTemplate.queryForObject("SELECT status FROM runs WHERE id = ?", String.class, runId1))
                    .satisfiesAnyOf(s -> assertThat(s).isIn("RUNNING", "COMPLETED", "WAITING_CONFIRMATION"));
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM audit_logs WHERE action = 'channel.wecom.inbound' AND target_id = ?",
                    Long.class, String.valueOf(runId1))).isEqualTo(1L);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM audit_logs WHERE action = 'channel.wecom.confirm' AND target_id = ?",
                    Long.class, String.valueOf(runId1))).isEqualTo(1L);

            // 2) 第二个 Run：无权用户点击被拒绝；发起人文本回复「同意」完成确认
            assertThat(postMessage(crypto, textXml("zhangsan", "再统计一次", "msg-2"), "1700000010")
                    .statusCode()).isEqualTo(200);
            JsonNode card2 = await(() -> sentMessages.stream()
                    .filter(m -> "template_card".equals(m.path("msgtype").asText())
                            && !taskId.equals(m.path("template_card").path("task_id").asText()))
                    .findFirst().orElse(null), 15_000);
            String taskId2 = card2.path("template_card").path("task_id").asText();
            assertThat(postCardEvent(crypto, "lisi", taskId2, "approve", "1700000011").statusCode())
                    .isEqualTo(200);
            await(() -> sentMessages.stream().anyMatch(m -> textOf(m).contains("无权操作")), 10_000);

            assertThat(postMessage(crypto, textXml("zhangsan", "同意", "msg-3"), "1700000012").statusCode())
                    .isEqualTo(200);
            await(() -> "APPROVED".equals(jdbcTemplate.queryForObject(
                    "SELECT status FROM channel_confirmations WHERE task_id = ?", String.class, taskId2))
                    ? Boolean.TRUE : null, 10_000);
            await(() -> sentMessages.stream().filter(m -> textOf(m).contains("统计完成：hello world")).count() >= 2,
                    15_000);

            // 3) 第三个 Run：确认超时自动按拒绝处理
            assertThat(postMessage(crypto, textXml("zhangsan", "第三次统计", "msg-4"), "1700000020")
                    .statusCode()).isEqualTo(200);
            JsonNode card3 = await(() -> sentMessages.stream()
                    .filter(m -> "template_card".equals(m.path("msgtype").asText())
                            && !taskId.equals(m.path("template_card").path("task_id").asText())
                            && !taskId2.equals(m.path("template_card").path("task_id").asText()))
                    .findFirst().orElse(null), 15_000);
            String taskId3 = card3.path("template_card").path("task_id").asText();
            jdbcTemplate.update("UPDATE channel_confirmations SET expires_at = ? WHERE task_id = ?",
                    java.sql.Timestamp.from(Instant.now().minusSeconds(5)), taskId3);
            channelService.expirePending(Instant.now());
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT status FROM channel_confirmations WHERE task_id = ?", String.class, taskId3))
                    .isEqualTo("EXPIRED");
            await(() -> sentMessages.stream().anyMatch(m -> textOf(m).contains("确认已超时")), 10_000);

            // 停用渠道后回调 404
            long channelId = jdbcTemplate.queryForObject(
                    "SELECT id FROM wecom_channels WHERE channel_key = ?", Long.class, CHANNEL_KEY);
            assertThat(send("PATCH", "/api/v1/admin/wecom-channels/" + channelId,
                    Map.of("enabled", false), adminToken).statusCode()).isEqualTo(200);
            assertThat(postMessage(crypto, textXml("zhangsan", "hello", "msg-5"), "1700000030").statusCode())
                    .isEqualTo(404);
        } finally {
            wecom.stop(0);
            cleanup();
        }
    }


    @Test
    @DisplayName("企业微信澄清：ask_user_question 渲染为文本 + 编号，回复编号映射为选项文字发起下一轮")
    void wecomClarifyQuestionNumberedReply() throws Exception {
        cleanup();
        HttpServer wecom = mockWeCom();
        wecom.start();
        String apiBase = "http://127.0.0.1:" + wecom.getAddress().getPort();
        try {
            String adminToken = login();
            Map<String, Object> providerConfig = new LinkedHashMap<>();
            providerConfig.put("corpId", CORP_ID);
            providerConfig.put("agentId", AGENT_ID);
            providerConfig.put("apiBase", apiBase);
            providerConfig.put("autoProvision", true);
            HttpResponse<String> provider = send("POST", "/api/v1/admin/sso-providers", Map.of(
                    "key", "wecom-channel-test", "kind", "wecom", "name", "企业微信渠道",
                    "enabled", true, "config", providerConfig, "secret", "wecom-secret"), adminToken);
            assertThat(provider.statusCode()).isEqualTo(200);
            long providerId = JSON.readTree(provider.body()).get("id").asLong();
            jdbcTemplate.update("UPDATE sso_providers SET enabled = 1 WHERE id = ?", providerId);
            HttpResponse<String> channel = send("POST", "/api/v1/admin/wecom-channels", Map.of(
                    "channelKey", CHANNEL_KEY, "name", "测试企业微信渠道", "providerId", providerId,
                    "enabled", true, "callbackToken", CALLBACK_TOKEN, "encodingAesKey", AES_KEY), adminToken);
            assertThat(channel.statusCode()).isEqualTo(200);
            assertThat(send("PUT", "/api/v1/admin/settings", Map.of("values",
                    Map.of("features.intent", true, "intent.clarify", true)), adminToken).statusCode())
                    .isEqualTo(200);

            List<String> userInputs = Collections.synchronizedList(new ArrayList<>());
            customModel.set(request -> {
                List<ChatMessage> messages = request.messages();
                ChatMessage last = messages.isEmpty() ? null : messages.get(messages.size() - 1);
                if (last != null && "tool".equals(last.role())) {
                    return new ModelChunk("好的。", List.of(), true, 2, 3);
                }
                String lastUser = "";
                for (int i = messages.size() - 1; i >= 0; i--) {
                    if ("user".equals(messages.get(i).role())) {
                        lastUser = messages.get(i).content() == null ? "" : messages.get(i).content();
                        break;
                    }
                }
                userInputs.add(lastUser);
                if (lastUser.endsWith("上月")) {
                    return new ModelChunk("收到，按上月核对。", List.of(), true, 2, 3);
                }
                String args = "{\"questions\":[{\"header\":\"对账月份\",\"question\":\"请问要对账哪个月份？\","
                        + "\"options\":[{\"label\":\"上月\"},{\"label\":\"本月\"}]}]}";
                return new ModelChunk("", List.of(new ToolCall("call_q", "ask_user_question", args)), true, 3, 2);
            });

            WeComCrypto crypto = new WeComCrypto(CALLBACK_TOKEN, AES_KEY, CORP_ID);
            assertThat(postMessage(crypto, textXml("zhangsan", "帮我核对一下对账差异", "msg-q1"), "1700000101")
                    .statusCode()).isEqualTo(200);
            await(() -> sentMessages.stream().anyMatch(m -> textOf(m).contains("1. 上月")
                    && textOf(m).contains("2. 本月") && textOf(m).contains("请问要对账哪个月份？")), 15_000);
            await(() -> sentMessages.stream().anyMatch(m -> textOf(m).contains("好的。")), 15_000);

            assertThat(postMessage(crypto, textXml("zhangsan", "1", "msg-q2"), "1700000102").statusCode())
                    .isEqualTo(200);
            await(() -> sentMessages.stream().anyMatch(m -> textOf(m).contains("收到，按上月核对。")), 15_000);
            assertThat(userInputs).anyMatch(text -> text.contains("帮我核对一下对账差异"));
            assertThat(userInputs).anyMatch(text -> text.endsWith("上月"));
            assertThat(userInputs).noneMatch(text -> text.endsWith("：1") || text.equals("1"));
        } finally {
            wecom.stop(0);
            cleanup();
        }
    }

    private static String textOf(JsonNode message) {
        return message.path("text").path("content").asText("");
    }

    private HttpServer mockWeCom() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            byte[] requestBody = exchange.getRequestBody().readAllBytes();
            if (path.endsWith("/cgi-bin/gettoken")) {
                json(exchange, 200, "{\"errcode\":0,\"access_token\":\"wecom-at\",\"expires_in\":7200}");
            } else if (path.endsWith("/cgi-bin/message/send")) {
                sentMessages.add(JSON.readTree(new String(requestBody, StandardCharsets.UTF_8)));
                json(exchange, 200, "{\"errcode\":0,\"errmsg\":\"ok\"}");
            } else {
                json(exchange, 404, "{\"errcode\":404}");
            }
        });
        return server;
    }

    private static void json(HttpExchange exchange, int status, String body) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private HttpResponse<String> postCardEvent(WeComCrypto crypto, String fromUser, String taskId, String eventKey,
            String timestamp) throws Exception {
        return postMessage(crypto, cardEventXml(fromUser, taskId, eventKey), timestamp);
    }

    private HttpResponse<String> postMessage(WeComCrypto crypto, String innerXml, String timestamp) throws Exception {
        String encrypt = crypto.encrypt(innerXml);
        String outerXml = "<xml><ToUserName><![CDATA[" + CORP_ID + "]]></ToUserName>"
                + "<Encrypt><![CDATA[" + encrypt + "]]></Encrypt>"
                + "<AgentID><![CDATA[" + AGENT_ID + "]]></AgentID></xml>";
        String nonce = "nonce-" + timestamp;
        String signature = crypto.signature(timestamp, nonce, encrypt);
        HttpRequest request = HttpRequest.newBuilder(uri(
                        "/api/v1/channels/wecom/" + CHANNEL_KEY + "/callback?msg_signature=" + signature
                                + "&timestamp=" + timestamp + "&nonce=" + nonce))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "text/xml")
                .POST(HttpRequest.BodyPublishers.ofString(outerXml, StandardCharsets.UTF_8))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private String callbackPath(WeComCrypto crypto, String timestamp, String nonce, String echostr) {
        String signature = crypto.signature(timestamp, nonce, echostr);
        return "/api/v1/channels/wecom/" + CHANNEL_KEY + "/callback?msg_signature=" + signature
                + "&timestamp=" + timestamp + "&nonce=" + nonce + "&echostr=" + enc(echostr);
    }

    private static String textXml(String fromUser, String content, String msgId) {
        return "<xml><ToUserName><![CDATA[" + CORP_ID + "]]></ToUserName>"
                + "<FromUserName><![CDATA[" + fromUser + "]]></FromUserName>"
                + "<CreateTime>1700000000</CreateTime>"
                + "<MsgType><![CDATA[text]]></MsgType>"
                + "<Content><![CDATA[" + content + "]]></Content>"
                + "<MsgId>" + msgId + "</MsgId>"
                + "<AgentID>" + AGENT_ID + "</AgentID></xml>";
    }

    private static String cardEventXml(String fromUser, String taskId, String eventKey) {
        return "<xml><ToUserName><![CDATA[" + CORP_ID + "]]></ToUserName>"
                + "<FromUserName><![CDATA[" + fromUser + "]]></FromUserName>"
                + "<CreateTime>1700000000</CreateTime>"
                + "<MsgType><![CDATA[event]]></MsgType>"
                + "<Event><![CDATA[template_card_event]]></Event>"
                + "<EventKey><![CDATA[" + eventKey + "]]></EventKey>"
                + "<TaskId><![CDATA[" + taskId + "]]></TaskId>"
                + "<AgentID>" + AGENT_ID + "</AgentID></xml>";
    }

    private String login() throws Exception {
        HttpResponse<String> response = send("POST", "/api/v1/auth/login",
                Map.of("username", "admin", "password", "plugento-dev"), null);
        assertThat(response.statusCode()).isEqualTo(200);
        return response.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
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

    private static <T> T await(Supplier<T> supplier, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            T value = supplier.get();
            if (value != null && !Boolean.FALSE.equals(value)) {
                return value;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("等待条件超时");
    }

    private void cleanup() {
        try {
            List<Long> channelIds = jdbcTemplate.queryForList(
                    "SELECT id FROM wecom_channels WHERE channel_key = ?", Long.class, CHANNEL_KEY);
            for (Long id : channelIds) {
                jdbcTemplate.update("DELETE FROM channel_confirmations WHERE channel_id = ?", id);
                jdbcTemplate.update("DELETE FROM channel_conversations WHERE channel_id = ?", id);
                jdbcTemplate.update("DELETE FROM channel_inbound_messages WHERE channel_id = ?", id);
            }
            jdbcTemplate.update("DELETE FROM wecom_channels WHERE channel_key = ?", CHANNEL_KEY);
            jdbcTemplate.update("DELETE FROM sso_providers WHERE provider_key = 'wecom-channel-test'");
            List<Long> userIds = jdbcTemplate.queryForList(
                    "SELECT user_id FROM external_identities WHERE provider_kind = 'wecom' AND issuer = ? "
                            + "AND subject IN ('zhangsan', 'lisi')", Long.class, CORP_ID);
            for (Long userId : userIds) {
                jdbcTemplate.update("DELETE FROM memberships WHERE user_id = ?", userId);
                jdbcTemplate.update("DELETE FROM auth_sessions WHERE user_id = ?", userId);
                jdbcTemplate.update("DELETE FROM users WHERE id = ?", userId);
            }
            jdbcTemplate.update("DELETE FROM external_identities WHERE provider_kind = 'wecom' AND issuer = ?",
                    CORP_ID);
            jdbcTemplate.update("DELETE FROM workspace_settings WHERE workspace_id = 1 "
                    + "AND setting_key IN ('wecom.confirmTimeoutSeconds', 'features.intent', 'intent.clarify')");
        } catch (RuntimeException ignored) {
            // 清理失败不阻塞测试结果
        }
    }

    private static String randomAesKey() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
