package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.xiaou61.plugento.kernel.api.core.ChatMessage;
import io.github.xiaou61.plugento.kernel.api.model.ModelChunk;
import io.github.xiaou61.plugento.kernel.api.model.ModelEndpoint;
import io.github.xiaou61.plugento.kernel.api.model.ModelProvider;
import io.github.xiaou61.plugento.kernel.api.model.ModelRequest;
import io.github.xiaou61.plugento.kernel.api.slot.SlotType;
import io.github.xiaou61.plugento.kernel.slot.SlotRegistry;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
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
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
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
 * A2A v1.0 双向互操作（ADR-0099）：
 * 出站 Agent Card / OAuth scope=a2a / SendMessage / GetTask / ListTasks / CancelTask / Streaming SSE / SubscribeToTask；
 * 入站远程 A2A Agent 登记（本地 mock 对端 + Agent Card 解析 + 凭据加密）与工作流 A2A Agent 步骤端到端。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "plugento.a2a.allow-private=true",
        "plugento.a2a.http-timeout-seconds=5"
})
@ActiveProfiles("test")
class A2aIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PROTOCOL_VERSION = "1.0";

    @LocalServerPort
    int port;

    @Autowired
    SlotRegistry slotRegistry;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @BeforeEach
    void registerStubModel() {
        slotRegistry.register(SlotType.MODEL_PROVIDER, "a2a-test-stub", ModelProvider.class,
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
                        if (lastUser.contains("a2a-test-SUBSCRIBE")) {
                            sleepQuietly(1500);
                        }
                        if (lastUser.contains("a2a-test-SLOW")) {
                            sleepQuietly(8000);
                            return;
                        }
                        if (lastUser.contains("a2a-test-STREAM")) {
                            onChunk.accept(new ModelChunk("流式", List.of(), false, null, null));
                            sleepQuietly(400);
                            onChunk.accept(new ModelChunk("回答:" + lastUser, List.of(), false, null, null));
                            onChunk.accept(new ModelChunk("", List.of(), true, 3, 5));
                            return;
                        }
                        onChunk.accept(new ModelChunk("回复:" + lastUser, List.of(), false, null, null));
                        onChunk.accept(new ModelChunk("", List.of(), true, 3, 5));
                    }
                });
    }

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM a2a_tasks WHERE workspace_id = 1 AND input_text LIKE 'a2a-test-%'");
        jdbcTemplate.update("DELETE FROM a2a_remote_agents WHERE workspace_id = 1 AND name LIKE 'a2a-test-%'");
        jdbcTemplate.update("DELETE FROM oauth_access_tokens WHERE client_id IN "
                + "(SELECT id FROM oauth_clients WHERE name LIKE 'a2a-test-%')");
        jdbcTemplate.update("DELETE FROM oauth_clients WHERE name LIKE 'a2a-test-%'");
        jdbcTemplate.update("DELETE FROM workflow_run_steps WHERE run_id IN "
                + "(SELECT id FROM workflow_runs WHERE workflow_name LIKE 'a2a-test-%')");
        jdbcTemplate.update("DELETE FROM workflow_runs WHERE workflow_name LIKE 'a2a-test-%'");
        jdbcTemplate.update("DELETE FROM workflow_definition_versions WHERE workflow_id IN "
                + "(SELECT id FROM workflow_definitions WHERE name LIKE 'a2a-test-%')");
        jdbcTemplate.update("DELETE FROM workflow_definitions WHERE name LIKE 'a2a-test-%'");
        jdbcTemplate.update("DELETE FROM acl_entries WHERE workspace_id = 1 AND resource_type = 'agent' "
                + "AND subject_id IN (SELECT CAST(id AS CHAR) FROM users WHERE username LIKE 'a2a-test-%')");
        List<Long> sessionIds = jdbcTemplate.queryForList(
                "SELECT id FROM sessions WHERE workspace_id = 1 AND (title LIKE 'A2A · a2a-test-%' "
                        + "OR title LIKE '工作流「a2a-test-%')",
                Long.class);
        for (Long sessionId : sessionIds) {
            jdbcTemplate.update("DELETE FROM messages WHERE session_id = ?", sessionId);
            jdbcTemplate.update("DELETE FROM session_events WHERE session_id = ?", sessionId);
            jdbcTemplate.update("DELETE FROM session_members WHERE session_id = ?", sessionId);
            jdbcTemplate.update("DELETE FROM run_feedback WHERE run_id IN (SELECT id FROM runs WHERE session_id = ?)",
                    sessionId);
            jdbcTemplate.update("DELETE FROM files WHERE session_id = ?", sessionId);
            jdbcTemplate.update("DELETE FROM runs WHERE session_id = ?", sessionId);
            jdbcTemplate.update("DELETE FROM sessions WHERE id = ?", sessionId);
        }
        jdbcTemplate.update("DELETE FROM agent_token_quotas WHERE agent_profile_id IN "
                + "(SELECT id FROM agent_profiles WHERE workspace_id = 1 AND name LIKE 'a2a-test-%')");
        jdbcTemplate.update("DELETE FROM agent_profile_versions WHERE agent_profile_id IN "
                + "(SELECT id FROM agent_profiles WHERE workspace_id = 1 AND name LIKE 'a2a-test-%')");
        jdbcTemplate.update("DELETE FROM agent_profiles WHERE workspace_id = 1 AND name LIKE 'a2a-test-%'");
        jdbcTemplate.update("DELETE FROM users WHERE username LIKE 'a2a-test-%'");
        jdbcTemplate.update("DELETE FROM workspace_settings WHERE workspace_id = 1 AND setting_key IN "
                + "('features.a2a', 'features.workflow', 'a2a.defaultAgentProfileId', 'a2a.requestTimeoutSeconds')");
    }

    @Test
    @DisplayName("出站发现：模块默认关闭 404；开启后 Agent Card 描述接口/鉴权/技能，公开卡片与 JWKS 可读，未知目标 404 A2A 错误")
    void agentCardDiscovery() throws Exception {
        String admin = login("admin", "plugento-dev");
        try {
            assertThat(send("GET", "/.well-known/agent-card.json", null, null).statusCode()).isEqualTo(404);
            assertThat(send("GET", "/api/v1/admin/a2a/remote-agents", null, admin).statusCode()).isEqualTo(404);

            assertThat(enableA2a(admin)).isTrue();
            String suffix = suffix();
            long agentId = createAgent(admin, "a2a-test-agent-" + suffix);
            assertThat(send("PUT", "/api/v1/admin/settings",
                    Map.of("values", Map.of("a2a.defaultAgentProfileId", agentId)), admin).statusCode())
                    .isEqualTo(200);
            HttpResponse<String> cardResp = send("GET", "/.well-known/agent-card.json", null, null);
            assertThat(cardResp.statusCode()).as(cardResp.body()).isEqualTo(200);
            assertThat(cardResp.headers().firstValue("Content-Type").orElse("")).contains("application/a2a+json");
            JsonNode card = JSON.readTree(cardResp.body());
            assertThat(card.path("name").asText()).isEqualTo("a2a-test-agent-" + suffix);
            assertThat(card.path("version").asText()).isEqualTo("1.0.0");
            assertThat(card.path("capabilities").path("streaming").asBoolean()).isTrue();
            JsonNode iface = card.path("supportedInterfaces").get(0);
            assertThat(iface.path("url").asText()).isEqualTo("http://127.0.0.1:" + port + "/api/v1/a2a");
            assertThat(iface.path("protocolBinding").asText()).isEqualTo("HTTP+JSON");
            assertThat(iface.path("protocolVersion").asText()).isEqualTo("1.0");
            assertThat(iface.path("tenant").asText()).isEqualTo("agent-" + agentId);
            assertThat(card.path("skills").get(0).path("id").asText()).isEqualTo("agent-" + agentId);
            assertThat(card.path("defaultInputModes").toString()).contains("text/plain");
            assertThat(card.path("securitySchemes").path("oauth2").path("oauth2SecurityScheme").path("flows")
                    .path("clientCredentials").path("tokenUrl").asText())
                    .isEqualTo("http://127.0.0.1:" + port + "/api/v1/oauth/token");
            assertThat(card.has("signatures")).isFalse();

            HttpResponse<String> targetCard = send("GET", "/api/v1/a2a/agent-cards/agent-" + agentId, null, null);
            assertThat(targetCard.statusCode()).as(targetCard.body()).isEqualTo(200);
            assertThat(JSON.readTree(targetCard.body()).path("name").asText()).isEqualTo("a2a-test-agent-" + suffix);

            HttpResponse<String> missing = send("GET", "/api/v1/a2a/agent-cards/agent-99999999", null, null);
            assertThat(missing.statusCode()).isEqualTo(404);
            JsonNode missingBody = JSON.readTree(missing.body());
            assertThat(missingBody.path("error").path("code").asInt()).isEqualTo(404);
            assertThat(missingBody.path("error").path("details").get(0).path("reason").asText()).isEqualTo("NOT_FOUND");

            HttpResponse<String> jwks = send("GET", "/api/v1/a2a/jwks.json", null, null);
            assertThat(jwks.statusCode()).isEqualTo(200);
            assertThat(JSON.readTree(jwks.body()).path("keys").isArray()).isTrue();

            HttpResponse<String> exposed = send("GET", "/api/v1/admin/a2a/agent-cards", null, admin);
            assertThat(exposed.statusCode()).as(exposed.body()).isEqualTo(200);
            assertThat(exposed.body()).contains("agent-" + agentId).contains("/api/v1/a2a/agent-cards/agent-" + agentId);

            // 默认 Agent 设置：a2a.defaultAgentProfileId 指向另一 Agent 时 well-known 卡片随之切换
            long secondAgentId = createAgent(admin, "a2a-test-agent2-" + suffix);
            assertThat(send("PUT", "/api/v1/admin/settings",
                    Map.of("values", Map.of("a2a.defaultAgentProfileId", secondAgentId)), admin).statusCode())
                    .isEqualTo(200);
            JsonNode switched = JSON.readTree(send("GET", "/.well-known/agent-card.json", null, null).body());
            assertThat(switched.path("name").asText()).isEqualTo("a2a-test-agent2-" + suffix);
            assertThat(switched.path("supportedInterfaces").get(0).path("tenant").asText())
                    .isEqualTo("agent-" + secondAgentId);
        } finally {
            send("PUT", "/api/v1/admin/settings/reset",
                    Map.of("keys", List.of("features.a2a", "a2a.defaultAgentProfileId")), admin);
        }
    }

    @Test
    @DisplayName("SendMessage/GetTask/ListTasks/多轮/幂等/CancelTask/ACL/scope/版本 与审计")
    void sendMessageLifecycle() throws Exception {
        String admin = login("admin", "plugento-dev");
        String suffix = suffix();
        String agentName = "a2a-test-agent-" + suffix;
        long agentId = -1;
        long memberId = -1;
        try {
            assertThat(enableA2a(admin)).isTrue();
            agentId = createAgent(admin, agentName);
            assertThat(send("PUT", "/api/v1/admin/settings",
                    Map.of("values", Map.of("a2a.defaultAgentProfileId", agentId)), admin).statusCode())
                    .isEqualTo(200);
            String token = oauthToken(admin, "a2a-test-client-" + suffix, List.of("a2a"));
            String challenge = "a2a-test-你好-" + suffix;

            // 未带 A2A-Version（按 0.3 不支持）与错误版本 → 400 VERSION_NOT_SUPPORTED
            HttpResponse<String> noVersion = sendA2a(token, "POST", "/api/v1/a2a/message:send",
                    sendRequest(challenge, UUID.randomUUID().toString(), null), null);
            assertThat(noVersion.statusCode()).isEqualTo(400);
            assertThat(JSON.readTree(noVersion.body()).path("error").path("details").get(0).path("reason").asText())
                    .isEqualTo("VERSION_NOT_SUPPORTED");
            assertThat(sendA2a(token, "POST", "/api/v1/a2a/message:send",
                    sendRequest(challenge, UUID.randomUUID().toString(), null), "0.3").statusCode()).isEqualTo(400);

            // 未认证 401（A2A 错误形状）；chat scope 令牌 403
            HttpResponse<String> unauth = sendA2a(null, "POST", "/api/v1/a2a/message:send",
                    sendRequest(challenge, UUID.randomUUID().toString(), null), PROTOCOL_VERSION);
            assertThat(unauth.statusCode()).isEqualTo(401);
            assertThat(JSON.readTree(unauth.body()).path("error").path("status").asText()).isEqualTo("UNAUTHENTICATED");
            String chatToken = oauthToken(admin, "a2a-test-chat-" + suffix, List.of("chat"));
            HttpResponse<String> wrongScope = sendA2a(chatToken, "POST", "/api/v1/a2a/message:send",
                    sendRequest(challenge, UUID.randomUUID().toString(), null), PROTOCOL_VERSION);
            assertThat(wrongScope.statusCode()).isEqualTo(403);
            assertThat(wrongScope.body()).contains("a2a");

            // 内容类型不支持 400 CONTENT_TYPE_NOT_SUPPORTED
            Map<String, Object> rawBody = new LinkedHashMap<>();
            rawBody.put("message", Map.of("messageId", UUID.randomUUID().toString(), "role", "ROLE_USER",
                    "parts", List.of(Map.of("url", "https://example.test/file.txt"))));
            HttpResponse<String> rawPart = sendA2a(token, "POST", "/api/v1/a2a/message:send", rawBody,
                    PROTOCOL_VERSION);
            assertThat(rawPart.statusCode()).isEqualTo(400);
            assertThat(JSON.readTree(rawPart.body()).path("error").path("details").get(0).path("reason").asText())
                    .isEqualTo("CONTENT_TYPE_NOT_SUPPORTED");

            // SendMessage 阻塞至完成：task COMPLETED，artifact 为最终回答，metadata 映射 Run/Session
            String messageId = UUID.randomUUID().toString();
            HttpResponse<String> sent = sendA2a(token, "POST", "/api/v1/a2a/message:send",
                    sendRequest(challenge, messageId, null), PROTOCOL_VERSION);
            assertThat(sent.statusCode()).as(sent.body()).isEqualTo(200);
            assertThat(sent.headers().firstValue("Content-Type").orElse("")).contains("application/a2a+json");
            JsonNode sentBody = JSON.readTree(sent.body());
            JsonNode task = sentBody.path("task");
            String taskId = task.path("id").asText();
            String contextId = task.path("contextId").asText();
            assertThat(taskId).hasSize(36);
            assertThat(task.path("status").path("state").asText()).isEqualTo("TASK_STATE_COMPLETED");
            assertThat(task.path("artifacts").get(0).path("parts").get(0).path("text").asText())
                    .contains("回复:" + challenge);
            assertThat(task.path("metadata").path("targetKey").asText()).isEqualTo("agent-" + agentId);
            assertThat(task.path("metadata").path("runId").asLong()).isPositive();
            assertThat(task.path("metadata").path("sessionId").asLong()).isPositive();
            assertThat(task.has("history")).isFalse();

            // 幂等：同一 messageId 重复发送返回同一任务
            HttpResponse<String> again = sendA2a(token, "POST", "/api/v1/a2a/message:send",
                    sendRequest(challenge, messageId, null), PROTOCOL_VERSION);
            assertThat(again.statusCode()).as(again.body()).isEqualTo(200);
            assertThat(JSON.readTree(again.body()).path("task").path("id").asText()).isEqualTo(taskId);

            // GetTask：historyLength=5 返回历史；不存在 404 TASK_NOT_FOUND；负数 400
            HttpResponse<String> got = sendA2a(token, "GET", "/api/v1/a2a/tasks/" + taskId + "?historyLength=5",
                    null, PROTOCOL_VERSION);
            assertThat(got.statusCode()).as(got.body()).isEqualTo(200);
            JsonNode gotTask = JSON.readTree(got.body());
            assertThat(gotTask.path("status").path("state").asText()).isEqualTo("TASK_STATE_COMPLETED");
            assertThat(gotTask.path("history").size()).isGreaterThanOrEqualTo(2);
            assertThat(gotTask.path("history").toString()).contains("ROLE_USER").contains("ROLE_AGENT");
            HttpResponse<String> missingTask = sendA2a(token, "GET", "/api/v1/a2a/tasks/no-such-task", null,
                    PROTOCOL_VERSION);
            assertThat(missingTask.statusCode()).isEqualTo(404);
            assertThat(JSON.readTree(missingTask.body()).path("error").path("details").get(0).path("reason").asText())
                    .isEqualTo("TASK_NOT_FOUND");
            assertThat(sendA2a(token, "GET", "/api/v1/a2a/tasks/" + taskId + "?historyLength=-1", null,
                    PROTOCOL_VERSION).statusCode()).isEqualTo(400);

            // ListTasks：按 contextId 过滤、includeArtifacts 语义、分页字段
            HttpResponse<String> listed = sendA2a(token, "GET",
                    "/api/v1/a2a/tasks?contextId=" + contextId + "&pageSize=10&includeArtifacts=true", null,
                    PROTOCOL_VERSION);
            assertThat(listed.statusCode()).as(listed.body()).isEqualTo(200);
            JsonNode listBody = JSON.readTree(listed.body());
            assertThat(listBody.path("totalSize").asLong()).isEqualTo(1);
            assertThat(listBody.path("pageSize").asInt()).isEqualTo(10);
            assertThat(listBody.path("nextPageToken").asText()).isEmpty();
            assertThat(listBody.path("tasks").get(0).path("id").asText()).isEqualTo(taskId);
            assertThat(listBody.path("tasks").get(0).path("artifacts").size()).isGreaterThanOrEqualTo(1);
            HttpResponse<String> listedNoArtifacts = sendA2a(token, "GET",
                    "/api/v1/a2a/tasks?contextId=" + contextId, null, PROTOCOL_VERSION);
            assertThat(JSON.readTree(listedNoArtifacts.body()).path("tasks").get(0).has("artifacts")).isFalse();
            assertThat(sendA2a(token, "GET", "/api/v1/a2a/tasks?status=NOPE", null, PROTOCOL_VERSION).statusCode())
                    .isEqualTo(400);
            assertThat(sendA2a(token, "GET", "/api/v1/a2a/tasks?pageSize=200", null, PROTOCOL_VERSION).statusCode())
                    .isEqualTo(400);

            // 多轮：同一 contextId 新消息复用会话发起新任务并在运行完成后更新输出
            String followUp = "a2a-test-第二轮-" + suffix;
            Map<String, Object> followBody = sendRequest(followUp, UUID.randomUUID().toString(), null);
            ((Map<String, Object>) followBody.get("message")).put("contextId", contextId);
            HttpResponse<String> followed = sendA2a(token, "POST", "/api/v1/a2a/message:send", followBody,
                    PROTOCOL_VERSION);
            assertThat(followed.statusCode()).as(followed.body()).isEqualTo(200);
            JsonNode followedTask = JSON.readTree(followed.body()).path("task");
            assertThat(followedTask.path("id").asText()).isNotEqualTo(taskId);
            assertThat(followedTask.path("contextId").asText()).isEqualTo(contextId);
            assertThat(followedTask.path("metadata").path("sessionId").asLong())
                    .isEqualTo(task.path("metadata").path("sessionId").asLong());
            assertThat(followedTask.path("artifacts").get(0).path("parts").get(0).path("text").asText())
                    .contains("第二轮");

            // CancelTask：慢任务 returnImmediately=true → 取消成功 → 再取消 400 TASK_NOT_CANCELABLE
            Map<String, Object> slowBody = sendRequest("a2a-test-SLOW-" + suffix, UUID.randomUUID().toString(), null);
            slowBody.put("configuration", Map.of("returnImmediately", true));
            HttpResponse<String> slow = sendA2a(token, "POST", "/api/v1/a2a/message:send", slowBody,
                    PROTOCOL_VERSION);
            assertThat(slow.statusCode()).as(slow.body()).isEqualTo(200);
            JsonNode slowTask = JSON.readTree(slow.body()).path("task");
            String slowId = slowTask.path("id").asText();
            assertThat(slowTask.path("status").path("state").asText()).isIn("TASK_STATE_SUBMITTED",
                    "TASK_STATE_WORKING");
            HttpResponse<String> cancelled = sendA2a(token, "POST", "/api/v1/a2a/tasks/" + slowId + ":cancel",
                    Map.of(), PROTOCOL_VERSION);
            assertThat(cancelled.statusCode()).as(cancelled.body()).isEqualTo(200);
            assertThat(JSON.readTree(cancelled.body()).path("status").path("state").asText())
                    .isEqualTo("TASK_STATE_CANCELED");
            HttpResponse<String> cancelAgain = sendA2a(token, "POST", "/api/v1/a2a/tasks/" + slowId + ":cancel",
                    Map.of(), PROTOCOL_VERSION);
            assertThat(cancelAgain.statusCode()).isEqualTo(400);
            assertThat(JSON.readTree(cancelAgain.body()).path("error").path("details").get(0).path("reason").asText())
                    .isEqualTo("TASK_NOT_CANCELABLE");
            // 已结束任务无法继续发送
            assertThat(sendA2a(token, "POST", "/api/v1/a2a/message:send",
                    sendRequest("a2a-test-after", UUID.randomUUID().toString(), slowId), PROTOCOL_VERSION)
                    .statusCode()).isEqualTo(400);

            // ACL：普通成员被 DENY agent/USE 后 403 PERMISSION_DENIED（Cookie 会话同样可调用 A2A）
            String username = "a2a-test-user-" + suffix;
            HttpResponse<String> memberResp = send("POST", "/api/v1/members",
                    Map.of("username", username, "password", "plugento-test-pw", "displayName", "A2A 测试成员",
                            "role", "MEMBER"), admin);
            assertThat(memberResp.statusCode()).as(memberResp.body()).isEqualTo(200);
            memberId = JSON.readTree(memberResp.body()).path("id").asLong();
            assertThat(send("POST", "/api/v1/acl/agent/" + agentId, Map.of("subjectType", "USER",
                    "subjectId", String.valueOf(memberId), "permission", "USE", "effect", "DENY"), admin)
                    .statusCode()).isEqualTo(200);
            String memberCookie = login(username, "plugento-test-pw");
            HttpResponse<String> denied = sendWithHeaders("POST", "/api/v1/a2a/message:send",
                    sendRequest("a2a-test-denied-" + suffix, UUID.randomUUID().toString(), null),
                    Map.of("Cookie", memberCookie, "A2A-Version", PROTOCOL_VERSION,
                            "Content-Type", "application/a2a+json"));
            assertThat(denied.statusCode()).isEqualTo(403);
            assertThat(JSON.readTree(denied.body()).path("error").path("status").asText())
                    .isEqualTo("PERMISSION_DENIED");

            // 管理端任务列表 + 审计
            HttpResponse<String> adminTasks = send("GET", "/api/v1/admin/a2a/tasks?page=1&size=50", null, admin);
            assertThat(adminTasks.statusCode()).as(adminTasks.body()).isEqualTo(200);
            assertThat(adminTasks.body()).contains(taskId).contains("agent-" + agentId);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM audit_logs WHERE action = 'a2a.message.send' AND target_id = ?",
                    Long.class, taskId)).isGreaterThanOrEqualTo(1);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM audit_logs WHERE action = 'a2a.task.cancel' AND target_id = ?",
                    Long.class, slowId)).isGreaterThanOrEqualTo(1);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM runs WHERE id = ? AND initiator_user_id = 1", Long.class,
                    task.path("metadata").path("runId").asLong())).isEqualTo(1);
        } finally {
            if (memberId > 0) {
                send("DELETE", "/api/v1/members/" + memberId, null, admin);
            }
            if (agentId > 0) {
                send("DELETE", "/api/v1/agent-profiles/" + agentId, null, admin);
            }
            send("PUT", "/api/v1/admin/settings/reset",
                    Map.of("keys", List.of("features.a2a", "a2a.defaultAgentProfileId")), admin);
        }
    }

    @Test
    @DisplayName("SendStreamingMessage 与 SubscribeToTask：SSE 首事件 Task、artifactUpdate、终态 statusUpdate 与最终 Task 快照")
    void streamingAndSubscribe() throws Exception {
        String admin = login("admin", "plugento-dev");
        String suffix = suffix();
        long agentId = -1;
        try {
            assertThat(enableA2a(admin)).isTrue();
            agentId = createAgent(admin, "a2a-test-agent-" + suffix);
            assertThat(send("PUT", "/api/v1/admin/settings",
                    Map.of("values", Map.of("a2a.defaultAgentProfileId", agentId)), admin).statusCode())
                    .isEqualTo(200);
            String token = oauthToken(admin, "a2a-test-stream-" + suffix, List.of("a2a"));
            String text = "a2a-test-STREAM-" + suffix;

            List<JsonNode> events = postSse(token, "/api/v1/a2a/message:stream",
                    sendRequest(text, UUID.randomUUID().toString(), null));
            assertThat(events).isNotEmpty();
            assertThat(events.get(0).has("task")).isTrue();
            String taskId = events.get(0).path("task").path("id").asText();
            assertThat(events).anyMatch(e -> e.has("artifactUpdate"));
            assertThat(events.stream().filter(e -> e.has("artifactUpdate"))
                    .map(e -> e.path("artifactUpdate").path("artifact").path("parts").get(0).path("text").asText())
                    .reduce("", String::concat)).contains("回答:" + text);
            JsonNode terminal = events.stream().filter(e -> e.has("statusUpdate")
                    && "TASK_STATE_COMPLETED".equals(e.path("statusUpdate").path("status").path("state").asText()))
                    .findFirst().orElseThrow();
            assertThat(terminal.path("statusUpdate").path("taskId").asText()).isEqualTo(taskId);
            JsonNode finalTask = events.get(events.size() - 1).path("task");
            assertThat(finalTask.path("status").path("state").asText()).isEqualTo("TASK_STATE_COMPLETED");
            assertThat(finalTask.path("artifacts").get(0).path("parts").get(0).path("text").asText())
                    .contains("回答:" + text);

            // SubscribeToTask：在任务运行中订阅，首事件为当前 Task，随后收到终态
            Map<String, Object> slowBody = sendRequest("a2a-test-SUBSCRIBE-" + suffix,
                    UUID.randomUUID().toString(), null);
            slowBody.put("configuration", Map.of("returnImmediately", true));
            HttpResponse<String> sent = sendA2a(token, "POST", "/api/v1/a2a/message:send", slowBody,
                    PROTOCOL_VERSION);
            assertThat(sent.statusCode()).as(sent.body()).isEqualTo(200);
            String slowTaskId = JSON.readTree(sent.body()).path("task").path("id").asText();
            List<JsonNode> subEvents = postSse(token, "/api/v1/a2a/tasks/" + slowTaskId + ":subscribe",
                    Map.of("id", slowTaskId));
            assertThat(subEvents).isNotEmpty();
            assertThat(subEvents.get(0).path("task").path("id").asText()).isEqualTo(slowTaskId);
            assertThat(subEvents).anyMatch(e -> e.has("statusUpdate")
                    && "TASK_STATE_COMPLETED".equals(e.path("statusUpdate").path("status").path("state").asText()));
            assertThat(subEvents.get(subEvents.size() - 1).path("task").path("status").path("state").asText())
                    .isEqualTo("TASK_STATE_COMPLETED");

            // 终态任务订阅 → 400 UNSUPPORTED_OPERATION
            HttpResponse<String> terminalSub = sendA2a(token, "POST",
                    "/api/v1/a2a/tasks/" + slowTaskId + ":subscribe", Map.of(), PROTOCOL_VERSION);
            assertThat(terminalSub.statusCode()).isEqualTo(400);
            assertThat(JSON.readTree(terminalSub.body()).path("error").path("details").get(0).path("reason").asText())
                    .isEqualTo("UNSUPPORTED_OPERATION");
        } finally {
            if (agentId > 0) {
                send("DELETE", "/api/v1/agent-profiles/" + agentId, null, admin);
            }
            send("PUT", "/api/v1/admin/settings/reset",
                    Map.of("keys", List.of("features.a2a", "a2a.defaultAgentProfileId")), admin);
        }
    }

    @Test
    @DisplayName("入站远程 A2A Agent 登记 + 工作流 A2A Agent 步骤端到端（本地 mock 对端、凭据加密、Agent Card 解析、审计脱敏）")
    void inboundRemoteAgentAndWorkflowStep() throws Exception {
        String admin = login("admin", "plugento-dev");
        String suffix = suffix();
        HttpServer mock = startMockPeer();
        long agentId = -1;
        long remoteId = -1;
        long workflowId = -1;
        try {
            assertThat(enableA2a(admin)).isTrue();
            assertThat(send("PUT", "/api/v1/admin/settings",
                    Map.of("values", Map.of("features.workflow", true)), admin).statusCode()).isEqualTo(200);
            agentId = createAgent(admin, "a2a-test-agent-" + suffix);

            // 登记远程 Agent：拉取并解析 Agent Card、凭据加密保存只回显 hasCredential
            String cardUrl = "http://127.0.0.1:" + mock.getAddress().getPort() + "/card.json";
            Map<String, Object> remoteInput = new LinkedHashMap<>();
            remoteInput.put("name", "a2a-test-peer-" + suffix);
            remoteInput.put("agentCardUrl", cardUrl);
            remoteInput.put("trustLevel", "verified");
            remoteInput.put("authType", "BEARER");
            remoteInput.put("authToken", "peer-secret");
            remoteInput.put("enabled", true);
            HttpResponse<String> created = send("POST", "/api/v1/admin/a2a/remote-agents", remoteInput, admin);
            assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
            JsonNode remote = JSON.readTree(created.body());
            remoteId = remote.path("id").asLong();
            long remoteIdBeforeDelete = remoteId;
            assertThat(remote.path("name").asText()).isEqualTo("a2a-test-peer-" + suffix);
            assertThat(remote.path("endpointUrl").asText()).contains("/a2a");
            assertThat(remote.path("protocolBinding").asText()).isEqualTo("HTTP+JSON");
            assertThat(remote.path("protocolVersion").asText()).isEqualTo("1.0");
            assertThat(remote.path("trustLevel").asText()).isEqualTo("verified");
            assertThat(remote.path("hasCredential").asBoolean()).isTrue();
            assertThat(remote.path("skills").get(0).path("id").asText()).isEqualTo("echo");
            assertThat(created.body()).doesNotContain("peer-secret");
            String storedSecret = jdbcTemplate.queryForObject(
                    "SELECT auth_secret_enc FROM a2a_remote_agents WHERE id = ?", String.class, remoteId);
            assertThat(storedSecret).isNotBlank().doesNotContain("peer-secret");
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM audit_logs WHERE action = 'a2a.remote.create' AND request_json LIKE '%peer-secret%'",
                    Long.class)).isZero();

            // 刷新卡片；登记校验（非法 URL/私网拒绝在默认配置下由 allow-private 决定，这里校验非法参数）
            assertThat(send("POST", "/api/v1/admin/a2a/remote-agents/" + remoteId + "/refresh", null, admin)
                    .statusCode()).isEqualTo(200);
            assertThat(send("POST", "/api/v1/admin/a2a/remote-agents", Map.of("name", "a2a-test-bad-" + suffix,
                    "agentCardUrl", "ftp://example.test/card.json"), admin).statusCode()).isEqualTo(400);
            assertThat(send("POST", "/api/v1/admin/a2a/remote-agents", Map.of("name", "a2a-test-bad-" + suffix,
                    "agentCardUrl", cardUrl, "authType", "BEARER"), admin).statusCode()).isEqualTo(400);

            // 工作流 A2A Agent 步骤：远程调用 → 汇总（本工作区 Agent）
            Map<String, Object> a2aStep = new LinkedHashMap<>();
            a2aStep.put("name", "远程调用");
            a2aStep.put("type", "a2a");
            a2aStep.put("remoteAgentId", remoteId);
            a2aStep.put("prompt", "请处理：{{input}}");
            a2aStep.put("timeoutSeconds", 30);
            a2aStep.put("maxRetries", 1);
            Map<String, Object> summaryStep = new LinkedHashMap<>();
            summaryStep.put("name", "汇总");
            summaryStep.put("type", "agent");
            summaryStep.put("agentProfileId", agentId);
            summaryStep.put("prompt", "汇总：{{previous}}");
            HttpResponse<String> wfCreated = send("POST", "/api/v1/admin/workflows", Map.of(
                    "name", "a2a-test-wf-" + suffix, "description", "A2A 步骤测试",
                    "steps", List.of(a2aStep, summaryStep), "enabled", true), admin);
            assertThat(wfCreated.statusCode()).as(wfCreated.body()).isEqualTo(200);
            workflowId = JSON.readTree(wfCreated.body()).path("id").asLong();
            JsonNode wfView = JSON.readTree(send("GET", "/api/v1/admin/workflows/" + workflowId, null, admin).body());
            assertThat(wfView.path("steps").get(0).path("remoteAgentId").asLong()).isEqualTo(remoteId);

            HttpResponse<String> started = send("POST", "/api/v1/admin/workflows/" + workflowId + "/run",
                    Map.of("input", "你好工作流"), admin);
            assertThat(started.statusCode()).as(started.body()).isEqualTo(200);
            long runId = JSON.readTree(started.body()).path("id").asLong();
            JsonNode run = awaitWorkflowRun(admin, runId);
            assertThat(run.path("status").asText()).as(run.toString()).isEqualTo("COMPLETED");
            JsonNode step0 = run.path("steps").get(0);
            assertThat(step0.path("type").asText()).isEqualTo("a2a");
            assertThat(step0.path("remoteAgentId").asLong()).isEqualTo(remoteId);
            assertThat(step0.path("status").asText()).isEqualTo("COMPLETED");
            assertThat(step0.path("output").asText()).isEqualTo("mock 回复：请处理：你好工作流");
            JsonNode step1 = run.path("steps").get(1);
            assertThat(step1.path("status").asText()).isEqualTo("COMPLETED");
            assertThat(step1.path("output").asText()).contains("回复:汇总：mock 回复：请处理：你好工作流");

            // 校验：缺 remoteAgentId / 不存在 400；工作流定义 JSON 保留 remoteAgentId
            Map<String, Object> missingRemote = new LinkedHashMap<>(a2aStep);
            missingRemote.remove("remoteAgentId");
            assertThat(send("POST", "/api/v1/admin/workflows", Map.of("name", "a2a-test-wf-bad1-" + suffix,
                    "steps", List.of(missingRemote)), admin).statusCode()).isEqualTo(400);
            Map<String, Object> unknownRemote = new LinkedHashMap<>(a2aStep);
            unknownRemote.put("remoteAgentId", 99999999);
            HttpResponse<String> badRemote = send("POST", "/api/v1/admin/workflows", Map.of(
                    "name", "a2a-test-wf-bad2-" + suffix, "steps", List.of(unknownRemote)), admin);
            assertThat(badRemote.statusCode()).isEqualTo(400);
            assertThat(badRemote.body()).contains("远程 A2A Agent 不存在");

            // 列出/修改/删除远程 Agent
            HttpResponse<String> list = send("GET", "/api/v1/admin/a2a/remote-agents?page=1&size=100", null, admin);
            assertThat(list.statusCode()).isEqualTo(200);
            assertThat(list.body()).contains("a2a-test-peer-" + suffix).doesNotContain("peer-secret");
            // 更新（不传 authToken 保持原凭据；authType=NONE 清除凭据）
            Map<String, Object> update = new LinkedHashMap<>();
            update.put("trustLevel", "community");
            update.put("enabled", false);
            HttpResponse<String> updated = send("PATCH", "/api/v1/admin/a2a/remote-agents/" + remoteId, update, admin);
            assertThat(updated.statusCode()).as(updated.body()).isEqualTo(200);
            assertThat(JSON.readTree(updated.body()).path("trustLevel").asText()).isEqualTo("community");
            assertThat(JSON.readTree(updated.body()).path("enabled").asBoolean()).isFalse();
            assertThat(JSON.readTree(updated.body()).path("hasCredential").asBoolean()).isTrue();
            // 停用后保存引用它的工作流被拒绝
            assertThat(send("PUT", "/api/v1/admin/workflows/" + workflowId, Map.of(
                    "name", "a2a-test-wf-" + suffix, "steps", List.of(a2aStep, summaryStep), "enabled", true), admin)
                    .statusCode()).isEqualTo(400);
            assertThat(send("DELETE", "/api/v1/admin/a2a/remote-agents/" + remoteId, null, admin).statusCode())
                    .isEqualTo(204);
            remoteId = -1;
            assertThat(send("POST", "/api/v1/admin/a2a/remote-agents/" + remoteIdBeforeDelete + "/refresh",
                    null, admin).statusCode()).isEqualTo(404);
        } finally {
            if (remoteId > 0) {
                send("DELETE", "/api/v1/admin/a2a/remote-agents/" + remoteId, null, admin);
            }
            if (workflowId > 0) {
                send("DELETE", "/api/v1/admin/workflows/" + workflowId, null, admin);
            }
            if (agentId > 0) {
                send("DELETE", "/api/v1/agent-profiles/" + agentId, null, admin);
            }
            send("PUT", "/api/v1/admin/settings/reset",
                    Map.of("keys", List.of("features.a2a", "features.workflow", "a2a.defaultAgentProfileId")), admin);
            mock.stop(0);
        }
    }

    private HttpServer startMockPeer() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newFixedThreadPool(4));
        Map<String, String> inputs = new ConcurrentHashMap<>();
        Map<String, Integer> polls = new ConcurrentHashMap<>();
        server.createContext("/card.json", exchange -> {
            Map<String, Object> card = new LinkedHashMap<>();
            card.put("name", "Mock Peer Agent");
            card.put("description", "本地 mock A2A 对端");
            card.put("version", "1.0.0");
            card.put("supportedInterfaces", List.of(Map.of(
                    "url", "http://127.0.0.1:" + server.getAddress().getPort() + "/a2a",
                    "protocolBinding", "HTTP+JSON", "protocolVersion", "1.0")));
            card.put("capabilities", Map.of("streaming", false));
            card.put("defaultInputModes", List.of("text/plain"));
            card.put("defaultOutputModes", List.of("text/plain"));
            card.put("skills", List.of(Map.of("id", "echo", "name", "Echo", "description", "echo skill",
                    "tags", List.of("test"))));
            respond(exchange, 200, card);
        });
        server.createContext("/a2a", exchange -> {
            String path = exchange.getRequestURI().getPath();
            if (!"1.0".equals(header(exchange, "A2A-Version"))) {
                respond(exchange, 400, Map.of("error", Map.of("code", 400, "status", "FAILED_PRECONDITION",
                        "message", "unsupported version")));
                return;
            }
            if (!"Bearer peer-secret".equals(header(exchange, "Authorization"))) {
                respond(exchange, 401, Map.of("error", Map.of("code", 401, "status", "UNAUTHENTICATED",
                        "message", "bad credential")));
                return;
            }
            if ("/a2a/message:send".equals(path)) {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                Map<?, ?> request = JSON.readValue(body, LinkedHashMap.class);
                Map<?, ?> message = (Map<?, ?>) request.get("message");
                List<?> parts = (List<?>) message.get("parts");
                String text = String.valueOf(((Map<?, ?>) parts.get(0)).get("text"));
                String taskId = UUID.randomUUID().toString();
                inputs.put(taskId, text);
                polls.put(taskId, 0);
                Map<String, Object> task = new LinkedHashMap<>();
                task.put("id", taskId);
                task.put("contextId", "mock-context");
                task.put("status", Map.of("state", "TASK_STATE_WORKING"));
                respond(exchange, 200, Map.of("task", task));
                return;
            }
            if (path.endsWith(":cancel")) {
                String taskId = path.substring("/a2a/tasks/".length(), path.length() - ":cancel".length());
                Map<String, Object> task = new LinkedHashMap<>();
                task.put("id", taskId);
                task.put("contextId", "mock-context");
                task.put("status", Map.of("state", "TASK_STATE_CANCELED"));
                respond(exchange, 200, task);
                return;
            }
            if (path.startsWith("/a2a/tasks/")) {
                String taskId = path.substring("/a2a/tasks/".length());
                int count = polls.merge(taskId, 1, Integer::sum);
                Map<String, Object> task = new LinkedHashMap<>();
                task.put("id", taskId);
                task.put("contextId", "mock-context");
                if (count < 2) {
                    task.put("status", Map.of("state", "TASK_STATE_WORKING"));
                } else {
                    task.put("status", Map.of("state", "TASK_STATE_COMPLETED"));
                    Map<String, Object> artifact = new LinkedHashMap<>();
                    artifact.put("artifactId", "answer");
                    artifact.put("name", "answer");
                    artifact.put("parts", List.of(Map.of("text", "mock 回复：" + inputs.getOrDefault(taskId, ""))));
                    task.put("artifacts", List.of(artifact));
                }
                respond(exchange, 200, task);
                return;
            }
            respond(exchange, 404, Map.of("error", Map.of("code", 404, "status", "NOT_FOUND", "message", "not found")));
        });
        server.start();
        return server;
    }

    private static String header(HttpExchange exchange, String name) {
        String value = exchange.getRequestHeaders().getFirst(name);
        return value == null ? "" : value;
    }

    private static void respond(HttpExchange exchange, int status, Object body) throws java.io.IOException {
        byte[] bytes = JSON.writeValueAsString(body).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/a2a+json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private List<JsonNode> postSse(String token, String path, Object body) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/a2a+json")
                .header("A2A-Version", PROTOCOL_VERSION)
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        HttpResponse<InputStream> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
        assertThat(response.statusCode()).as("SSE 响应状态").isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).contains("text/event-stream");
        List<JsonNode> events = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("data:")) {
                    String payload = line.substring(5).trim();
                    if (!payload.isEmpty()) {
                        events.add(JSON.readTree(payload));
                    }
                }
            }
        }
        return events;
    }

    private void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private boolean enableA2a(String admin) throws Exception {
        return send("PUT", "/api/v1/admin/settings",
                Map.of("values", Map.of("features.a2a", true)), admin).statusCode() == 200;
    }

    private long createAgent(String admin, String name) throws Exception {
        HttpResponse<String> resp = send("POST", "/api/v1/agent-profiles", Map.of(
                "name", name, "systemPrompt", "你是 A2A 测试 Agent", "icon", "🤖", "category", "测试",
                "skillKeys", List.of()), admin);
        assertThat(resp.statusCode()).as(resp.body()).isEqualTo(200);
        return JSON.readTree(resp.body()).path("id").asLong();
    }

    private String oauthToken(String admin, String clientName, List<String> scopes) throws Exception {
        HttpResponse<String> created = send("POST", "/api/v1/admin/oauth-clients",
                Map.of("name", clientName, "scopes", scopes), admin);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        JsonNode node = JSON.readTree(created.body());
        HttpResponse<String> tokenResp = send("POST", "/api/v1/oauth/token", Map.of(
                "grant_type", "client_credentials",
                "client_id", node.path("client").path("clientId").asText(),
                "client_secret", node.path("clientSecret").asText()), null);
        assertThat(tokenResp.statusCode()).as(tokenResp.body()).isEqualTo(200);
        return JSON.readTree(tokenResp.body()).path("access_token").asText();
    }

    private Map<String, Object> sendRequest(String text, String messageId, String taskId) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("messageId", messageId);
        message.put("role", "ROLE_USER");
        message.put("parts", List.of(Map.of("text", text)));
        if (taskId != null) {
            message.put("taskId", taskId);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("message", message);
        return body;
    }

    private HttpResponse<String> sendA2a(String token, String method, String path, Object body, String version)
            throws Exception {
        Map<String, String> headers = new LinkedHashMap<>();
        if (token != null) {
            headers.put("Authorization", "Bearer " + token);
        }
        if (version != null) {
            headers.put("A2A-Version", version);
        }
        headers.put("Content-Type", "application/a2a+json");
        return sendWithHeaders(method, path, body, headers);
    }

    private HttpResponse<String> sendWithHeaders(String method, String path, Object body, Map<String, String> headers)
            throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(30));
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            builder.header(entry.getKey(), entry.getValue());
        }
        if (body != null) {
            builder.method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode awaitWorkflowRun(String admin, long runId) throws Exception {
        long deadline = System.currentTimeMillis() + 20000;
        while (System.currentTimeMillis() < deadline) {
            HttpResponse<String> resp = send("GET", "/api/v1/admin/workflow-runs/" + runId, null, admin);
            assertThat(resp.statusCode()).as(resp.body()).isEqualTo(200);
            JsonNode node = JSON.readTree(resp.body());
            String status = node.path("status").asText();
            if (!"PENDING".equals(status) && !"RUNNING".equals(status) && !"WAITING_APPROVAL".equals(status)) {
                return node;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("工作流运行未在 20 秒内结束：" + runId);
    }

    private static String suffix() {
        return Long.toString(System.nanoTime(), 36);
    }

    private String login(String username, String password) throws Exception {
        HttpResponse<String> login = send("POST", "/api/v1/auth/login",
                Map.of("username", username, "password", password), null);
        assertThat(login.statusCode()).isEqualTo(200);
        return login.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private HttpResponse<String> send(String method, String path, Object body, String cookie) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(60));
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
