package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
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

/** 容量与背压（ADR-0098）：单工作区并发上限与排队上限拒绝（429）、容量状态接口。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class CapacityIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;

    @Autowired
    SlotRegistry slotRegistry;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final CountDownLatch release = new CountDownLatch(1);
    private final CountDownLatch providerEntered = new CountDownLatch(1);

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM workspace_settings WHERE workspace_id = 1 AND setting_key LIKE 'capacity.%'");
        slotRegistry.register(SlotType.MODEL_PROVIDER, "capacity-test-stub", ModelProvider.class,
                new ModelProvider() {
                    @Override
                    public void stream(ModelRequest request, ModelEndpoint endpoint, Consumer<ModelChunk> onChunk) {
                        providerEntered.countDown();
                        try {
                            release.await(8, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                        onChunk.accept(new ModelChunk("capacity-ok", List.of(), true, 10, 5));
                    }
                });
    }

    @AfterEach
    void cleanup() {
        release.countDown();
        jdbcTemplate.update("DELETE FROM workspace_settings WHERE workspace_id = 1 AND setting_key LIKE 'capacity.%'");
    }

    @Test
    @DisplayName("开启背压：活跃上限拒绝新会话 Run，排队上限拒绝同会话再次入队，状态接口展示饱和与拒绝计数")
    void backpressureRejectsOverLimit() throws Exception {
        String admin = login();
        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("capacity.backpressureEnabled", true);
        settings.put("capacity.maxActiveRunsPerWorkspace", 1);
        settings.put("capacity.maxQueuedRunsPerWorkspace", 1);
        HttpResponse<String> saved = send("PUT", "/api/v1/admin/settings", Map.of("values", settings), admin);
        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);

        long profileId = createLlmProfile(admin);
        long agentId = createAgent(admin, profileId);
        long sessionA = createSession(admin, agentId, "容量测试 A");
        long sessionB = createSession(admin, agentId, "容量测试 B");
        try {
            HttpResponse<String> first = send("POST", "/api/v1/sessions/" + sessionA + "/runs",
                    Map.of("content", "first"), admin);
            assertThat(first.statusCode()).as(first.body()).isEqualTo(200);
            assertThat(providerEntered.await(5, TimeUnit.SECONDS)).isTrue();

            // 活跃已达上限：另一个会话的新 Run 被 429 拒绝
            HttpResponse<String> rejected = send("POST", "/api/v1/sessions/" + sessionB + "/runs",
                    Map.of("content", "second"), admin);
            assertThat(rejected.statusCode()).as(rejected.body()).isEqualTo(429);
            assertThat(rejected.body()).contains("并发运行数已达上限（1）");

            // 同一会话排队入队：第一条排队成功，第二条超过排队上限被 429 拒绝
            HttpResponse<String> queued = send("POST", "/api/v1/sessions/" + sessionA + "/runs",
                    Map.of("content", "queued-1"), admin);
            assertThat(queued.statusCode()).as(queued.body()).isEqualTo(200);
            assertThat(JSON.readTree(queued.body()).path("status").asText()).isEqualTo("QUEUED");
            HttpResponse<String> queueFull = send("POST", "/api/v1/sessions/" + sessionA + "/runs",
                    Map.of("content", "queued-2"), admin);
            assertThat(queueFull.statusCode()).as(queueFull.body()).isEqualTo(429);
            assertThat(queueFull.body()).contains("排队任务已达上限（1）");

            JsonNode status = JSON.readTree(send("GET", "/api/v1/admin/capacity/status", null, admin).body());
            assertThat(status.path("backpressureEnabled").asBoolean()).isTrue();
            assertThat(status.path("maxActiveRunsPerWorkspace").asInt()).isEqualTo(1);
            assertThat(status.path("maxQueuedRunsPerWorkspace").asInt()).isEqualTo(1);
            assertThat(status.path("activeRuns").asLong()).isEqualTo(1);
            assertThat(status.path("queuedRuns").asLong()).isEqualTo(1);
            assertThat(status.path("saturated").asBoolean()).isTrue();
            assertThat(status.path("queueSaturated").asBoolean()).isTrue();
            assertThat(status.path("rejectedActive").asLong()).isEqualTo(1);
            assertThat(status.path("rejectedQueued").asLong()).isEqualTo(1);

            release.countDown();
            long deadline = System.currentTimeMillis() + 20_000;
            JsonNode drained = null;
            while (System.currentTimeMillis() < deadline) {
                drained = JSON.readTree(send("GET", "/api/v1/admin/capacity/status", null, admin).body());
                if (drained.path("activeRuns").asLong() == 0 && drained.path("queuedRuns").asLong() == 0) {
                    break;
                }
                Thread.sleep(200);
            }
            assertThat(drained).isNotNull();
            assertThat(drained.path("activeRuns").asLong()).isZero();
            assertThat(drained.path("queuedRuns").asLong()).isZero();
            assertThat(drained.path("saturated").asBoolean()).isFalse();
        } finally {
            send("DELETE", "/api/v1/sessions/" + sessionA, null, admin);
            send("DELETE", "/api/v1/sessions/" + sessionB, null, admin);
            send("DELETE", "/api/v1/agent-profiles/" + agentId, null, admin);
            send("DELETE", "/api/v1/llm-profiles/" + profileId, null, admin);
        }
    }

    private long createLlmProfile(String admin) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "容量测试模型 " + System.nanoTime());
        body.put("providerKind", "openai");
        body.put("baseUrl", "http://stub.invalid/v1");
        body.put("model", "capacity-model-" + System.nanoTime());
        body.put("contextWindow", 128000);
        body.put("apiKey", "test-key");
        HttpResponse<String> resp = send("POST", "/api/v1/llm-profiles", body, admin);
        assertThat(resp.statusCode()).as(resp.body()).isEqualTo(200);
        return JSON.readTree(resp.body()).path("id").asLong();
    }

    private long createAgent(String admin, long profileId) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "容量测试 Agent " + System.nanoTime());
        body.put("category", "测试");
        body.put("icon", "🚦");
        body.put("systemPrompt", "你是容量测试 Agent");
        body.put("modelProfileId", profileId);
        HttpResponse<String> created = send("POST", "/api/v1/agent-profiles", body, admin);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).path("id").asLong();
    }

    private long createSession(String admin, long agentId, String title) throws Exception {
        HttpResponse<String> created = send("POST", "/api/v1/sessions",
                Map.of("title", title + " " + System.nanoTime(), "agentProfileId", agentId), admin);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).path("id").asLong();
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
