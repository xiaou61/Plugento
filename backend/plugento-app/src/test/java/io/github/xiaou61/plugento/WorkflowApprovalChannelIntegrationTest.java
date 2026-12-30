package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.xiaou61.plugento.workflow.application.WorkflowService;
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
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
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

/** 审批推送 + 渠道内审批指令回调 + 超时升级（ADR-0086）。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "plugento.im-channel.expiry-scan-seconds=3600"
})
@ActiveProfiles("test")
class WorkflowApprovalChannelIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    WorkflowService workflowService;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final List<JsonNode> feishuSent = Collections.synchronizedList(new ArrayList<>());
    private final AtomicReference<String> feishuAuth = new AtomicReference<>();
    private String run;

    @BeforeEach
    void setup() {
        run = Long.toString(System.nanoTime(), 36);
        cleanup();
    }

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM push_deliveries WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM workflow_run_steps WHERE run_id IN "
                + "(SELECT id FROM workflow_runs WHERE workspace_id = 1)");
        jdbcTemplate.update("DELETE FROM workflow_runs WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM workflow_definitions WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM im_confirmations WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM im_conversations WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM im_group_sessions WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM im_inbound_messages WHERE channel_id IN "
                + "(SELECT id FROM im_channels WHERE workspace_id = 1)");
        jdbcTemplate.update("DELETE FROM im_channels WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM workspace_settings WHERE workspace_id = 1 AND setting_key IN "
                + "('features.workflow', 'features.im-channel', 'channels.confirmTimeoutSeconds', "
                + "'channels.groupRateLimitPerMinute')");
        String members = "SELECT id FROM users WHERE username LIKE 'wfapprch_%'";
        jdbcTemplate.update("DELETE FROM auth_sessions WHERE user_id IN (" + members + ")");
        jdbcTemplate.update("DELETE FROM memberships WHERE user_id IN (" + members + ")");
        jdbcTemplate.update("DELETE FROM external_identities WHERE user_id IN (" + members + ")");
        jdbcTemplate.update("DELETE FROM users WHERE username LIKE 'wfapprch_%'");
        feishuSent.clear();
    }

    @Test
    @DisplayName("审批待办推送、渠道内同意/拒绝/转交指令、无权限提示与超时升级提醒/超时通知")
    void approvalPushAndChannelCommands() throws Exception {
        HttpServer feishu = mockFeishu();
        feishu.start();
        String feishuBase = "http://127.0.0.1:" + feishu.getAddress().getPort();
        List<Long> workflowIds = new ArrayList<>();
        try {
            String admin = login();
            updateSettings(admin, Map.of("features.workflow", true, "features.im-channel", true));
            Member m1 = createMember(admin, "审批人甲");
            Member m2 = createMember(admin, "升级人乙");
            Member m3 = createMember(admin, "无关成员丙");
            String appId = "cli_appr_" + run;
            String fsKey = "fs-apr-" + run;
            String fsToken = "fs-apr-token-" + run;
            HttpResponse<String> channel = send("POST", "/api/v1/admin/im-channels", Map.of(
                    "channelType", "feishu", "channelKey", fsKey, "name", "审批通知飞书", "enabled", true,
                    "appId", appId, "apiBaseUrl", feishuBase, "appSecret", "fs-apr-secret-" + run,
                    "verificationToken", fsToken), admin);
            assertThat(channel.statusCode()).as(channel.body()).isEqualTo(200);
            String ou1 = "ou_m1_" + run;
            String ou2 = "ou_m2_" + run;
            String ou3 = "ou_m3_" + run;
            insertIdentity("feishu", appId, ou1, m1.id, "m1@example.com");
            insertIdentity("feishu", appId, ou2, m2.id, "m2@example.com");
            insertIdentity("feishu", appId, ou3, m3.id, "m3@example.com");

            // 1) 配置校验：超时升级需同时配置超时且提前分钟数小于超时；非法通知渠道；不存在的升级对象
            assertThat(createWorkflow(admin, "非法升级1",
                    List.of(approvalStep("审批", List.of(m1.id), null, true, "feishu", List.of(m2.id), 5)))
                    .statusCode()).isEqualTo(400);
            assertThat(createWorkflow(admin, "非法升级2",
                    List.of(approvalStep("审批", List.of(m1.id), 1, true, "feishu", List.of(m2.id), 1)))
                    .statusCode()).isEqualTo(400);
            assertThat(createWorkflow(admin, "非法渠道",
                    List.of(approvalStep("审批", List.of(m1.id), 10, true, "sms", null, null)))
                    .statusCode()).isEqualTo(400);
            assertThat(createWorkflow(admin, "非法升级对象",
                    List.of(approvalStep("审批", List.of(m1.id), 10, true, "feishu", List.of(999999999L), 5)))
                    .statusCode()).isEqualTo(400);

            // 2) 待审批推送 + 渠道内「同意 <runId> 意见」回调
            long wf1 = workflowId(admin, "报销审批",
                    List.of(approvalStep("部门审批", List.of(m1.id), 10, true, "feishu", null, null)));
            workflowIds.add(wf1);
            long run1 = startRun(admin, wf1, "报销申请");
            awaitRunStatus(admin, run1, "WAITING_APPROVAL");
            JsonNode pendingNotice = await(() -> feishuSent.stream()
                    .filter(m -> ou1.equals(m.path("receive_id").asText()))
                    .filter(m -> m.path("content").asText().contains("待审批"))
                    .filter(m -> m.path("content").asText().contains("同意 " + run1))
                    .findFirst().orElse(null));
            assertThat(pendingNotice.path("content").asText()).contains("报销审批").contains("部门审批")
                    .contains("拒绝 " + run1);
            Map<String, Object> delivery = await(() -> {
                List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                        "SELECT status, channel_type, target, source_type FROM push_deliveries "
                                + "WHERE source_type = 'workflow-approval' AND source_id = ? ORDER BY id DESC LIMIT 1",
                        run1);
                return !rows.isEmpty() && "SUCCESS".equals(rows.get(0).get("status")) ? rows.get(0) : null;
            });
            assertThat(delivery.get("channel_type")).isEqualTo("feishu");
            assertThat(delivery.get("target")).isEqualTo(ou1);

            postFeishuMessage(fsKey, fsToken, ou1, "om_cmd_1_" + run, "同意 " + run1 + " 审批通过");
            await(() -> feishuSent.stream()
                    .filter(m -> ou1.equals(m.path("receive_id").asText()))
                    .filter(m -> m.path("content").asText().contains("已同意运行 #" + run1))
                    .findFirst().orElse(null));
            JsonNode done1 = awaitRunStatus(admin, run1, "COMPLETED");
            JsonNode rec1 = done1.path("steps").get(0).path("approval").path("records").get(0);
            assertThat(rec1.path("action").asText()).isEqualTo("APPROVE");
            assertThat(rec1.path("userId").asLong()).isEqualTo(m1.id);
            assertThat(rec1.path("comment").asText()).isEqualTo("审批通过");

            // 3) 渠道内转交 → 非审批人无权 → 新审批人拒绝
            long wf2 = workflowId(admin, "采购审批",
                    List.of(approvalStep("采购复核", List.of(m1.id), 10, true, "feishu", null, null)));
            workflowIds.add(wf2);
            long run2 = startRun(admin, wf2, "采购申请");
            awaitRunStatus(admin, run2, "WAITING_APPROVAL");
            postFeishuMessage(fsKey, fsToken, ou1, "om_cmd_2_" + run, "转交 " + run2 + " " + m2.id + " 请乙处理");
            await(() -> feishuSent.stream()
                    .filter(m -> ou1.equals(m.path("receive_id").asText()))
                    .filter(m -> m.path("content").asText().contains("已将运行 #" + run2 + " 的审批转交"))
                    .findFirst().orElse(null));
            postFeishuMessage(fsKey, fsToken, ou3, "om_cmd_3_" + run, "同意 " + run2);
            await(() -> feishuSent.stream()
                    .filter(m -> ou3.equals(m.path("receive_id").asText()))
                    .filter(m -> m.path("content").asText().contains("无权审批运行 #" + run2))
                    .findFirst().orElse(null));
            postFeishuMessage(fsKey, fsToken, ou2, "om_cmd_4_" + run, "拒绝 " + run2 + " 预算不足");
            await(() -> feishuSent.stream()
                    .filter(m -> ou2.equals(m.path("receive_id").asText()))
                    .filter(m -> m.path("content").asText().contains("已拒绝运行 #" + run2))
                    .findFirst().orElse(null));
            JsonNode failed2 = awaitRunStatus(admin, run2, "FAILED");
            JsonNode records2 = failed2.path("steps").get(0).path("approval").path("records");
            JsonNode last2 = records2.get(records2.size() - 1);
            assertThat(last2.path("action").asText()).isEqualTo("REJECT");
            assertThat(last2.path("userId").asLong()).isEqualTo(m2.id);
            assertThat(last2.path("comment").asText()).isEqualTo("预算不足");

            // 4) 超时升级：提前提醒（ESCALATE + 审计）→ 超时自动拒绝 + TIMEOUT_REJECT + 审计 + 通知
            long wf3 = workflowId(admin, "限时升级审批",
                    List.of(approvalStep("法务复核", List.of(m1.id), 2, true, "feishu", List.of(m2.id), 1)));
            workflowIds.add(wf3);
            long run3 = startRun(admin, wf3, "合同审查");
            awaitRunStatus(admin, run3, "WAITING_APPROVAL");
            jdbcTemplate.update("UPDATE workflow_run_steps SET started_at = DATE_SUB(NOW(3), INTERVAL 65 SECOND) "
                    + "WHERE run_id = ? AND step_index = 0", run3);
            workflowService.expireOverdueApprovals();
            await(() -> feishuSent.stream()
                    .filter(m -> ou2.equals(m.path("receive_id").asText()))
                    .filter(m -> m.path("content").asText().contains("审批即将超时"))
                    .filter(m -> m.path("content").asText().contains("#" + run3))
                    .findFirst().orElse(null));
            JsonNode reminded = JSON.readTree(send("GET", "/api/v1/admin/workflow-runs/" + run3, null, admin).body());
            assertThat(reminded.path("status").asText()).isEqualTo("WAITING_APPROVAL");
            JsonNode remindRecords = reminded.path("steps").get(0).path("approval").path("records");
            assertThat(remindRecords.toString()).contains("ESCALATE");
            awaitAudit("workflow.run.escalate", run3);

            jdbcTemplate.update("UPDATE workflow_run_steps SET started_at = DATE_SUB(NOW(3), INTERVAL 3 MINUTE) "
                    + "WHERE run_id = ? AND step_index = 0", run3);
            assertThat(workflowService.expireOverdueApprovals()).isGreaterThanOrEqualTo(1);
            JsonNode timedOut = awaitRunStatus(admin, run3, "FAILED");
            assertThat(timedOut.path("errorMessage").asText()).contains("审批超时自动拒绝：法务复核");
            assertThat(timedOut.path("steps").get(0).path("status").asText()).isEqualTo("REJECTED");
            JsonNode timeoutRecords = timedOut.path("steps").get(0).path("approval").path("records");
            assertThat(timeoutRecords.get(timeoutRecords.size() - 1).path("action").asText())
                    .isEqualTo("TIMEOUT_REJECT");
            await(() -> feishuSent.stream()
                    .filter(m -> ou2.equals(m.path("receive_id").asText()))
                    .filter(m -> m.path("content").asText().contains("审批已超时"))
                    .filter(m -> m.path("content").asText().contains("#" + run3))
                    .findFirst().orElse(null));
            awaitAudit("workflow.run.timeout", run3);
            Long deliveryCount = await(() -> {
                Long count = jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM push_deliveries WHERE source_type = 'workflow-approval' AND source_id = ? "
                                + "AND status = 'SUCCESS'", Long.class, run3);
                return count != null && count >= 2 ? count : null;
            });
            assertThat(deliveryCount).isGreaterThanOrEqualTo(2);
        } finally {
            for (Long workflowId : workflowIds) {
                send("DELETE", "/api/v1/admin/workflows/" + workflowId, null, adminTokenForCleanup);
            }
            feishu.stop(0);
        }
    }

    private String adminTokenForCleanup;

    private void awaitAudit(String action, long runId) throws Exception {
        long deadline = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < deadline) {
            Long count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM audit_logs WHERE action = ? AND target_id = ?", Long.class, action,
                    String.valueOf(runId));
            if (count != null && count > 0) {
                return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("未等到审计记录 actions=" + action + " run=" + runId);
    }

    private void insertIdentity(String providerKind, String issuer, String subject, long userId, String email) {
        jdbcTemplate.update("INSERT INTO external_identities (provider_kind, issuer, subject, user_id, email, "
                        + "display_name, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
                providerKind, issuer, subject, userId, email, "member-" + userId,
                java.sql.Timestamp.from(Instant.now()));
    }

    private void postFeishuMessage(String channelKey, String token, String openId, String messageId, String text)
            throws Exception {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("token", token);
        event.put("header", Map.of("event_type", "im.message.receive_v1", "token", token));
        event.put("event", Map.of(
                "sender", Map.of("sender_type", "user", "sender_id", Map.of("open_id", openId)),
                "message", Map.of("message_id", messageId, "msg_type", "text", "chat_type", "p2p",
                        "content", JSON.writeValueAsString(Map.of("text", text)))));
        HttpResponse<String> response = sendFeishuCallback(channelKey, JSON.writeValueAsString(event));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    }

    private HttpResponse<String> sendFeishuCallback(String channelKey, String body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + port + "/api/v1/channels/feishu/" + channelKey + "/callback"))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpServer mockFeishu() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            if ("/open-apis/auth/v3/tenant_access_token/internal".equals(path)) {
                exchange.getRequestBody().readAllBytes();
                respond(exchange, 200, "{\"code\":0,\"tenant_access_token\":\"fs-apr-access\",\"expire\":7200}");
            } else if ("/open-apis/im/v1/messages".equals(path)) {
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

    private Map<String, Object> approvalStep(String name, List<Long> approvers, Integer timeoutMinutes,
            Boolean notifyOnCreate, String notifyChannel, List<Long> escalateUserIds, Integer escalateBeforeMinutes) {
        Map<String, Object> step = new LinkedHashMap<>();
        step.put("name", name);
        step.put("type", "approval");
        step.put("approverUserIds", approvers);
        if (timeoutMinutes != null) {
            step.put("timeoutMinutes", timeoutMinutes);
        }
        if (notifyOnCreate != null) {
            step.put("notifyOnCreate", notifyOnCreate);
        }
        if (notifyChannel != null) {
            step.put("notifyChannel", notifyChannel);
        }
        if (escalateUserIds != null) {
            step.put("escalateUserIds", escalateUserIds);
        }
        if (escalateBeforeMinutes != null) {
            step.put("escalateBeforeMinutes", escalateBeforeMinutes);
        }
        return step;
    }

    private HttpResponse<String> createWorkflow(String admin, String name, List<Map<String, Object>> steps)
            throws Exception {
        return send("POST", "/api/v1/admin/workflows", Map.of("name", name + " " + System.nanoTime(), "steps", steps),
                admin);
    }

    private long workflowId(String admin, String name, List<Map<String, Object>> steps) throws Exception {
        HttpResponse<String> created = createWorkflow(admin, name, steps);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).path("id").asLong();
    }

    private long startRun(String admin, long workflowId, String input) throws Exception {
        HttpResponse<String> started = send("POST", "/api/v1/admin/workflows/" + workflowId + "/run",
                Map.of("input", input), admin);
        assertThat(started.statusCode()).as(started.body()).isEqualTo(200);
        return JSON.readTree(started.body()).path("id").asLong();
    }

    private JsonNode awaitRunStatus(String admin, long runId, String expected) throws Exception {
        long deadline = System.currentTimeMillis() + 20_000;
        JsonNode last = null;
        while (System.currentTimeMillis() < deadline) {
            HttpResponse<String> response = send("GET", "/api/v1/admin/workflow-runs/" + runId, null, admin);
            assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
            last = JSON.readTree(response.body());
            if (expected.equals(last.path("status").asText())) {
                return last;
            }
            Thread.sleep(150);
        }
        throw new AssertionError("等待状态 " + expected + " 超时，当前：" + (last == null ? "无" : last.toString()));
    }

    private void updateSettings(String admin, Map<String, Object> values) throws Exception {
        HttpResponse<String> response = send("PUT", "/api/v1/admin/settings", Map.of("values", values), admin);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    }

    private record Member(long id, String username, String token) {}

    private Member createMember(String admin, String displayName) throws Exception {
        String username = "wfapprch_" + System.nanoTime();
        HttpResponse<String> created = send("POST", "/api/v1/members", Map.of(
                "username", username, "password", "member-pass-123",
                "displayName", displayName, "role", "MEMBER"), admin);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        long id = JSON.readTree(created.body()).path("id").asLong();
        return new Member(id, username, login(username, "member-pass-123"));
    }

    private String login() throws Exception {
        return login("admin", "plugento-dev");
    }

    private String login(String username, String password) throws Exception {
        HttpResponse<String> login = send("POST", "/api/v1/auth/login",
                Map.of("username", username, "password", password), null);
        assertThat(login.statusCode()).as(login.body()).isEqualTo(200);
        String cookie = login.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
        if ("admin".equals(username)) {
            adminTokenForCleanup = cookie;
        }
        return cookie;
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
}
