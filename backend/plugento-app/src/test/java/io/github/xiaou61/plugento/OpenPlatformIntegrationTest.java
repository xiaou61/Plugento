package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.kernel.api.core.ChatMessage;
import io.github.xiaou61.plugento.kernel.api.model.ModelChunk;
import io.github.xiaou61.plugento.kernel.api.model.ModelEndpoint;
import io.github.xiaou61.plugento.kernel.api.model.ModelProvider;
import io.github.xiaou61.plugento.kernel.api.model.ModelRequest;
import io.github.xiaou61.plugento.kernel.api.slot.SlotType;
import io.github.xiaou61.plugento.kernel.slot.SlotRegistry;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

/**
 * 开放平台剩余项（ADR-0085）：OAuth2 应用（client_credentials）、应用级 API Key、网页嵌入与
 * 应用包签名导出/导入（含篡改拒绝与旧包兼容）。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "plugento.knowledge.enabled=true",
        "plugento.open-platform.app-package-signing-key=test-open-platform-signing-key"
})
@ActiveProfiles("test")
class OpenPlatformIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SIGNING_KEY = "test-open-platform-signing-key";

    @LocalServerPort
    int port;

    @Autowired
    SlotRegistry slotRegistry;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @BeforeEach
    void registerStubModel() {
        slotRegistry.register(SlotType.MODEL_PROVIDER, "open-platform-test-stub", ModelProvider.class,
                new ModelProvider() {
                    @Override
                    public void stream(ModelRequest request, ModelEndpoint endpoint,
                            Consumer<ModelChunk> onChunk) {
                        String lastUser = "";
                        for (ChatMessage message : request.messages()) {
                            if ("user".equals(message.role())) {
                                lastUser = message.content();
                            }
                        }
                        onChunk.accept(new ModelChunk("回复:" + lastUser, List.of(), false, null, null));
                        onChunk.accept(new ModelChunk("", List.of(), true, 3, 5));
                    }
                });
    }

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM oauth_access_tokens WHERE client_id IN "
                + "(SELECT id FROM oauth_clients WHERE name LIKE 'op-test-%')");
        jdbcTemplate.update("DELETE FROM oauth_clients WHERE name LIKE 'op-test-%'");
        jdbcTemplate.update("DELETE FROM app_api_keys WHERE name LIKE 'op-test-%'");
        jdbcTemplate.update("DELETE FROM embed_conversations WHERE embed_app_id IN "
                + "(SELECT id FROM embed_apps WHERE name LIKE 'op-test-%')");
        jdbcTemplate.update("DELETE FROM embed_apps WHERE name LIKE 'op-test-%'");
        List<Long> sessionIds = jdbcTemplate.queryForList(
                "SELECT id FROM sessions WHERE workspace_id = 1 AND (title LIKE 'op-test-%' "
                        + "OR title LIKE '网页嵌入：op-test-%')",
                Long.class);
        for (Long sessionId : sessionIds) {
            jdbcTemplate.update("DELETE FROM messages WHERE session_id = ?", sessionId);
            jdbcTemplate.update("DELETE FROM session_events WHERE session_id = ?", sessionId);
            jdbcTemplate.update("DELETE FROM session_members WHERE session_id = ?", sessionId);
            jdbcTemplate.update("DELETE FROM runs WHERE session_id = ?", sessionId);
            jdbcTemplate.update("DELETE FROM sessions WHERE id = ?", sessionId);
        }
        jdbcTemplate.update("DELETE FROM agent_token_quotas WHERE agent_profile_id IN "
                + "(SELECT id FROM agent_profiles WHERE workspace_id = 1 AND name LIKE 'op-test-%')");
        jdbcTemplate.update("DELETE FROM agent_profiles WHERE workspace_id = 1 AND name LIKE 'op-test-%'");
        jdbcTemplate.update("DELETE FROM skills WHERE workspace_id = 1 AND skill_key LIKE 'op-test-%'");
        jdbcTemplate.update("DELETE FROM knowledge_bases WHERE workspace_id = 1 AND kb_key LIKE 'op-test-%'");
        jdbcTemplate.update("DELETE FROM workspace_settings WHERE workspace_id = 1 "
                + "AND setting_key IN ('features.knowledge', 'features.workflow')");
    }

    @Test
    @DisplayName("OAuth2 应用：secret 只回显一次、client_credentials 换 token（JSON/表单/scope 收窄）、scope 越权 403、停用/过期/删除拒绝、审计无明文")
    void oauthClientFlow() throws Exception {
        String admin = login("admin", "plugento-dev");
        HttpResponse<String> created = send("POST", "/api/v1/admin/oauth-clients",
                Map.of("name", "op-test-oauth", "scopes", List.of("chat", "knowledge")), admin);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        JsonNode createdNode = JSON.readTree(created.body());
        long clientRowId = createdNode.path("client").path("id").asLong();
        String clientId = createdNode.path("client").path("clientId").asText();
        String clientSecret = createdNode.path("clientSecret").asText();
        assertThat(clientId).startsWith("plg_");
        assertThat(clientSecret).startsWith("ocs_");
        assertThat(createdNode.path("client").path("secretPrefix").asText())
                .isEqualTo(clientSecret.substring(0, 12));
        assertThat(createdNode.path("client").path("scopes").toString()).contains("chat").contains("knowledge");

        // 列表只显示前缀，不回显明文
        HttpResponse<String> list = send("GET", "/api/v1/admin/oauth-clients?page=1&size=100", null, admin);
        assertThat(list.statusCode()).isEqualTo(200);
        assertThat(list.body()).contains(clientId).contains(clientSecret.substring(0, 12))
                .doesNotContain(clientSecret);

        // JSON 交换 token
        HttpResponse<String> tokenResp = sendNoAuth("POST", "/api/v1/oauth/token", Map.of(
                "grant_type", "client_credentials", "client_id", clientId, "client_secret", clientSecret), null);
        assertThat(tokenResp.statusCode()).as(tokenResp.body()).isEqualTo(200);
        JsonNode tokenNode = JSON.readTree(tokenResp.body());
        String token = tokenNode.path("access_token").asText();
        assertThat(token).startsWith("oat_");
        assertThat(tokenNode.path("token_type").asText()).isEqualTo("Bearer");
        assertThat(tokenNode.path("expires_in").asLong()).isEqualTo(3600);
        assertThat(tokenNode.path("scope").asText()).contains("chat").contains("knowledge");

        // 允许的接口 200；管理端与未映射路径 403
        assertThat(sendBearer("GET", "/api/v1/agents", null, token).statusCode()).isEqualTo(200);
        assertThat(sendBearer("GET", "/api/v1/auth/me", null, token).statusCode()).isEqualTo(200);
        HttpResponse<String> deniedAdmin = sendBearer("GET", "/api/v1/admin/settings", null, token);
        assertThat(deniedAdmin.statusCode()).isEqualTo(403);
        assertThat(deniedAdmin.body()).contains("访问凭证缺少所需权限范围：admin");
        assertThat(sendBearer("GET", "/api/v1/admin/oauth-clients", null, token).statusCode()).isEqualTo(403);

        // 表单方式换 token 并收窄 scope 到 knowledge：chat 路径被拒绝
        String form = "grant_type=client_credentials&client_id=" + enc(clientId) + "&client_secret="
                + enc(clientSecret) + "&scope=" + enc("knowledge");
        HttpResponse<String> formToken = sendForm("/api/v1/oauth/token", form, null);
        assertThat(formToken.statusCode()).as(formToken.body()).isEqualTo(200);
        String knowledgeToken = JSON.readTree(formToken.body()).path("access_token").asText();
        assertThat(JSON.readTree(formToken.body()).path("scope").asText()).isEqualTo("knowledge");
        assertThat(sendBearer("GET", "/api/v1/agents", null, knowledgeToken).statusCode()).isEqualTo(403);
        assertThat(sendBearer("GET", "/api/v1/auth/me", null, knowledgeToken).statusCode()).isEqualTo(200);

        // 非法 scope 与错误密钥
        assertThat(sendNoAuth("POST", "/api/v1/oauth/token", Map.of(
                "grant_type", "client_credentials", "client_id", clientId, "client_secret", clientSecret,
                "scope", "admin"), null).statusCode()).isEqualTo(400);
        assertThat(sendNoAuth("POST", "/api/v1/oauth/token", Map.of(
                "grant_type", "client_credentials", "client_id", clientId, "client_secret", "wrong"), null)
                .statusCode()).isEqualTo(401);
        assertThat(sendNoAuth("POST", "/api/v1/oauth/token", Map.of(
                "grant_type", "password", "client_id", clientId, "client_secret", clientSecret), null)
                .statusCode()).isEqualTo(400);

        // 停用客户端：换 token 与使用已有 token 均 401
        HttpResponse<String> disabled = send("PATCH", "/api/v1/admin/oauth-clients/" + clientRowId,
                Map.of("enabled", false), admin);
        assertThat(disabled.statusCode()).as(disabled.body()).isEqualTo(200);
        assertThat(sendNoAuth("POST", "/api/v1/oauth/token", Map.of(
                "grant_type", "client_credentials", "client_id", clientId, "client_secret", clientSecret), null)
                .statusCode()).isEqualTo(401);
        assertThat(sendBearer("GET", "/api/v1/agents", null, token).statusCode()).isEqualTo(401);
        assertThat(send("PATCH", "/api/v1/admin/oauth-clients/" + clientRowId,
                Map.of("enabled", true), admin).statusCode()).isEqualTo(200);

        // 过期 token 401
        HttpResponse<String> freshResp = sendNoAuth("POST", "/api/v1/oauth/token", Map.of(
                "grant_type", "client_credentials", "client_id", clientId, "client_secret", clientSecret), null);
        String freshToken = JSON.readTree(freshResp.body()).path("access_token").asText();
        jdbcTemplate.update("UPDATE oauth_access_tokens SET expires_at = DATE_SUB(NOW(3), INTERVAL 1 DAY) "
                + "WHERE client_id = ? AND token_prefix = ?", clientRowId, freshToken.substring(0, 12));
        HttpResponse<String> expired = sendBearer("GET", "/api/v1/agents", null, freshToken);
        assertThat(expired.statusCode()).isEqualTo(401);
        assertThat(expired.body()).contains("已过期");

        // 删除客户端：token 立即失效，列表清空，审计记录且不含明文 secret
        assertThat(sendBearer("GET", "/api/v1/agents", null, token).statusCode()).isEqualTo(200);
        assertThat(send("DELETE", "/api/v1/admin/oauth-clients/" + clientRowId, null, admin).statusCode())
                .isEqualTo(204);
        assertThat(sendBearer("GET", "/api/v1/agents", null, token).statusCode()).isEqualTo(401);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE action IN "
                        + "('oauth-client.create','oauth-client.update','oauth-client.delete')", Long.class))
                .isGreaterThanOrEqualTo(3);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE request_json LIKE ? OR changes_json LIKE ?",
                Long.class, "%" + clientSecret + "%", "%" + clientSecret + "%")).isZero();
    }

    @Test
    @DisplayName("应用级 API Key：创建只回显一次、X-API-Key/Bearer 鉴权、绑定 Agent 限制、启停/过期/删除、审计无明文")
    void appApiKeyFlow() throws Exception {
        String admin = login("admin", "plugento-dev");
        String suffix = Long.toString(System.nanoTime(), 36);
        long agentId = createAgent(admin, "op-test-key-agent-" + suffix);
        long otherAgentId = createAgent(admin, "op-test-key-agent-other-" + suffix);
        List<Long> sessionIds = new ArrayList<>();
        try {
            HttpResponse<String> created = send("POST", "/api/v1/admin/api-keys",
                    Map.of("name", "op-test-key", "scopes", List.of("chat"), "expiresInDays", 30), admin);
            assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
            JsonNode createdNode = JSON.readTree(created.body());
            long keyId = createdNode.path("key").path("id").asLong();
            String apiKey = createdNode.path("apiKey").asText();
            assertThat(apiKey).startsWith("pak_");
            assertThat(createdNode.path("key").path("keyPrefix").asText()).isEqualTo(apiKey.substring(0, 12));
            assertThat(send("GET", "/api/v1/admin/api-keys?page=1&size=100", null, admin).body())
                    .contains(apiKey.substring(0, 12)).doesNotContain(apiKey);

            // X-API-Key 与 Authorization: Bearer 均可鉴权
            assertThat(sendHeader("GET", "/api/v1/agents", null, "X-API-Key", apiKey).statusCode()).isEqualTo(200);
            assertThat(sendBearer("GET", "/api/v1/auth/me", null, apiKey).statusCode()).isEqualTo(200);
            HttpResponse<String> denied = sendHeader("GET", "/api/v1/admin/settings", null, "X-API-Key", apiKey);
            assertThat(denied.statusCode()).isEqualTo(403);
            assertThat(denied.body()).contains("访问凭证缺少所需权限范围：admin");

            // 绑定 Agent：创建会话自动绑定、指定其他 Agent 403；对绑定 Agent 会话发起 Run 同步返回回复
            HttpResponse<String> bound = send("POST", "/api/v1/admin/api-keys",
                    Map.of("name", "op-test-key-bound", "agentProfileId", agentId, "scopes", List.of("chat")),
                    admin);
            assertThat(bound.statusCode()).as(bound.body()).isEqualTo(200);
            JsonNode boundNode = JSON.readTree(bound.body());
            long boundKeyId = boundNode.path("key").path("id").asLong();
            String boundKey = boundNode.path("apiKey").asText();
            assertThat(boundNode.path("key").path("agentProfileId").asLong()).isEqualTo(agentId);

            assertThat(sendHeader("POST", "/api/v1/sessions",
                    Map.of("title", "op-test-session-x", "agentProfileId", otherAgentId), "X-API-Key", boundKey)
                    .statusCode()).isEqualTo(403);
            HttpResponse<String> sessionResp = sendHeader("POST", "/api/v1/sessions",
                    Map.of("title", "op-test-session-bound"), "X-API-Key", boundKey);
            assertThat(sessionResp.statusCode()).as(sessionResp.body()).isEqualTo(200);
            JsonNode sessionNode = JSON.readTree(sessionResp.body());
            long sessionId = sessionNode.path("id").asLong();
            sessionIds.add(sessionId);
            assertThat(sessionNode.path("agentProfileId").asLong()).isEqualTo(agentId);
            HttpResponse<String> runResp = sendHeader("POST", "/api/v1/sessions/" + sessionId + "/runs",
                    Map.of("content", "你好 API Key"), "X-API-Key", boundKey);
            assertThat(runResp.statusCode()).as(runResp.body()).isEqualTo(200);
            JsonNode finishedRun = awaitRun(boundKey, JSON.readTree(runResp.body()).path("id").asLong());
            assertThat(finishedRun.path("status").asText()).isEqualTo("COMPLETED");
            JsonNode detail = JSON.readTree(sendBearer("GET", "/api/v1/sessions/" + sessionId, null, boundKey).body());
            assertThat(detail.path("messages").toString()).contains("回复:").contains("你好 API Key");

            // 其他 Agent 会话拒绝（即使同一 API Key 有 chat scope）
            HttpResponse<String> otherSession = send("POST", "/api/v1/sessions",
                    Map.of("title", "op-test-session-other-" + suffix, "agentProfileId", otherAgentId), admin);
            long otherSessionId = JSON.readTree(otherSession.body()).path("id").asLong();
            sessionIds.add(otherSessionId);
            assertThat(sendHeader("POST", "/api/v1/sessions/" + otherSessionId + "/runs",
                    Map.of("content", "越权"), "X-API-Key", boundKey).statusCode()).isEqualTo(403);

            // 停用/启用、清除绑定、删除
            assertThat(send("PATCH", "/api/v1/admin/api-keys/" + boundKeyId,
                    Map.of("enabled", false), admin).statusCode()).isEqualTo(200);
            assertThat(sendHeader("GET", "/api/v1/agents", null, "X-API-Key", boundKey).statusCode())
                    .isEqualTo(401);
            assertThat(send("PATCH", "/api/v1/admin/api-keys/" + boundKeyId,
                    Map.of("enabled", true, "agentProfileId", 0), admin).body())
                    .contains("\"agentProfileId\":null");

            // 过期 401
            jdbcTemplate.update("UPDATE app_api_keys SET expires_at = DATE_SUB(NOW(3), INTERVAL 1 DAY) "
                    + "WHERE id = ?", keyId);
            HttpResponse<String> expired = sendHeader("GET", "/api/v1/agents", null, "X-API-Key", apiKey);
            assertThat(expired.statusCode()).isEqualTo(401);
            assertThat(expired.body()).contains("已过期");

            // 删除 204 后 401
            assertThat(send("DELETE", "/api/v1/admin/api-keys/" + keyId, null, admin).statusCode()).isEqualTo(204);
            assertThat(sendHeader("GET", "/api/v1/agents", null, "X-API-Key", apiKey).statusCode()).isEqualTo(401);

            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM audit_logs WHERE action IN ('api-key.create','api-key.update','api-key.delete')",
                    Long.class)).isGreaterThanOrEqualTo(3);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM audit_logs WHERE request_json LIKE ? OR changes_json LIKE ?",
                    Long.class, "%" + apiKey + "%", "%" + apiKey + "%")).isZero();
        } finally {
            for (Long sessionId : sessionIds) {
                send("DELETE", "/api/v1/sessions/" + sessionId, null, admin);
            }
        }
    }

    @Test
    @DisplayName("网页嵌入：配置/公开端点款、Origin 白名单与同源、访客会话隔离复用、长度/404/停用校验与审计")
    void embedFlow() throws Exception {
        String admin = login("admin", "plugento-dev");
        String suffix = Long.toString(System.nanoTime(), 36);
        long agentId = createAgent(admin, "op-test-embed-agent-" + suffix);
        List<Long> appIds = new ArrayList<>();
        try {
            HttpResponse<String> created = send("POST", "/api/v1/admin/embed-apps", Map.of(
                    "name", "op-test-embed-" + suffix, "agentProfileId", agentId,
                    "title", "测试小助手", "allowedOrigins", List.of("https://allowed.example.com/")), admin);
            assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
            JsonNode appNode = JSON.readTree(created.body());
            long appId = appNode.path("id").asLong();
            appIds.add(appId);
            String publicKey = appNode.path("publicKey").asText();
            assertThat(publicKey).startsWith("emb_");
            assertThat(appNode.path("allowedOrigins").toString()).contains("https://allowed.example.com");
            assertThat(appNode.path("title").asText()).isEqualTo("测试小助手");

            String origin = "https://allowed.example.com";
            // config：允许来源 200 并回 CORS 头；非白名单 403；无 Origin 200
            HttpResponse<String> config = sendHeader("GET", "/api/v1/public/embed/" + publicKey + "/config",
                    null, "Origin", origin);
            assertThat(config.statusCode()).as(config.body()).isEqualTo(200);
            assertThat(config.body()).contains("测试小助手");
            assertThat(config.headers().firstValue("Access-Control-Allow-Origin")).contains(origin);
            assertThat(sendHeader("GET", "/api/v1/public/embed/" + publicKey + "/config",
                    null, "Origin", "https://evil.example.com").statusCode()).isEqualTo(403);
            assertThat(send("GET", "/api/v1/public/embed/" + publicKey + "/config", null, null)
                    .statusCode()).isEqualTo(200);

            // widget.js 与 page
            HttpResponse<String> widget = sendHeader("GET", "/api/v1/public/embed/" + publicKey + "/widget.js",
                    null, "Origin", origin);
            assertThat(widget.statusCode()).as(widget.body()).isEqualTo(200);
            assertThat(widget.headers().firstValue("Content-Type").orElse("")).contains("javascript");
            assertThat(widget.body()).contains(publicKey).contains("测试小助手");
            assertThat(sendHeader("GET", "/api/v1/public/embed/" + publicKey + "/widget.js",
                    null, "Origin", "https://evil.example.com").statusCode()).isEqualTo(403);
            HttpResponse<String> page = sendHeader("GET", "/api/v1/public/embed/" + publicKey + "/page",
                    null, "Origin", origin);
            assertThat(page.statusCode()).as(page.body()).isEqualTo(200);
            assertThat(page.body()).contains("测试小助手").contains("chat-form");

            // 发送消息：同步返回回复文本，同一 visitor 复用会话、不同 visitor 隔离
            HttpResponse<String> msg1 = sendHeader("POST", "/api/v1/public/embed/" + publicKey + "/messages",
                    Map.of("visitorId", "visitor_0001", "message", "你好嵌入"), "Origin", origin);
            assertThat(msg1.statusCode()).as(msg1.body()).isEqualTo(200);
            JsonNode reply1 = JSON.readTree(msg1.body());
            assertThat(reply1.path("reply").asText()).contains("回复:").contains("你好嵌入");
            assertThat(reply1.path("status").asText()).isEqualTo("COMPLETED");
            assertThat(reply1.path("visitorId").asText()).isEqualTo("visitor_0001");
            assertThat(msg1.headers().firstValue("Access-Control-Allow-Origin")).contains(origin);

            HttpResponse<String> msg2 = sendHeader("POST", "/api/v1/public/embed/" + publicKey + "/messages",
                    Map.of("visitorId", "visitor_0001", "message", "第二轮"), "Origin", origin);
            assertThat(msg2.statusCode()).as(msg2.body()).isEqualTo(200);
            assertThat(msg2.body()).contains("回复:").contains("第二轮");
            List<Long> sessionIds = jdbcTemplate.queryForList(
                    "SELECT session_id FROM embed_conversations WHERE embed_app_id = ?", Long.class, appId);
            assertThat(sessionIds).hasSize(1);

            HttpResponse<String> msg3 = sendHeader("POST", "/api/v1/public/embed/" + publicKey + "/messages",
                    Map.of("visitorId", "visitor_0002", "message", "另一个访客"), "Origin", origin);
            assertThat(msg3.statusCode()).as(msg3.body()).isEqualTo(200);
            List<Long> twoSessions = jdbcTemplate.queryForList(
                    "SELECT session_id FROM embed_conversations WHERE embed_app_id = ?", Long.class, appId);
            assertThat(twoSessions).hasSize(2);
            assertThat(twoSessions.get(0)).isNotEqualTo(twoSessions.get(1));

            // 非白名单来源 403；默认不传 visitorId 自动生成
            assertThat(sendHeader("POST", "/api/v1/public/embed/" + publicKey + "/messages",
                    Map.of("visitorId", "visitor_0003", "message", "恶意来源"), "Origin",
                    "https://evil.example.com").statusCode()).isEqualTo(403);
            HttpResponse<String> anon = sendHeader("POST", "/api/v1/public/embed/" + publicKey + "/messages",
                    Map.of("message", "匿名"), "Origin", origin);
            assertThat(anon.statusCode()).as(anon.body()).isEqualTo(200);
            assertThat(JSON.readTree(anon.body()).path("visitorId").asText()).startsWith("v_");

            // 校验：空/超长消息 400、非法 visitorId 400、不存在 publicKey 404
            assertThat(sendHeader("POST", "/api/v1/public/embed/" + publicKey + "/messages",
                    Map.of("visitorId", "visitor_0001", "message", "   "), "Origin", origin).statusCode())
                    .isEqualTo(400);
            assertThat(sendHeader("POST", "/api/v1/public/embed/" + publicKey + "/messages",
                    Map.of("visitorId", "visitor_0001", "message", "x".repeat(4001)), "Origin", origin)
                    .statusCode()).isEqualTo(400);
            assertThat(sendHeader("POST", "/api/v1/public/embed/" + publicKey + "/messages",
                    Map.of("visitorId", "x", "message", "hi"), "Origin", origin).statusCode()).isEqualTo(400);
            assertThat(sendHeader("POST", "/api/v1/public/embed/emb_missing/messages",
                    Map.of("message", "hi"), "Origin", origin).statusCode()).isEqualTo(404);

            // 空 allowedOrigins：仅同源（Origin 为自身 Host 通过，外部来源 403）
            HttpResponse<String> sameOriginApp = send("POST", "/api/v1/admin/embed-apps", Map.of(
                    "name", "op-test-embed-same-" + suffix, "agentProfileId", agentId,
                    "title", "同源嵌入"), admin);
            assertThat(sameOriginApp.statusCode()).as(sameOriginApp.body()).isEqualTo(200);
            long sameAppId = JSON.readTree(sameOriginApp.body()).path("id").asLong();
            appIds.add(sameAppId);
            String sameKey = JSON.readTree(sameOriginApp.body()).path("publicKey").asText();
            assertThat(sendHeader("POST", "/api/v1/public/embed/" + sameKey + "/messages",
                    Map.of("visitorId", "visitor_same_1", "message", "外部"), "Origin",
                    "https://evil.example.com").statusCode()).isEqualTo(403);
            assertThat(sendHeader("POST", "/api/v1/public/embed/" + sameKey + "/messages",
                    Map.of("visitorId", "visitor_same_1", "message", "同源"), "Origin",
                    "http://127.0.0.1:" + port).statusCode()).isEqualTo(200);
            assertThat(send("POST", "/api/v1/public/embed/" + sameKey + "/messages",
                    Map.of("visitorId", "visitor_same_2", "message", "无来源"), null).statusCode()).isEqualTo(200);

            // 停用后公开端点 404；删除后列表清空；审计齐全
            assertThat(send("PATCH", "/api/v1/admin/embed-apps/" + appId,
                    Map.of("enabled", false, "title", "停用标题"), admin).statusCode()).isEqualTo(200);
            assertThat(send("GET", "/api/v1/public/embed/" + publicKey + "/config", null, null).statusCode())
                    .isEqualTo(404);
            assertThat(sendHeader("POST", "/api/v1/public/embed/" + publicKey + "/messages",
                    Map.of("message", "停用"), "Origin", origin).statusCode()).isEqualTo(404);
            for (Long id : appIds) {
                assertThat(send("DELETE", "/api/v1/admin/embed-apps/" + id, null, admin).statusCode())
                        .isEqualTo(204);
            }
            appIds.clear();
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM audit_logs WHERE action IN "
                            + "('embed-app.create','embed-app.update','embed-app.delete')", Long.class))
                    .isGreaterThanOrEqualTo(3);
        } finally {
            for (Long id : appIds) {
                send("DELETE", "/api/v1/admin/embed-apps/" + id, null, admin);
            }
        }
    }

    @Test
    @DisplayName("应用包增强与签名：导出带技能定义/知识库绑定并签名、导入校验复用、篡改拒绝、旧包兼容、审计")
    void appPackageSigningFlow() throws Exception {
        String admin = login("admin", "plugento-dev");
        assertThat(send("PUT", "/api/v1/admin/settings",
                Map.of("values", Map.of("features.knowledge", true)), admin).statusCode()).isEqualTo(200);
        String suffix = Long.toString(System.nanoTime(), 36);
        String skillKey = "op-test-skill-" + suffix;
        String kbKey = "op-test-kb-" + suffix;
        long skillId = -1;
        long templateAgentId = -1;
        long importedAgentId = -1;
        long legacyAgentId = -1;
        try {
            HttpResponse<String> skillResp = send("POST", "/api/v1/admin/skills", Map.of(
                    "key", skillKey, "name", "应用包技能", "description", "随包导出",
                    "promptMd", "按步骤处理用户请求"), admin);
            assertThat(skillResp.statusCode()).as(skillResp.body()).isEqualTo(200);
            skillId = JSON.readTree(skillResp.body()).path("id").asLong();
            HttpResponse<String> kbResp = send("POST", "/api/v1/admin/knowledge-bases", Map.of(
                    "key", kbKey, "name", "应用包知识库", "description", "随包引用"), admin);
            assertThat(kbResp.statusCode()).as(kbResp.body()).isEqualTo(200);
            String agentName = "op-test-pkg-agent-" + suffix;
            templateAgentId = createAgentWithBindings(admin, agentName, List.of(skillKey), List.of(kbKey));

            HttpResponse<String> exported = send("GET",
                    "/api/v1/admin/app-packages/" + templateAgentId + "/export", null, admin);
            assertThat(exported.statusCode()).as(exported.body()).isEqualTo(200);
            JsonNode pkg = JSON.readTree(exported.body());
            assertThat(pkg.path("signatureAlg").asText()).isEqualTo("HMAC-SHA256");
            assertThat(pkg.path("signature").asText()).hasSize(64);
            assertThat(pkg.path("skills").size()).isEqualTo(1);
            assertThat(pkg.path("skills").get(0).path("key").asText()).isEqualTo(skillKey);
            assertThat(pkg.path("skills").get(0).path("promptMd").asText()).contains("按步骤处理");
            assertThat(pkg.path("knowledgeBases").size()).isEqualTo(1);
            assertThat(pkg.path("knowledgeBases").get(0).path("key").asText()).isEqualTo(kbKey);
            assertThat(pkg.path("knowledgeBases").get(0).path("name").asText()).isEqualTo("应用包知识库");
            assertThat(pkg.path("agent").path("skillKeys").toString()).contains(skillKey);
            assertThat(pkg.path("agent").path("knowledgeBaseKeys").toString()).contains(kbKey);

            // 导入带签名包：校验通过，技能/知识库已存在则复用
            HttpResponse<String> imported = send("POST", "/api/v1/admin/app-packages/import", pkg, admin);
            assertThat(imported.statusCode()).as(imported.body()).isEqualTo(200);
            JsonNode result = JSON.readTree(imported.body());
            importedAgentId = result.path("agent").path("id").asLong();
            assertThat(result.path("createdSkillKeys").size()).isZero();
            assertThat(result.path("createdKnowledgeBaseKeys").size()).isZero();
            assertThat(result.path("agent").path("skillKeys").toString()).contains(skillKey);
            assertThat(result.path("agent").path("knowledgeBaseKeys").toString()).contains(kbKey);

            // 篡改包内容或签名：400
            @SuppressWarnings("unchecked")
            Map<String, Object> tampered = JSON.readValue(exported.body(), LinkedHashMap.class);
            @SuppressWarnings("unchecked")
            Map<String, Object> tamperedAgent = (Map<String, Object>) tampered.get("agent");
            tamperedAgent.put("name", "被篡改的 Agent");
            HttpResponse<String> tamperResp = send("POST", "/api/v1/admin/app-packages/import", tampered, admin);
            assertThat(tamperResp.statusCode()).isEqualTo(400);
            assertThat(tamperResp.body()).contains("签名校验失败");

            @SuppressWarnings("unchecked")
            Map<String, Object> badSig = JSON.readValue(exported.body(), LinkedHashMap.class);
            badSig.put("signature", "0".repeat(64));
            HttpResponse<String> badSigResp = send("POST", "/api/v1/admin/app-packages/import", badSig, admin);
            assertThat(badSigResp.statusCode()).isEqualTo(400);
            assertThat(badSigResp.body()).contains("签名校验失败");

            // 旧包（无 skills/knowledgeBases/signature 字段）可导入
            @SuppressWarnings("unchecked")
            Map<String, Object> legacy = JSON.readValue(exported.body(), LinkedHashMap.class);
            legacy.remove("signature");
            legacy.remove("signatureAlg");
            legacy.remove("skills");
            legacy.remove("knowledgeBases");
            @SuppressWarnings("unchecked")
            Map<String, Object> legacyAgent = (Map<String, Object>) legacy.get("agent");
            legacyAgent.put("name", "op-test-pkg-legacy-" + suffix);
            HttpResponse<String> legacyResp = send("POST", "/api/v1/admin/app-packages/import", legacy, admin);
            assertThat(legacyResp.statusCode()).as(legacyResp.body()).isEqualTo(200);
            JsonNode legacyResult = JSON.readTree(legacyResp.body());
            legacyAgentId = legacyResult.path("agent").path("id").asLong();
            assertThat(legacyResult.path("createdSkillKeys").size()).isZero();
            assertThat(legacyResult.path("agent").path("skillKeys").toString()).contains(skillKey);

            // 审计记录导入且不含签名密钥
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM audit_logs WHERE action = 'app-package.import' AND changes_json LIKE '%signed%'",
                    Long.class)).isGreaterThanOrEqualTo(1);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM audit_logs WHERE request_json LIKE ? OR changes_json LIKE ?",
                    Long.class, "%" + SIGNING_KEY + "%", "%" + SIGNING_KEY + "%")).isZero();
        } finally {
            for (long agentId : new long[] {templateAgentId, importedAgentId, legacyAgentId}) {
                if (agentId > 0) {
                    send("DELETE", "/api/v1/agent-profiles/" + agentId, null, admin);
                }
            }
            if (skillId > 0) {
                send("DELETE", "/api/v1/admin/skills/" + skillId, null, admin);
            }
            send("DELETE", "/api/v1/admin/knowledge-bases/" + kbKey, null, admin);
        }
    }

    private long createAgent(String admin, String name) throws Exception {
        HttpResponse<String> resp = send("POST", "/api/v1/agent-profiles", Map.of(
                "name", name, "systemPrompt", "你是开放平台测试 Agent", "icon", "🤖", "category", "测试",
                "skillKeys", List.of()), admin);
        assertThat(resp.statusCode()).as(resp.body()).isEqualTo(200);
        return JSON.readTree(resp.body()).path("id").asLong();
    }

    private long createAgentWithBindings(String admin, String name, List<String> skillKeys,
            List<String> knowledgeBaseKeys) throws Exception {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("name", name);
        input.put("systemPrompt", "你是应用包测试 Agent");
        input.put("icon", "📦");
        input.put("category", "测试");
        input.put("skillKeys", skillKeys);
        input.put("knowledgeBaseKeys", knowledgeBaseKeys);
        HttpResponse<String> resp = send("POST", "/api/v1/agent-profiles", input, admin);
        assertThat(resp.statusCode()).as(resp.body()).isEqualTo(200);
        return JSON.readTree(resp.body()).path("id").asLong();
    }

    private String login(String username, String password) throws Exception {
        HttpResponse<String> login = send("POST", "/api/v1/auth/login",
                Map.of("username", username, "password", password), null);
        assertThat(login.statusCode()).isEqualTo(200);
        return login.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private HttpResponse<String> send(String method, String path, Object body, String cookie) throws Exception {
        return sendRequest(method, path, body, cookie == null ? null : "Cookie", cookie, null);
    }

    private HttpResponse<String> sendNoAuth(String method, String path, Object body, String contentType)
            throws Exception {
        return sendRequest(method, path, body, null, null, contentType);
    }

    private HttpResponse<String> sendBearer(String method, String path, Object body, String token) throws Exception {
        return sendRequest(method, path, body, "Authorization", "Bearer " + token, null);
    }

    /** 轮询 Run 直到离开 PENDING/RUNNING（POST /runs 为异步启动，返回时可能仍是 RUNNING）。 */
    private JsonNode awaitRun(String token, long runId) throws Exception {
        long deadline = System.currentTimeMillis() + 15000;
        while (System.currentTimeMillis() < deadline) {
            HttpResponse<String> resp = sendBearer("GET", "/api/v1/runs/" + runId, null, token);
            assertThat(resp.statusCode()).as(resp.body()).isEqualTo(200);
            JsonNode node = JSON.readTree(resp.body());
            String status = node.path("status").asText();
            if (!"PENDING".equals(status) && !"RUNNING".equals(status)) {
                return node;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("Run 未在 15 秒内结束：" + runId);
    }

    private HttpResponse<String> sendHeader(String method, String path, Object body, String headerName,
            String headerValue) throws Exception {
        return sendRequest(method, path, body, headerName, headerValue, null);
    }

    private HttpResponse<String> sendForm(String path, String form, String cookie) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(30));
        builder.header("Content-Type", "application/x-www-form-urlencoded");
        if (cookie != null) {
            builder.header("Cookie", cookie);
        }
        builder.method("POST", HttpRequest.BodyPublishers.ofString(form));
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> sendRequest(String method, String path, Object body, String headerName,
            String headerValue, String contentType) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(30));
        if (body != null) {
            builder.header("Content-Type", contentType == null ? "application/json" : contentType);
            builder.method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        } else {
            if (contentType != null) {
                builder.header("Content-Type", contentType);
            }
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        if (headerName != null) {
            builder.header(headerName, headerValue);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }
}
