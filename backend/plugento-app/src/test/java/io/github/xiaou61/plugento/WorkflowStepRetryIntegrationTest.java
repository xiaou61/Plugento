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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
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

/** 工作流 2.0 第一步（ADR-0075）：Agent 步骤级超时 timeoutSeconds 与失败重试 maxRetries。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class WorkflowStepRetryIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;

    @Autowired
    SlotRegistry slotRegistry;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final Queue<Scripted> script = new ConcurrentLinkedQueue<>();
    private final AtomicInteger modelCalls = new AtomicInteger();
    private String adminToken;

    private record Scripted(String kind, String text, long sleepMs) {}

    @BeforeEach
    void setup() {
        cleanup();
        script.clear();
        modelCalls.set(0);
        adminToken = null;
        slotRegistry.register(SlotType.MODEL_PROVIDER, "test-workflow-retry-stub", ModelProvider.class,
                new ModelProvider() {
                    @Override
                    public void stream(ModelRequest request, ModelEndpoint endpoint,
                            Consumer<ModelChunk> onChunk) {
                        modelCalls.incrementAndGet();
                        Scripted next = script.poll();
                        if (next == null) {
                            onChunk.accept(new ModelChunk("默认回答", List.of(), true, 2, 2));
                            return;
                        }
                        if ("fail".equals(next.kind())) {
                            throw new IllegalStateException("模型失败");
                        }
                        if ("sleep".equals(next.kind())) {
                            try {
                                Thread.sleep(next.sleepMs());
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                        }
                        onChunk.accept(new ModelChunk(next.text(), List.of(), true, 2, 2));
                    }
                });
    }

    @AfterEach
    void cleanup() {
        if (adminToken != null) {
            for (Long sessionId : jdbcTemplate.queryForList(
                    "SELECT id FROM sessions WHERE workspace_id = 1 AND title LIKE '工作流「重试测试%'", Long.class)) {
                try {
                    send("DELETE", "/api/v1/sessions/" + sessionId, null, adminToken);
                } catch (Exception ignored) {
                    // 清理失败不影响断言
                }
            }
        }
        jdbcTemplate.update("DELETE FROM workflow_run_steps WHERE run_id IN "
                + "(SELECT id FROM workflow_runs WHERE workspace_id = 1)");
        jdbcTemplate.update("DELETE FROM workflow_runs WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM workflow_definitions WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM workspace_settings WHERE workspace_id = 1 "
                + "AND setting_key = 'features.workflow'");
        jdbcTemplate.update("DELETE FROM agent_profiles WHERE workspace_id = 1 AND name LIKE '重试% Agent %'");
    }

    @Test
    @DisplayName("Agent 步骤重试与超时：失败重试成功、重试耗尽带次数、默认不重试、步骤级超时取消子运行")
    void stepRetryAndTimeout() throws Exception {
        adminToken = login("admin", "plugento-dev");
        String admin = adminToken;
        updateSettings(admin, Map.of("features.workflow", true));
        long agentId = createAgent(admin, "重试测试 Agent");

        // 1) 校验与视图：timeoutSeconds 1~7200、maxRetries 0~5
        assertThat(createWorkflow(admin, "重试测试校验",
                List.of(agentStep("分析", agentId, null, null, 0)), false).statusCode()).isEqualTo(400);
        assertThat(createWorkflow(admin, "重试测试校验",
                List.of(agentStep("分析", agentId, null, null, 7201)), false).statusCode()).isEqualTo(400);
        assertThat(createWorkflow(admin, "重试测试校验",
                List.of(agentStep("分析", agentId, 60, -1, null)), false).statusCode()).isEqualTo(400);
        assertThat(createWorkflow(admin, "重试测试校验",
                List.of(agentStep("分析", agentId, 60, 6, null)), false).statusCode()).isEqualTo(400);

        // 2) 失败一次后重试成功：两次子运行（1 FAILED + 1 COMPLETED），步骤输出取成功结果
        String okName = "重试测试成功 " + System.nanoTime();
        long wfOk = workflowId(admin, okName, List.of(agentStep("分析", agentId, 60, 1, null)));
        JsonNode view = JSON.readTree(send("GET", "/api/v1/admin/workflows/" + wfOk, null, admin).body());
        assertThat(view.path("steps").get(0).path("timeoutSeconds").asInt()).isEqualTo(60);
        assertThat(view.path("steps").get(0).path("maxRetries").asInt()).isEqualTo(1);
        script.add(new Scripted("fail", "", 0));
        script.add(new Scripted("ok", "重试成功结果", 0));
        long runOk = startRun(admin, wfOk, "原始输入");
        JsonNode doneOk = awaitRunStatus(admin, runOk, "COMPLETED");
        JsonNode stepOk = doneOk.path("steps").get(0);
        assertThat(stepOk.path("status").asText()).isEqualTo("COMPLETED");
        assertThat(stepOk.path("output").asText()).contains("重试成功结果");
        assertThat(stepOk.path("errorMessage").isNull()).isTrue();
        assertThat(stepOk.path("timeoutSeconds").asInt()).isEqualTo(60);
        assertThat(stepOk.path("maxRetries").asInt()).isEqualTo(1);
        assertThat(modelCalls.get()).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sessions WHERE workspace_id = 1 AND title LIKE ?", Long.class,
                "工作流「" + okName + "%")).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM runs r JOIN sessions s ON r.session_id = s.id "
                        + "WHERE s.workspace_id = 1 AND s.title LIKE ? AND r.status = 'FAILED'", Long.class,
                "工作流「" + okName + "%")).isEqualTo(1);

        // 3) 重试耗尽：两次都失败 → FAILED，信息以「重试 1 次后仍失败：」开头
        modelCalls.set(0);
        String failName = "重试测试失败 " + System.nanoTime();
        long wfFail = workflowId(admin, failName, List.of(agentStep("分析", agentId, 60, 1, null)));
        script.add(new Scripted("fail", "", 0));
        script.add(new Scripted("fail", "", 0));
        long runFail = startRun(admin, wfFail, "原始输入");
        JsonNode failed = awaitRunStatus(admin, runFail, "FAILED");
        assertThat(failed.path("errorMessage").asText()).startsWith("重试 1 次后仍失败：");
        assertThat(failed.path("steps").get(0).path("status").asText()).isEqualTo("FAILED");
        assertThat(failed.path("steps").get(0).path("errorMessage").asText()).startsWith("重试 1 次后仍失败：");
        assertThat(modelCalls.get()).isEqualTo(2);

        // 4) 默认不重试：失败一次即 FAILED，不带重试前缀
        modelCalls.set(0);
        long wfDefault = workflowId(admin, "重试测试默认 " + System.nanoTime(),
                List.of(agentStep("分析", agentId, null, null, null)));
        script.add(new Scripted("fail", "", 0));
        long runDefault = startRun(admin, wfDefault, "原始输入");
        JsonNode defaultFailed = awaitRunStatus(admin, runDefault, "FAILED");
        assertThat(defaultFailed.path("errorMessage").asText()).doesNotStartWith("重试");
        assertThat(modelCalls.get()).isEqualTo(1);

        // 5) 步骤级超时：timeoutSeconds=1 且模型响应慢 → 子运行超时取消、步骤与运行 FAILED
        long wfTimeout = workflowId(admin, "重试测试超时 " + System.nanoTime(),
                List.of(agentStep("分析", agentId, 1, null, null)));
        script.add(new Scripted("sleep", "超时后才返回", 1800));
        long runTimeout = startRun(admin, wfTimeout, "原始输入");
        JsonNode timedOut = awaitRunStatus(admin, runTimeout, "FAILED");
        assertThat(timedOut.path("errorMessage").asText()).contains("子运行超时（1 秒）");
        assertThat(timedOut.path("steps").get(0).path("status").asText()).isEqualTo("FAILED");
        long childRunId = timedOut.path("steps").get(0).path("childRunId").asLong();
        assertThat(childRunId).isGreaterThan(0);
        long deadline = System.currentTimeMillis() + 5000;
        String childStatus = "";
        while (System.currentTimeMillis() < deadline) {
            childStatus = jdbcTemplate.queryForObject("SELECT status FROM runs WHERE id = ?", String.class,
                    childRunId);
            if ("CANCELLED".equals(childStatus)) {
                break;
            }
            Thread.sleep(100);
        }
        assertThat(childStatus).isEqualTo("CANCELLED");
    }

    private Map<String, Object> agentStep(String name, long agentId, Integer timeoutSeconds, Integer maxRetries,
            Integer invalidTimeout) {
        Integer timeout = invalidTimeout != null ? invalidTimeout : timeoutSeconds;
        Map<String, Object> step = new LinkedHashMap<>();
        step.put("name", name);
        step.put("type", "agent");
        step.put("agentProfileId", agentId);
        step.put("prompt", "处理：{{input}}");
        if (timeout != null) {
            step.put("timeoutSeconds", timeout);
        }
        if (maxRetries != null) {
            step.put("maxRetries", maxRetries);
        }
        return step;
    }

    private HttpResponse<String> createWorkflow(String admin, String name, List<Map<String, Object>> steps,
            boolean expectOk) throws Exception {
        HttpResponse<String> created = send("POST", "/api/v1/admin/workflows",
                Map.of("name", name + " " + System.nanoTime(), "steps", steps), admin);
        if (expectOk) {
            assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        }
        return created;
    }

    private long workflowId(String admin, String name, List<Map<String, Object>> steps) throws Exception {
        HttpResponse<String> created = createWorkflow(admin, name, steps, true);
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
            String status = last.path("status").asText();
            if (expected.equals(status)) {
                return last;
            }
            if ("FAILED".equals(status) && !"FAILED".equals(expected)) {
                throw new AssertionError("workflow run failed: " + last.path("errorMessage").asText());
            }
            Thread.sleep(150);
        }
        throw new AssertionError("等待状态 " + expected + " 超时，当前：" + (last == null ? "无" : last.toString()));
    }

    private void updateSettings(String admin, Map<String, Object> values) throws Exception {
        HttpResponse<String> response = send("PUT", "/api/v1/admin/settings", Map.of("values", values), admin);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    }

    private long createAgent(String admin, String name) throws Exception {
        HttpResponse<String> created = send("POST", "/api/v1/agent-profiles",
                Map.of("name", name + " " + System.nanoTime(), "category", "测试", "systemPrompt", "你是测试 Agent"),
                admin);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).get("id").asLong();
    }

    private String login(String username, String password) throws Exception {
        HttpResponse<String> login = send("POST", "/api/v1/auth/login",
                Map.of("username", username, "password", password), null);
        assertThat(login.statusCode()).isEqualTo(200);
        return login.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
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
}
