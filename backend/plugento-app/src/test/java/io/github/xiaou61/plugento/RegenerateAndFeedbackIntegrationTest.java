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
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class RegenerateAndFeedbackIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;

    @Autowired
    SlotRegistry slotRegistry;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final List<ModelRequest> captured = Collections.synchronizedList(new ArrayList<>());

    @BeforeEach
    void stubModelProvider() {
        captured.clear();
        slotRegistry.register(SlotType.MODEL_PROVIDER, "test-stub", ModelProvider.class, new ModelProvider() {
            @Override
            public void stream(ModelRequest request, ModelEndpoint endpoint, Consumer<ModelChunk> onChunk) {
                captured.add(request);
                onChunk.accept(new ModelChunk("回答：" + lastUserContent(request), List.of(), false, null, null));
                onChunk.accept(new ModelChunk("", List.of(), true, 1, 1));
            }
        });
    }

    private static String lastUserContent(ModelRequest request) {
        List<ChatMessage> messages = request.messages();
        for (int i = messages.size() - 1; i >= 0; i--) {
            if ("user".equals(messages.get(i).role())) {
                return messages.get(i).content();
            }
        }
        return "";
    }

    private static List<String> eventTypes(JsonNode detail) {
        List<String> types = new ArrayList<>();
        for (JsonNode event : detail.path("events")) {
            types.add(event.path("type").asText());
        }
        return types;
    }

    @Test
    @DisplayName("重新生成：清理上一轮助手输出并复用用户提问重跑")
    void regenerateLastReply() throws Exception {
        String access = login();
        long agentId = createAgent(access, "重新生成测试 Agent");
        long sessionId = createSession(access, agentId);
        try {
            long baseUp = JSON.readTree(get("/api/v1/admin/runs/feedback-summary", access).body()).path("up").asLong();
            long firstRunId = startAndAwait(access, sessionId, "第一问");
            JsonNode before = JSON.readTree(get("/api/v1/sessions/" + sessionId, access).body());
            assertThat(eventTypes(before)).containsExactly("USER_MESSAGE", "ASSISTANT_MESSAGE");
            assertThat(putJson("/api/v1/runs/" + firstRunId + "/feedback", Map.of("rating", "UP"), access).statusCode())
                    .isEqualTo(200);
            JsonNode rated = JSON.readTree(get("/api/v1/sessions/" + sessionId, access).body());
            assertThat(rated.path("feedbackByRun").path(String.valueOf(firstRunId)).asText()).isEqualTo("UP");
            assertThat(JSON.readTree(get("/api/v1/admin/runs/feedback-summary", access).body()).path("up").asLong())
                    .isEqualTo(baseUp + 1);

            HttpResponse<String> regenerated = postJson("/api/v1/sessions/" + sessionId + "/regenerate", Map.of(),
                    access);
            assertThat(regenerated.statusCode()).as(regenerated.body()).isEqualTo(200);
            long newRunId = JSON.readTree(regenerated.body()).get("id").asLong();
            assertThat(newRunId).isNotEqualTo(firstRunId);
            assertThat(awaitRun(access, newRunId)).isEqualTo("COMPLETED");

            JsonNode after = JSON.readTree(get("/api/v1/sessions/" + sessionId, access).body());
            assertThat(eventTypes(after)).containsExactly("USER_MESSAGE", "ASSISTANT_MESSAGE");
            List<String> messageContents = new ArrayList<>();
            for (JsonNode message : after.path("messages")) {
                messageContents.add(message.path("content").asText());
            }
            // rc.3 Phase B：单人会话的用户消息在模型输入中同样带「发送人姓名：」前缀（ADR-0034）
            assertThat(messageContents).containsExactly("第一问", "回答：管理员：第一问");
            assertThat(after.path("events").get(0).path("runId").asLong()).isEqualTo(firstRunId);
            assertThat(after.path("events").get(1).path("runId").asLong()).isEqualTo(newRunId);
            // 重新生成清理旧回答后，旧 Run 的反馈一并清除，管理端统计不残留
            assertThat(after.path("feedbackByRun").size()).isZero();
            assertThat(JSON.readTree(get("/api/v1/admin/runs/feedback-summary", access).body()).path("up").asLong())
                    .isEqualTo(baseUp);
            assertThat(lastUserContent(captured.get(captured.size() - 1))).isEqualTo("管理员：第一问");
        } finally {
            delete("/api/v1/sessions/" + sessionId, access);
            delete("/api/v1/agent-profiles/" + agentId, access);
        }
    }

    @Test
    @DisplayName("无提问重新生成返回 400；反馈可点赞/点踩/取消并随会话回显")
    void regenerateWithoutQuestionAndFeedbackFlow() throws Exception {
        String access = login();
        long agentId = createAgent(access, "反馈测试 Agent");
        long sessionId = createSession(access, agentId);
        try {
            JsonNode baseSummary = JSON.readTree(get("/api/v1/admin/runs/feedback-summary", access).body());
            long baseUp = baseSummary.path("up").asLong();
            long baseDown = baseSummary.path("down").asLong();

            HttpResponse<String> empty = postJson("/api/v1/sessions/" + sessionId + "/regenerate", Map.of(), access);
            assertThat(empty.statusCode()).isEqualTo(400);
            assertThat(JSON.readTree(empty.body()).path("error").asText()).contains("没有可重新生成的提问");

            long runId = startAndAwait(access, sessionId, "需要反馈的问题");
            HttpResponse<String> invalid = putJson("/api/v1/runs/" + runId + "/feedback",
                    Map.of("rating", "MAYBE"), access);
            assertThat(invalid.statusCode()).isEqualTo(400);

            HttpResponse<String> up = putJson("/api/v1/runs/" + runId + "/feedback", Map.of("rating", "UP"), access);
            assertThat(up.statusCode()).as(up.body()).isEqualTo(200);
            assertThat(JSON.readTree(up.body()).path("rating").asText()).isEqualTo("UP");
            JsonNode detail = JSON.readTree(get("/api/v1/sessions/" + sessionId, access).body());
            assertThat(detail.path("feedbackByRun").path(String.valueOf(runId)).asText()).isEqualTo("UP");
            assertThat(JSON.readTree(get("/api/v1/runs/" + runId + "/feedback", access).body())
                    .path("rating").asText()).isEqualTo("UP");

            // 管理端反馈统计与运行列表回显
            JsonNode summaryUp = JSON.readTree(get("/api/v1/admin/runs/feedback-summary", access).body());
            assertThat(summaryUp.path("up").asLong()).isEqualTo(baseUp + 1);
            assertThat(summaryUp.path("down").asLong()).isEqualTo(baseDown);
            assertThat(summaryUp.path("total").asLong()).isEqualTo(baseUp + baseDown + 1);
            JsonNode adminRuns = JSON.readTree(get("/api/v1/admin/runs?page=1&size=10&sessionId=" + sessionId, access)
                    .body());
            JsonNode adminRun = adminRuns.path("items").get(0);
            assertThat(adminRun.path("id").asLong()).isEqualTo(runId);
            assertThat(adminRun.path("feedback").asText()).isEqualTo("UP");

            HttpResponse<String> down = putJson("/api/v1/runs/" + runId + "/feedback", Map.of("rating", "DOWN"),
                    access);
            assertThat(JSON.readTree(down.body()).path("rating").asText()).isEqualTo("DOWN");
            assertThat(JSON.readTree(get("/api/v1/runs/" + runId + "/feedback", access).body())
                    .path("rating").asText()).isEqualTo("DOWN");
            JsonNode summaryDown = JSON.readTree(get("/api/v1/admin/runs/feedback-summary", access).body());
            assertThat(summaryDown.path("up").asLong()).isEqualTo(baseUp);
            assertThat(summaryDown.path("down").asLong()).isEqualTo(baseDown + 1);

            HttpResponse<String> cleared = delete("/api/v1/runs/" + runId + "/feedback", access);
            assertThat(cleared.statusCode()).isEqualTo(204);
            assertThat(JSON.readTree(get("/api/v1/sessions/" + sessionId, access).body())
                    .path("feedbackByRun").size()).isZero();
            assertThat(JSON.readTree(get("/api/v1/runs/" + runId + "/feedback", access).body())
                    .path("rating").isNull()).isTrue();

            assertThat(putJson("/api/v1/runs/99999999/feedback", Map.of("rating", "UP"), access).statusCode())
                    .isEqualTo(404);

            // 删除会话时一并清理该会话 Run 的反馈
            assertThat(putJson("/api/v1/runs/" + runId + "/feedback", Map.of("rating", "UP"), access).statusCode())
                    .isEqualTo(200);
            assertThat(delete("/api/v1/sessions/" + sessionId, access).statusCode()).isEqualTo(204);
            JsonNode summaryAfterDelete = JSON.readTree(get("/api/v1/admin/runs/feedback-summary", access).body());
            assertThat(summaryAfterDelete.path("up").asLong()).isEqualTo(baseUp);
            assertThat(summaryAfterDelete.path("down").asLong()).isEqualTo(baseDown);
        } finally {
            delete("/api/v1/sessions/" + sessionId, access);
            delete("/api/v1/agent-profiles/" + agentId, access);
        }
    }

    private long startAndAwait(String access, long sessionId, String content) throws Exception {
        HttpResponse<String> started = postJson("/api/v1/sessions/" + sessionId + "/runs",
                Map.of("content", content), access);
        assertThat(started.statusCode()).as(started.body()).isEqualTo(200);
        long runId = JSON.readTree(started.body()).get("id").asLong();
        assertThat(awaitRun(access, runId)).isEqualTo("COMPLETED");
        return runId;
    }

    private String awaitRun(String access, long runId) throws Exception {
        long deadline = System.currentTimeMillis() + 20_000;
        String status = "RUNNING";
        while (System.currentTimeMillis() < deadline) {
            HttpResponse<String> response = get("/api/v1/runs/" + runId, access);
            assertThat(response.statusCode()).isEqualTo(200);
            status = JSON.readTree(response.body()).path("status").asText();
            if ("COMPLETED".equals(status) || "FAILED".equals(status) || "CANCELLED".equals(status)) {
                return status;
            }
            Thread.sleep(100);
        }
        return status;
    }

    private long createAgent(String access, String name) throws Exception {
        HttpResponse<String> created = postJson("/api/v1/agent-profiles",
                Map.of("name", name + " " + System.nanoTime(), "category", "测试", "systemPrompt", "你是测试 Agent"),
                access);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).get("id").asLong();
    }

    private long createSession(String access, long agentId) throws Exception {
        HttpResponse<String> created = postJson("/api/v1/sessions",
                Map.of("title", "重新生成与反馈测试会话", "agentProfileId", agentId), access);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).get("id").asLong();
    }

    private String login() throws Exception {
        HttpResponse<String> login = postJson("/api/v1/auth/login",
                Map.of("username", "admin", "password", "plugento-dev"), null);
        assertThat(login.statusCode()).isEqualTo(200);
        return login.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private HttpResponse<String> postJson(String path, Object body, String token) throws Exception {
        return sendJson(path, body, token, "POST");
    }

    private HttpResponse<String> putJson(String path, Object body, String token) throws Exception {
        return sendJson(path, body, token, "PUT");
    }

    private HttpResponse<String> sendJson(String path, Object body, String token, String method) throws Exception {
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
