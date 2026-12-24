package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "plugento.external-agents.enabled=true",
        "plugento.external-agents.workspace-dir=${java.io.tmpdir}/plugento-test/external-workspaces"
})
@ActiveProfiles("test")
class ExternalAgentIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;

    @org.springframework.beans.factory.annotation.Autowired
    JdbcTemplate jdbcTemplate;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @Test
    @DisplayName("外部运行底座：模块能力、底座 CRUD、创建 Agent 选择运行底座、外部会话与 ACP 运行全链路")
    void externalRuntimeBaseFlow() throws Exception {
        String access = login();

        HttpResponse<String> capabilities = get("/api/v1/capabilities", access);
        assertThat(capabilities.statusCode()).isEqualTo(200);
        assertThat(capabilities.body()).contains("external-agents").contains("external");
        JsonNode capabilitiesJson = JSON.readTree(capabilities.body());
        assertThat(capabilitiesJson.path("capabilities").toString()).contains("external-agents");
        assertThat(capabilitiesJson.path("modules").toString()).contains("external-agents");

        HttpResponse<String> status = get("/api/v1/admin/external-agents/status", access);
        assertThat(status.statusCode()).isEqualTo(200);
        JsonNode statusJson = JSON.readTree(status.body());
        assertThat(statusJson.path("enabled").asBoolean()).isTrue();
        assertThat(statusJson.path("sandboxModes").toString()).contains("LOCAL", "DOCKER");
        assertThat(statusJson.path("permissionModes").toString()).contains("READ_ONLY", "WORKSPACE_WRITE", "FULL_AUTO");

        HttpResponse<String> templates = get("/api/v1/admin/external-agents/templates", access);
        assertThat(templates.statusCode()).isEqualTo(200);
        assertThat(templates.body()).contains("claude-code", "codex", "pi");

        String key = "fake-acp-" + System.nanoTime();
        String script = Path.of("src/test/resources/fake_external_acp_agent.py").toAbsolutePath().toString();
        Map<String, Object> runtimeInput = new LinkedHashMap<>();
        runtimeInput.put("runtimeKey", key);
        runtimeInput.put("name", "Fake ACP " + key);
        runtimeInput.put("icon", "🧪");
        runtimeInput.put("category", "测试");
        runtimeInput.put("description", "fake external runtime base");
        runtimeInput.put("protocol", "ACP");
        runtimeInput.put("command", List.of("python", script));
        runtimeInput.put("sandboxMode", "LOCAL");
        runtimeInput.put("permissionMode", "WORKSPACE_WRITE");
        runtimeInput.put("env", Map.of("DEMO_ENV", "hello"));
        runtimeInput.put("secretEnv", Map.of("DEMO_SECRET", "s3cr3t-value"));
        runtimeInput.put("enabled", true);
        HttpResponse<String> createdRuntime = postJson("/api/v1/admin/external-agents", runtimeInput, access);
        assertThat(createdRuntime.statusCode()).as(createdRuntime.body()).isEqualTo(200);
        JsonNode runtimeJson = JSON.readTree(createdRuntime.body());
        long runtimeId = runtimeJson.get("id").asLong();
        assertThat(runtimeJson.path("secretKeys").toString()).contains("DEMO_SECRET");
        assertThat(createdRuntime.body()).doesNotContain("s3cr3t-value");

        long agentId = -1;
        long sessionId = -1;
        try {
            HttpResponse<String> list = get("/api/v1/admin/external-agents?page=1&size=50", access);
            assertThat(list.statusCode()).isEqualTo(200);
            assertThat(list.body()).contains(key).contains("claude-code", "codex", "pi").doesNotContain("s3cr3t-value");

            String agentName = "Fake 外部底座 Agent " + key;
            Map<String, Object> agentInput = new LinkedHashMap<>();
            agentInput.put("name", agentName);
            agentInput.put("description", "使用外部运行底座的 Agent");
            agentInput.put("icon", "🧪");
            agentInput.put("category", "测试");
            agentInput.put("runtimeKind", key);
            agentInput.put("enabled", true);
            HttpResponse<String> createdAgent = postJson("/api/v1/agent-profiles", agentInput, access);
            assertThat(createdAgent.statusCode()).as(createdAgent.body()).isEqualTo(200);
            JsonNode agentJson = JSON.readTree(createdAgent.body());
            agentId = agentJson.get("id").asLong();
            assertThat(agentJson.path("runtimeKind").asText()).isEqualTo(key);

            HttpResponse<String> agents = get("/api/v1/agents", access);
            assertThat(agents.statusCode()).isEqualTo(200);
            JsonNode externalAgent = null;
            for (JsonNode item : JSON.readTree(agents.body())) {
                if (item.path("id").asLong() == agentId) {
                    externalAgent = item;
                    break;
                }
            }
            assertThat(externalAgent).as("工作台 /agents 应包含使用外部运行底座的 Agent").isNotNull();
            assertThat(externalAgent.path("kind").asText()).isEqualTo("EXTERNAL");
            assertThat(externalAgent.path("runtimeKind").asText()).isEqualTo(key);

            HttpResponse<String> session = postJson("/api/v1/sessions",
                    Map.of("title", "外部底座测试", "agentProfileId", agentId), access);
            assertThat(session.statusCode()).as(session.body()).isEqualTo(200);
            JsonNode sessionJson = JSON.readTree(session.body());
            sessionId = sessionJson.get("id").asLong();
            assertThat(sessionJson.path("agentProfileId").asLong()).isEqualTo(agentId);
            assertThat(sessionJson.path("agentKind").asText()).isEqualTo(key);

            HttpResponse<String> started = postJson("/api/v1/sessions/" + sessionId + "/runs",
                    Map.of("content", "请检查工作区"), access);
            assertThat(started.statusCode()).as(started.body()).isEqualTo(200);
            long runId = JSON.readTree(started.body()).get("id").asLong();

            String finalStatus = awaitRun(access, runId);
            assertThat(finalStatus).as("外部底座运行最终状态").isEqualTo("COMPLETED");

            HttpResponse<String> detail = get("/api/v1/sessions/" + sessionId, access);
            assertThat(detail.statusCode()).isEqualTo(200);
            String messages = JSON.readTree(detail.body()).path("messages").toString();
            // rc.3 Phase B：外部底座 prompt 的用户消息带「发送人姓名：」前缀（ADR-0034）
            assertThat(messages).contains("外部 ACP 收到：管理员：请检查工作区", "（已授权）");
            String events = JSON.readTree(detail.body()).path("events").toString();
            assertThat(events).contains("USER_MESSAGE", "THOUGHT", "PLAN", "TOOL_CALL", "TOOL_RESULT",
                    "ASSISTANT_MESSAGE", "正在分析请求", "检查工作区", "读取结果 OK");

            // 第二轮：同一会话通过 session/load 恢复 ACP 会话，只发送本轮新消息，历史回放不映射到工作台
            HttpResponse<String> secondStarted = postJson("/api/v1/sessions/" + sessionId + "/runs",
                    Map.of("content", "第二轮问题"), access);
            assertThat(secondStarted.statusCode()).as(secondStarted.body()).isEqualTo(200);
            long secondRunId = JSON.readTree(secondStarted.body()).get("id").asLong();
            assertThat(awaitRun(access, secondRunId)).as("外部底座第二轮运行最终状态").isEqualTo("COMPLETED");
            JsonNode secondMessages = JSON.readTree(get("/api/v1/sessions/" + sessionId, access).body()).path("messages");
            String secondAssistant = null;
            for (JsonNode message : secondMessages) {
                if (message.path("runId").asLong() == secondRunId && "ASSISTANT".equals(message.path("role").asText())) {
                    secondAssistant = message.path("content").asText();
                }
            }
            assertThat(secondAssistant).as("第二轮应恢复既有 ACP 会话").isNotNull()
                    .contains("（已恢复）外部 ACP 收到：管理员：第二轮问题")
                    .doesNotContain("请检查工作区")
                    .doesNotContain("历史回放");
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT acp_session_id FROM external_agent_sessions WHERE session_id = ? AND runtime_key = ?",
                    String.class, sessionId, key)).isEqualTo("sess_external_1");
            String secondEvents = JSON.readTree(get("/api/v1/sessions/" + sessionId, access).body())
                    .path("events").toString();
            assertThat(secondEvents).contains("NOTICE").contains("resume").contains("已恢复上次会话上下文");

            HttpResponse<String> sse = get("/api/v1/runs/" + runId + "/events?afterSeq=0", access);
            assertThat(sse.statusCode()).isEqualTo(200);
            assertThat(sse.body()).contains("message.delta", "thought.delta", "plan.updated",
                    "tool.started", "tool.finished", "run.finished");

            HttpResponse<String> audit = get("/api/v1/admin/audit-logs?page=1&size=20&action=external.create", access);
            assertThat(audit.statusCode()).isEqualTo(200);
            assertThat(audit.body()).contains("external.create").doesNotContain("s3cr3t-value");

            Map<String, Object> disable = new LinkedHashMap<>();
            disable.put("enabled", false);
            HttpResponse<String> patched = patchJson("/api/v1/admin/external-agents/" + runtimeId, disable, access);
            assertThat(patched.statusCode()).as(patched.body()).isEqualTo(200);
            HttpResponse<String> rejectedSession = postJson("/api/v1/sessions",
                    Map.of("title", "应被拒绝", "agentProfileId", agentId), access);
            assertThat(rejectedSession.statusCode()).isEqualTo(400);
        } finally {
            if (agentId > 0) {
                delete("/api/v1/agent-profiles/" + agentId, access);
            }
            if (sessionId > 0) {
                jdbcTemplate.update("DELETE FROM external_agent_sessions WHERE session_id = ?", sessionId);
                delete("/api/v1/sessions/" + sessionId, access);
            }
            delete("/api/v1/admin/external-agents/" + runtimeId, access);
        }
    }

    @Test
    @DisplayName("ACP 会话恢复被拒绝时回退新建会话，并携带完整历史 prompt")
    void externalRuntimeFallsBackToNewSessionWhenLoadRejected() throws Exception {
        String access = login();
        String key = "fake-acp-noload-" + System.nanoTime();
        String script = Path.of("src/test/resources/fake_external_acp_agent.py").toAbsolutePath().toString();
        Map<String, Object> runtimeInput = new LinkedHashMap<>();
        runtimeInput.put("runtimeKey", key);
        runtimeInput.put("name", "Fake ACP NoLoad " + key);
        runtimeInput.put("icon", "🧪");
        runtimeInput.put("category", "测试");
        runtimeInput.put("protocol", "ACP");
        runtimeInput.put("command", List.of("python", script));
        runtimeInput.put("sandboxMode", "LOCAL");
        runtimeInput.put("permissionMode", "FULL_AUTO");
        runtimeInput.put("env", Map.of("FAKE_REJECT_LOAD", "1"));
        runtimeInput.put("enabled", true);
        HttpResponse<String> createdRuntime = postJson("/api/v1/admin/external-agents", runtimeInput, access);
        assertThat(createdRuntime.statusCode()).as(createdRuntime.body()).isEqualTo(200);
        long runtimeId = JSON.readTree(createdRuntime.body()).get("id").asLong();
        long agentId = -1;
        long sessionId = -1;
        try {
            Map<String, Object> agentInput = new LinkedHashMap<>();
            agentInput.put("name", "Fake 回退 Agent " + key);
            agentInput.put("category", "测试");
            agentInput.put("runtimeKind", key);
            agentInput.put("enabled", true);
            HttpResponse<String> createdAgent = postJson("/api/v1/agent-profiles", agentInput, access);
            assertThat(createdAgent.statusCode()).as(createdAgent.body()).isEqualTo(200);
            agentId = JSON.readTree(createdAgent.body()).get("id").asLong();
            HttpResponse<String> session = postJson("/api/v1/sessions",
                    Map.of("title", "外部底座回退测试", "agentProfileId", agentId), access);
            assertThat(session.statusCode()).as(session.body()).isEqualTo(200);
            sessionId = JSON.readTree(session.body()).get("id").asLong();
            long firstRunId = JSON.readTree(postJson("/api/v1/sessions/" + sessionId + "/runs",
                    Map.of("content", "第一轮问题"), access).body()).get("id").asLong();
            assertThat(awaitRun(access, firstRunId)).isEqualTo("COMPLETED");
            long secondRunId = JSON.readTree(postJson("/api/v1/sessions/" + sessionId + "/runs",
                    Map.of("content", "第二轮问题"), access).body()).get("id").asLong();
            assertThat(awaitRun(access, secondRunId)).isEqualTo("COMPLETED");
            String secondAssistant = null;
            for (JsonNode message : JSON.readTree(get("/api/v1/sessions/" + sessionId, access).body()).path("messages")) {
                if (message.path("runId").asLong() == secondRunId && "ASSISTANT".equals(message.path("role").asText())) {
                    secondAssistant = message.path("content").asText();
                }
            }
            assertThat(secondAssistant).as("回退后应把历史拼进新会话 prompt").isNotNull()
                    .contains("用户：管理员：第一轮问题")
                    .contains("第二轮问题")
                    .doesNotContain("（已恢复）");
        } finally {
            if (sessionId > 0) {
                jdbcTemplate.update("DELETE FROM external_agent_sessions WHERE session_id = ?", sessionId);
                delete("/api/v1/sessions/" + sessionId, access);
            }
            if (agentId > 0) {
                delete("/api/v1/agent-profiles/" + agentId, access);
            }
            delete("/api/v1/admin/external-agents/" + runtimeId, access);
        }
    }

    @Test
    @DisplayName("Phase C 回归：外部底座（ACP）会话共享给成员后，成员可查看、发起 Run、读 Run SSE，initiator 归属成员")
    void sharedSessionExternalAgentFlow() throws Exception {
        String admin = login();
        String key = "fake-acp-share-" + System.nanoTime();
        String script = Path.of("src/test/resources/fake_external_acp_agent.py").toAbsolutePath().toString();
        Map<String, Object> runtimeInput = new LinkedHashMap<>();
        runtimeInput.put("runtimeKey", key);
        runtimeInput.put("name", "Fake ACP Share " + key);
        runtimeInput.put("protocol", "ACP");
        runtimeInput.put("command", List.of("python", script));
        runtimeInput.put("sandboxMode", "LOCAL");
        runtimeInput.put("permissionMode", "WORKSPACE_WRITE");
        runtimeInput.put("enabled", true);
        HttpResponse<String> createdRuntime = postJson("/api/v1/admin/external-agents", runtimeInput, admin);
        assertThat(createdRuntime.statusCode()).as(createdRuntime.body()).isEqualTo(200);
        long runtimeId = JSON.readTree(createdRuntime.body()).get("id").asLong();
        long agentId = -1;
        long sessionId = -1;
        long memberId = -1;
        String username = "acp_member_" + System.nanoTime();
        String memberAccess = null;
        try {
            Map<String, Object> agentInput = new LinkedHashMap<>();
            agentInput.put("name", "Fake 共享外部底座 Agent " + key);
            agentInput.put("icon", "🧪");
            agentInput.put("category", "测试");
            agentInput.put("runtimeKind", key);
            agentInput.put("enabled", true);
            HttpResponse<String> createdAgent = postJson("/api/v1/agent-profiles", agentInput, admin);
            assertThat(createdAgent.statusCode()).as(createdAgent.body()).isEqualTo(200);
            agentId = JSON.readTree(createdAgent.body()).path("id").asLong();

            HttpResponse<String> session = postJson("/api/v1/sessions",
                    Map.of("title", "外部底座共享测试", "agentProfileId", agentId), admin);
            assertThat(session.statusCode()).as(session.body()).isEqualTo(200);
            sessionId = JSON.readTree(session.body()).path("id").asLong();

            HttpResponse<String> createdMember = postJson("/api/v1/members", Map.of(
                    "username", username, "password", "member-pass-123",
                    "displayName", "外部分享成员", "role", "MEMBER"), admin);
            assertThat(createdMember.statusCode()).as(createdMember.body()).isEqualTo(200);
            memberId = JSON.readTree(createdMember.body()).path("id").asLong();
            HttpResponse<String> loginMember = postJson("/api/v1/auth/login",
                    Map.of("username", username, "password", "member-pass-123"), null);
            assertThat(loginMember.statusCode()).isEqualTo(200);
            memberAccess = loginMember.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];

            // 非成员访问 404，加入为 Participant 后可见
            assertThat(get("/api/v1/sessions/" + sessionId, memberAccess).statusCode()).isEqualTo(404);
            HttpResponse<String> added = postJson("/api/v1/sessions/" + sessionId + "/members",
                    Map.of("userId", memberId, "role", "PARTICIPANT"), admin);
            assertThat(added.statusCode()).as(added.body()).isEqualTo(200);
            HttpResponse<String> memberDetail = get("/api/v1/sessions/" + sessionId, memberAccess);
            assertThat(memberDetail.statusCode()).as(memberDetail.body()).isEqualTo(200);
            assertThat(JSON.readTree(memberDetail.body()).path("session").path("role").asText())
                    .isEqualTo("PARTICIPANT");

            // 成员对共享的外部底座会话发起 Run：委托身份为成员，ACP 会话绑定在该会话
            HttpResponse<String> started = postJson("/api/v1/sessions/" + sessionId + "/runs",
                    Map.of("content", "成员发起的外部底座问题"), memberAccess);
            assertThat(started.statusCode()).as(started.body()).isEqualTo(200);
            long runId = JSON.readTree(started.body()).get("id").asLong();
            assertThat(awaitRun(memberAccess, runId)).as("成员发起的外部底座运行最终状态").isEqualTo("COMPLETED");

            Long initiator = jdbcTemplate.queryForObject(
                    "SELECT initiator_user_id FROM runs WHERE id = ?", Long.class, runId);
            assertThat(initiator).isEqualTo(memberId);
            String detailBody = get("/api/v1/sessions/" + sessionId, memberAccess).body();
            assertThat(detailBody).contains("外部分享成员：成员发起的外部底座问题", "外部 ACP 收到", "ASSISTANT_MESSAGE");
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT acp_session_id FROM external_agent_sessions WHERE session_id = ? AND runtime_key = ?",
                    String.class, sessionId, key)).isNotBlank();

            // Run SSE 放宽到会话成员
            HttpResponse<String> runSse = get("/api/v1/runs/" + runId + "/events?afterSeq=0", memberAccess);
            assertThat(runSse.statusCode()).as(runSse.body()).isEqualTo(200);
            assertThat(runSse.body()).contains("message.delta", "run.finished");

            // 成员可读取会话级 SSE 回放持久化事件（读到 USER_MESSAGE 即关闭连接）
            HttpRequest sseRequest = HttpRequest.newBuilder(
                            uri("/api/v1/sessions/" + sessionId + "/events/stream?afterId=0"))
                    .timeout(Duration.ofSeconds(5)).header("Cookie", memberAccess).GET().build();
            HttpResponse<InputStream> sessionSse = http.send(sseRequest, HttpResponse.BodyHandlers.ofInputStream());
            assertThat(sessionSse.statusCode()).as("会话 SSE 状态").isEqualTo(200);
            StringBuilder sseText = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(sessionSse.body(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    sseText.append(line).append('\n');
                    if (sseText.indexOf("USER_MESSAGE") >= 0) {
                        break;
                    }
                }
            }
            assertThat(sseText.toString()).contains("session.event", "USER_MESSAGE");
        } finally {
            if (sessionId > 0) {
                jdbcTemplate.update("DELETE FROM external_agent_sessions WHERE session_id = ?", sessionId);
                delete("/api/v1/sessions/" + sessionId, admin);
            }
            if (memberId > 0) {
                delete("/api/v1/members/" + memberId, admin);
            }
            if (agentId > 0) {
                delete("/api/v1/agent-profiles/" + agentId, admin);
            }
            delete("/api/v1/admin/external-agents/" + runtimeId, admin);
        }
    }

    private String awaitRun(String access, long runId) throws Exception {
        long deadline = System.currentTimeMillis() + 20_000;
        String status = "RUNNING";
        while (System.currentTimeMillis() < deadline) {
            HttpResponse<String> response = get("/api/v1/runs/" + runId, access);
            assertThat(response.statusCode()).isEqualTo(200);
            JsonNode json = JSON.readTree(response.body());
            status = json.path("status").asText();
            if ("COMPLETED".equals(status) || "FAILED".equals(status) || "CANCELLED".equals(status)) {
                if ("FAILED".equals(status)) {
                    System.out.println("run failed: " + json.path("errorMessage").asText());
                }
                return status;
            }
            Thread.sleep(150);
        }
        return status;
    }

    private String login() throws Exception {
        HttpResponse<String> login = postJson("/api/v1/auth/login",
                Map.of("username", "admin", "password", "plugento-dev"), null);
        assertThat(login.statusCode()).isEqualTo(200);
        return login.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private HttpResponse<String> postJson(String path, Object body, String token) throws Exception {
        return jsonRequest("POST", path, body, token);
    }

    private HttpResponse<String> patchJson(String path, Object body, String token) throws Exception {
        return jsonRequest("PATCH", path, body, token);
    }

    private HttpResponse<String> jsonRequest(String method, String path, Object body, String token) throws Exception {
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
