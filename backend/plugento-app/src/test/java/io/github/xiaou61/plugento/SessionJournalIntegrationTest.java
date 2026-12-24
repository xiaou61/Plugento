package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.kernel.api.core.ChatMessage;
import io.github.xiaou61.plugento.kernel.api.model.ModelChunk;
import io.github.xiaou61.plugento.kernel.api.model.ModelEndpoint;
import io.github.xiaou61.plugento.kernel.api.model.ModelProvider;
import io.github.xiaou61.plugento.kernel.api.model.ModelRequest;
import io.github.xiaou61.plugento.kernel.api.slot.SlotType;
import io.github.xiaou61.plugento.kernel.application.ChatService;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class SessionJournalIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;

    @Autowired
    SlotRegistry slotRegistry;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    ChatService chatService;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final List<ModelRequest> captured = Collections.synchronizedList(new ArrayList<>());

    @BeforeEach
    void stubModelProvider() {
        captured.clear();
        registerProvider(0, "回答：");
    }

    private void registerProvider(long delayMs, String summaryText) {
        slotRegistry.register(SlotType.MODEL_PROVIDER, "test-stub", ModelProvider.class, new ModelProvider() {
            @Override
            public void stream(ModelRequest request, ModelEndpoint endpoint, Consumer<ModelChunk> onChunk) {
                captured.add(request);
                if (delayMs > 0) {
                    try {
                        Thread.sleep(delayMs);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                boolean compact = request.messages().stream()
                        .anyMatch(m -> "system".equals(m.role()) && m.content().contains("会话压缩助手"));
                String text = compact ? summaryText : "回答：" + lastUserContent(request);
                onChunk.accept(new ModelChunk(text, List.of(), false, null, null));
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

    @Test
    @DisplayName("同会话串行排队：第二条消息 QUEUED，完成后按序执行并可取消排队消息")
    void queueAndCancelQueuedRun() throws Exception {
        registerProvider(1500, "压缩摘要内容");
        String access = login();
        long agentId = createAgent(access, "排队测试 Agent");
        long sessionId = -1;
        try {
            sessionId = createSession(access, agentId);
            HttpResponse<String> first = postJson("/api/v1/sessions/" + sessionId + "/runs",
                    Map.of("content", "第一问"), access);
            assertThat(first.statusCode()).as(first.body()).isEqualTo(200);
            long firstRunId = JSON.readTree(first.body()).get("id").asLong();

            HttpResponse<String> second = postJson("/api/v1/sessions/" + sessionId + "/runs",
                    Map.of("content", "第二问"), access);
            assertThat(second.statusCode()).as(second.body()).isEqualTo(200);
            JsonNode secondJson = JSON.readTree(second.body());
            long secondRunId = secondJson.get("id").asLong();
            assertThat(secondJson.path("status").asText()).isEqualTo("QUEUED");

            JsonNode queuedDetail = JSON.readTree(get("/api/v1/sessions/" + sessionId, access).body());
            assertThat(queuedDetail.path("activeRunId").isNull()).isFalse();
            assertThat(queuedDetail.path("events").toString()).contains("QUEUED_MESSAGE", "第二问");

            assertThat(awaitRun(access, firstRunId)).isEqualTo("COMPLETED");
            assertThat(awaitRun(access, secondRunId)).isEqualTo("COMPLETED");

            JsonNode detail = JSON.readTree(get("/api/v1/sessions/" + sessionId, access).body());
            assertThat(detail.path("activeRunId").isNull()).isTrue();
            List<String> types = new ArrayList<>();
            for (JsonNode event : detail.path("events")) {
                types.add(event.path("type").asText());
            }
            assertThat(types).containsExactly("USER_MESSAGE", "ASSISTANT_MESSAGE", "USER_MESSAGE",
                    "ASSISTANT_MESSAGE");
            List<String> messageContents = new ArrayList<>();
            for (JsonNode message : detail.path("messages")) {
                messageContents.add(message.path("content").asText());
            }
            // rc.3 Phase B：模型输入里的用户消息带「发送人姓名：」前缀（ADR-0034）
            assertThat(messageContents).containsExactly("第一问", "回答：管理员：第一问", "第二问", "回答：管理员：第二问");

            // 排队中取消：QUEUED_MESSAGE 被移除并记录取消通知
            long thirdRunId = JSON.readTree(postJson("/api/v1/sessions/" + sessionId + "/runs",
                    Map.of("content", "第三问"), access).body()).get("id").asLong();
            long fourthRunId = JSON.readTree(postJson("/api/v1/sessions/" + sessionId + "/runs",
                    Map.of("content", "第四问"), access).body()).get("id").asLong();
            HttpResponse<String> cancelled = postJson("/api/v1/runs/" + fourthRunId + "/cancel", Map.of(), access);
            assertThat(cancelled.statusCode()).as(cancelled.body()).isEqualTo(200);
            assertThat(awaitRun(access, fourthRunId)).isEqualTo("CANCELLED");
            assertThat(awaitRun(access, thirdRunId)).isEqualTo("COMPLETED");
            JsonNode afterCancel = JSON.readTree(get("/api/v1/sessions/" + sessionId + "?x=1", access).body());
            assertThat(afterCancel.path("events").toString())
                    .doesNotContain("QUEUED_MESSAGE").doesNotContain("第四问")
                    .contains("已取消排队消息");
        } finally {
            if (sessionId > 0) {
                delete("/api/v1/sessions/" + sessionId, access);
            }
            delete("/api/v1/agent-profiles/" + agentId, access);
        }
    }

    @Test
    @DisplayName("上下文清空/压缩、分叉、回退与会话历史搜索")
    void contextOperationsForkRewindAndSearch() throws Exception {
        registerProvider(0, "压缩摘要内容");
        String access = login();
        long agentId = createAgent(access, "上下文操作 Agent");
        long sessionId = -1;
        long forkId = -1;
        long partialForkId = -1;
        try {
            sessionId = createSession(access, agentId);
            long run1 = startAndAwait(access, sessionId, "第一轮内容关键字");
            JsonNode detail1 = JSON.readTree(get("/api/v1/sessions/" + sessionId, access).body());
            assertThat(detail1.path("events").toString())
                    .contains("USER_MESSAGE", "ASSISTANT_MESSAGE", "第一轮内容关键字", "回答：管理员：第一轮内容关键字");

            // 会话历史搜索（按消息内容 / 标题）
            HttpResponse<String> search = get("/api/v1/sessions/search?q=" +
                    java.net.URLEncoder.encode("关键字", "UTF-8") + "&page=1&size=20", access);
            assertThat(search.statusCode()).as(search.body()).isEqualTo(200);
            assertThat(search.body()).contains("\"total\":1").contains("\"id\":" + sessionId);

            // 分叉整个会话
            HttpResponse<String> forkResp = postJson("/api/v1/sessions/" + sessionId + "/fork", Map.of(), access);
            assertThat(forkResp.statusCode()).as(forkResp.body()).isEqualTo(200);
            forkId = JSON.readTree(forkResp.body()).get("id").asLong();
            assertThat(forkId).isNotEqualTo(sessionId);
            JsonNode forkDetail = JSON.readTree(get("/api/v1/sessions/" + forkId, access).body());
            assertThat(forkDetail.path("messages").size()).isEqualTo(2);
            assertThat(forkDetail.path("events").size()).isEqualTo(detail1.path("events").size());
            assertThat(forkDetail.path("events").toString()).contains("第一轮内容关键字");

            // 从首个用户事件处分叉：只保留到该事件
            long firstUserEventId = -1;
            for (JsonNode event : detail1.path("events")) {
                if ("USER_MESSAGE".equals(event.path("type").asText())) {
                    firstUserEventId = event.path("id").asLong();
                    break;
                }
            }
            HttpResponse<String> partialFork = postJson("/api/v1/sessions/" + sessionId + "/fork",
                    Map.of("throughEventId", firstUserEventId), access);
            assertThat(partialFork.statusCode()).as(partialFork.body()).isEqualTo(200);
            partialForkId = JSON.readTree(partialFork.body()).get("id").asLong();
            JsonNode partialDetail = JSON.readTree(get("/api/v1/sessions/" + partialForkId, access).body());
            assertThat(partialDetail.path("events").size()).isEqualTo(1);
            assertThat(partialDetail.path("messages").size()).isEqualTo(1);

            // 压缩上下文：生成摘要、重置上下文边界；下一轮原生历史只带摘要与新消息
            HttpResponse<String> compact = postJson("/api/v1/sessions/" + sessionId + "/compact", Map.of(), access);
            assertThat(compact.statusCode()).as(compact.body()).isEqualTo(200);
            JsonNode compacted = JSON.readTree(compact.body());
            assertThat(compacted.path("events").toString())
                    .contains("CONTEXT_BOUNDARY").contains("compact").contains("压缩摘要内容");
            assertThat(compacted.path("messages").toString()).contains("【此前对话摘要】", "压缩摘要内容");
            captured.clear();
            startAndAwait(access, sessionId, "第二轮");
            assertThat(captured).hasSize(1);
            String secondHistory = captured.get(0).messages().toString();
            assertThat(secondHistory).contains("压缩摘要内容", "第二轮").doesNotContain("第一轮内容关键字");

            // 清空上下文：保留历史事件但不再进入原生历史
            HttpResponse<String> reset = postJson("/api/v1/sessions/" + sessionId + "/context/reset",
                    Map.of(), access);
            assertThat(reset.statusCode()).as(reset.body()).isEqualTo(200);
            assertThat(reset.body()).contains("CONTEXT_BOUNDARY").contains("clear");
            captured.clear();
            startAndAwait(access, sessionId, "第三轮");
            assertThat(captured).hasSize(1);
            String thirdHistory = captured.get(0).messages().toString();
            assertThat(thirdHistory).contains("第三轮").doesNotContain("第二轮", "压缩摘要内容");

            // 回退：执行第四轮后回退到第三轮助手消息事件
            long run4 = startAndAwait(access, sessionId, "第四轮");
            assertThat(run4).isPositive();
            JsonNode beforeRewind = JSON.readTree(get("/api/v1/sessions/" + sessionId, access).body());
            long thirdAssistantEventId = -1;
            for (JsonNode event : beforeRewind.path("events")) {
                if ("ASSISTANT_MESSAGE".equals(event.path("type").asText())
                        && event.path("payload").asText().contains("回答：管理员：第三轮")) {
                    thirdAssistantEventId = event.path("id").asLong();
                }
            }
            assertThat(thirdAssistantEventId).isPositive();
            HttpResponse<String> rewind = postJson("/api/v1/sessions/" + sessionId + "/rewind",
                    Map.of("eventId", thirdAssistantEventId), access);
            assertThat(rewind.statusCode()).as(rewind.body()).isEqualTo(200);
            JsonNode rewound = JSON.readTree(rewind.body());
            assertThat(rewound.path("events").toString()).contains("第三轮").doesNotContain("第四轮");
            assertThat(rewound.path("messages").toString()).contains("第三轮").doesNotContain("第四轮");
            captured.clear();
            startAndAwait(access, sessionId, "第五轮");
            assertThat(captured).hasSize(1);
            String fifthHistory = captured.get(0).messages().toString();
            assertThat(fifthHistory).contains("第三轮", "第五轮").doesNotContain("第四轮");
        } finally {
            for (long id : List.of(partialForkId, forkId, sessionId)) {
                if (id > 0) {
                    delete("/api/v1/sessions/" + id, access);
                }
            }
            delete("/api/v1/agent-profiles/" + agentId, access);
        }
    }

    @Test
    @DisplayName("后端重启恢复：遗留 RUNNING 标记为中断并记录通知")
    void recoverInterruptedRuns() throws Exception {
        String access = login();
        long agentId = createAgent(access, "重启恢复 Agent");
        long sessionId = -1;
        try {
            sessionId = createSession(access, agentId);
            long runId = 880000L + (System.nanoTime() % 10000);
            jdbcTemplate.update("""
                    INSERT INTO runs (id, session_id, agent_profile_id, agent_kind, status, started_at)
                    VALUES (?, ?, ?, 'NATIVE', 'RUNNING', NOW(3))
                    """, runId, sessionId, agentId);
            chatService.recoverInterruptedRuns();
            Map<String, Object> row = jdbcTemplate.queryForMap(
                    "SELECT status, error_code, error_message FROM runs WHERE id = ?", runId);
            assertThat(row.get("status")).isEqualTo("FAILED");
            assertThat(row.get("error_code")).isEqualTo("INTERRUPTED");
            JsonNode detail = JSON.readTree(get("/api/v1/sessions/" + sessionId, access).body());
            assertThat(detail.path("events").toString()).contains("interrupted", "服务重启，运行已中断");
            jdbcTemplate.update("DELETE FROM session_events WHERE run_id = ?", runId);
            jdbcTemplate.update("DELETE FROM runs WHERE id = ?", runId);
        } finally {
            if (sessionId > 0) {
                delete("/api/v1/sessions/" + sessionId, access);
            }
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
            JsonNode json = JSON.readTree(response.body());
            status = json.path("status").asText();
            if ("COMPLETED".equals(status) || "FAILED".equals(status) || "CANCELLED".equals(status)) {
                if ("FAILED".equals(status)) {
                    System.out.println("run failed: " + json.path("errorMessage").asText());
                }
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
                Map.of("title", "日志测试会话", "agentProfileId", agentId), access);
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
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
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
