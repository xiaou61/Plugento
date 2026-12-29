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
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;
import java.util.function.Function;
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

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class WorkflowIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;

    @Autowired
    SlotRegistry slotRegistry;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();
    private final List<ModelRequest> mainRequests = Collections.synchronizedList(new ArrayList<>());
    private final Queue<Function<ModelRequest, ModelChunk>> script = new ConcurrentLinkedQueue<>();

    @BeforeEach
    void setup() {
        cleanup();
        mainRequests.clear();
        script.clear();
        slotRegistry.register(SlotType.MODEL_PROVIDER, "test-workflow-stub", ModelProvider.class, new ModelProvider() {
            @Override
            public void stream(ModelRequest request, ModelEndpoint endpoint, Consumer<ModelChunk> onChunk) {
                mainRequests.add(request);
                Function<ModelRequest, ModelChunk> step = script.poll();
                if (step == null) {
                    onChunk.accept(new ModelChunk("默认回答", List.of(), true, 2, 2));
                    return;
                }
                ModelChunk chunk = step.apply(request);
                onChunk.accept(chunk);
                if (!chunk.done()) {
                    onChunk.accept(new ModelChunk("", List.of(), true, 2, 2));
                }
            }
        });
    }

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM workflow_run_steps WHERE run_id IN "
                + "(SELECT id FROM workflow_runs WHERE workspace_id = 1)");
        jdbcTemplate.update("DELETE FROM workflow_runs WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM workflow_definitions WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM workspace_settings WHERE workspace_id = 1 "
                + "AND setting_key = 'features.workflow'");
        // 清理测试创建的 Agent，避免无默认 Agent 时 findDefaultByWorkspace 回退选中它污染后续测试
        jdbcTemplate.update("DELETE FROM agent_profiles WHERE workspace_id = 1 AND ("
                + "name LIKE '工作流% Agent %' OR name LIKE '条件% Agent %' "
                + "OR name LIKE '分支工作流 Agent %')");
    }

    @Test
    @DisplayName("工作流编排：Agent 步骤串行 + 人工审批（通过/拒绝）+ 占位符渲染 + 停用后 404")
    void workflowRunWithApprovalAndAgentSteps() throws Exception {
        String access = login();
        updateSettings(access, Map.of("features.workflow", true));
        long firstAgent = createAgent(access, "工作流分析 Agent");
        long secondAgent = createAgent(access, "工作流汇总 Agent");

        HttpResponse<String> created = send("POST", "/api/v1/admin/workflows", Map.of(
                "name", "测试工作流",
                "description", "先分析再审批后汇总",
                "steps", List.of(
                        Map.of("name", "第一步分析", "type", "agent", "agentProfileId", firstAgent,
                                "prompt", "处理：{{input}}"),
                        Map.of("name", "人工审批", "type", "approval"),
                        Map.of("name", "第二步汇总", "type", "agent", "agentProfileId", secondAgent,
                                "prompt", "基于上一步：{{previous}}"))), access);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        long workflowId = JSON.readTree(created.body()).path("id").asLong();
        assertThat(JSON.readTree(created.body()).path("steps").size()).isEqualTo(3);

        // 1) 通过审批：第一步完成并等待审批，通过后执行第二步并完成
        script.add(req -> new ModelChunk("第一步结果", List.of(), true, 3, 5));
        script.add(req -> new ModelChunk("第二步结果", List.of(), true, 3, 6));
        HttpResponse<String> started = send("POST", "/api/v1/admin/workflows/" + workflowId + "/run",
                Map.of("input", "原始输入"), access);
        assertThat(started.statusCode()).as(started.body()).isEqualTo(200);
        long runId = JSON.readTree(started.body()).path("id").asLong();

        JsonNode waiting = awaitRunStatus(access, runId, "WAITING_APPROVAL");
        assertThat(waiting.path("currentStepIndex").asInt()).isEqualTo(1);
        assertThat(waiting.path("steps").get(0).path("status").asText()).isEqualTo("COMPLETED");
        assertThat(waiting.path("steps").get(0).path("output").asText()).isEqualTo("第一步结果");
        assertThat(waiting.path("steps").get(0).path("sessionId").isNumber()).isTrue();
        assertThat(waiting.path("steps").get(0).path("childRunId").isNumber()).isTrue();
        assertThat(waiting.path("steps").get(1).path("status").asText()).isEqualTo("WAITING_APPROVAL");
        assertThat(lastUserMessage()).contains("处理：原始输入");

        HttpResponse<String> approved = send("POST",
                "/api/v1/admin/workflow-runs/" + runId + "/steps/1/decision", Map.of("approve", true), access);
        assertThat(approved.statusCode()).as(approved.body()).isEqualTo(200);
        JsonNode completed = awaitRunStatus(access, runId, "COMPLETED");
        assertThat(completed.path("steps").get(1).path("status").asText()).isEqualTo("COMPLETED");
        assertThat(completed.path("steps").get(2).path("status").asText()).isEqualTo("COMPLETED");
        assertThat(completed.path("steps").get(2).path("output").asText()).isEqualTo("第二步结果");
        assertThat(lastUserMessage()).contains("基于上一步：第一步结果");
        assertThat(completed.path("finishedAt").isNull()).isFalse();

        // 2) 拒绝审批：工作流失败、审批步骤标记 REJECTED
        script.add(req -> new ModelChunk("第一步结果二", List.of(), true, 3, 5));
        long rejectRun = startRun(access, workflowId, "第二次输入");
        awaitRunStatus(access, rejectRun, "WAITING_APPROVAL");
        HttpResponse<String> rejected = send("POST",
                "/api/v1/admin/workflow-runs/" + rejectRun + "/steps/1/decision", Map.of("approve", false), access);
        assertThat(rejected.statusCode()).as(rejected.body()).isEqualTo(200);
        JsonNode failed = JSON.readTree(rejected.body());
        assertThat(failed.path("status").asText()).isEqualTo("FAILED");
        assertThat(failed.path("steps").get(1).path("status").asText()).isEqualTo("REJECTED");
        assertThat(failed.path("errorMessage").asText()).contains("审批被拒绝");

        // 3) 等待审批时取消运行
        script.add(req -> new ModelChunk("第一步结果三", List.of(), true, 3, 5));
        long cancelRun = startRun(access, workflowId, "第三次输入");
        awaitRunStatus(access, cancelRun, "WAITING_APPROVAL");
        HttpResponse<String> cancelled = send("POST", "/api/v1/admin/workflow-runs/" + cancelRun + "/cancel",
                Map.of(), access);
        assertThat(cancelled.statusCode()).as(cancelled.body()).isEqualTo(200);
        assertThat(JSON.readTree(cancelled.body()).path("status").asText()).isEqualTo("CANCELLED");

        // 4) 参数校验与模块开关
        HttpResponse<String> invalid = send("POST", "/api/v1/admin/workflows",
                Map.of("name", "空步骤", "steps", List.of()), access);
        assertThat(invalid.statusCode()).isEqualTo(400);
        updateSettings(access, Map.of("features.workflow", false));
        assertThat(send("GET", "/api/v1/admin/workflows?page=1&size=10", null, access).statusCode()).isEqualTo(404);
    }


    @Test
    @DisplayName("工作流编排：条件分支按上一步输出跳转，跳过步骤标记 CANCELLED，非法跳转拒绝")
    void workflowConditionBranch() throws Exception {
        String access = login();
        updateSettings(access, Map.of("features.workflow", true));
        long firstAgent = createAgent(access, "条件分析 Agent");
        long summaryAgent = createAgent(access, "条件汇总 Agent");
        HttpResponse<String> created = send("POST", "/api/v1/admin/workflows", Map.of(
                "name", "条件工作流 " + System.nanoTime(),
                "steps", List.of(
                        Map.of("name", "分析", "type", "agent", "agentProfileId", firstAgent, "prompt", "分析：{{input}}"),
                        Map.of("name", "是否汇总", "type", "condition",
                                "condition", "{{previous}} contains 需要汇总", "falseStep", 3),
                        Map.of("name", "汇总", "type", "agent", "agentProfileId", summaryAgent,
                                "prompt", "汇总：{{previous}}"))), access);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        long workflowId = JSON.readTree(created.body()).path("id").asLong();

        // 1) 条件成立：执行第 3 步（汇总），{{previous}} 跳过条件步骤取分析输出
        script.add(req -> new ModelChunk("需要汇总", List.of(), true, 3, 4));
        script.add(req -> new ModelChunk("汇总完成", List.of(), true, 3, 5));
        long trueRun = startRun(access, workflowId, "输入A");
        JsonNode completed = awaitRunStatus(access, trueRun, "COMPLETED");
        assertThat(completed.path("steps").get(1).path("status").asText()).isEqualTo("COMPLETED");
        assertThat(completed.path("steps").get(1).path("output").asText()).contains("条件成立").contains("步骤 3");
        assertThat(completed.path("steps").get(2).path("status").asText()).isEqualTo("COMPLETED");
        assertThat(completed.path("steps").get(2).path("output").asText()).isEqualTo("汇总完成");
        assertThat(lastUserMessage()).contains("汇总：需要汇总");

        // 2) 条件不成立：跳到结束（步骤数 3），汇总步骤被跳过并标记 CANCELLED
        script.add(req -> new ModelChunk("无需汇总", List.of(), true, 3, 4));
        int requestsBefore = mainRequests.size();
        long falseRun = startRun(access, workflowId, "输入B");
        JsonNode skipped = awaitRunStatus(access, falseRun, "COMPLETED");
        assertThat(skipped.path("steps").get(1).path("output").asText()).contains("条件不成立").contains("结束");
        assertThat(skipped.path("steps").get(2).path("status").asText()).isEqualTo("CANCELLED");
        assertThat(skipped.path("steps").get(2).path("errorMessage").asText()).contains("跳过");
        assertThat(mainRequests.size()).isEqualTo(requestsBefore + 1);

        // 3) 非法条件与向后跳转被拒绝
        HttpResponse<String> invalidCondition = send("POST", "/api/v1/admin/workflows", Map.of(
                "name", "非法条件", "steps", List.of(
                        Map.of("name", "判断", "type", "condition", "condition", "bad expression"))),
                access);
        assertThat(invalidCondition.statusCode()).isEqualTo(400);
        HttpResponse<String> backward = send("POST", "/api/v1/admin/workflows", Map.of(
                "name", "向后跳转", "steps", List.of(
                        Map.of("name", "判断", "type", "condition", "condition", "{{input}} contains x", "trueStep", 0),
                        Map.of("name", "结束", "type", "approval"))), access);
        assertThat(backward.statusCode()).isEqualTo(400);
    }

    @Test
    @DisplayName("工作流关联主线会话：每个 Agent 步骤自动从主线创建分支并在分支内执行（ADR-0055）")
    void workflowAutoCreatesBranchesFromSourceSession() throws Exception {
        String access = login();
        updateSettings(access, Map.of("features.workflow", true));
        long agentId = createAgent(access, "分支工作流 Agent");
        HttpResponse<String> sessionResp = send("POST", "/api/v1/sessions",
                Map.of("title", "工作流主线 " + System.nanoTime(), "agentProfileId", agentId), access);
        assertThat(sessionResp.statusCode()).as(sessionResp.body()).isEqualTo(200);
        long sourceId = JSON.readTree(sessionResp.body()).path("id").asLong();
        HttpResponse<String> created = send("POST", "/api/v1/admin/workflows", Map.of(
                "name", "分支工作流 " + System.nanoTime(),
                "steps", List.of(Map.of("name", "分支步骤", "type", "agent", "agentProfileId", agentId,
                        "prompt", "处理：{{input}}"))), access);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        long workflowId = JSON.readTree(created.body()).path("id").asLong();

        script.add(req -> new ModelChunk("分支结果", List.of(), true, 3, 5));
        HttpResponse<String> started = send("POST", "/api/v1/admin/workflows/" + workflowId + "/run",
                Map.of("input", "分支输入", "sourceSessionId", sourceId), access);
        assertThat(started.statusCode()).as(started.body()).isEqualTo(200);
        JsonNode startView = JSON.readTree(started.body());
        assertThat(startView.path("sourceSessionId").asLong()).isEqualTo(sourceId);
        JsonNode completed = awaitRunStatus(access, startView.path("id").asLong(), "COMPLETED");
        long branchId = completed.path("steps").get(0).path("sessionId").asLong();
        assertThat(branchId).isNotEqualTo(sourceId);
        HttpResponse<String> branchResp = send("GET", "/api/v1/sessions/" + branchId, null, access);
        assertThat(branchResp.statusCode()).as(branchResp.body()).isEqualTo(200);
        JsonNode branch = JSON.readTree(branchResp.body());
        assertThat(branch.path("session").path("parentSessionId").asLong()).isEqualTo(sourceId);
        assertThat(branch.path("session").path("branchStatus").asText()).isEqualTo("ACTIVE");
        assertThat(branch.path("messages").toString()).contains("分支输入");
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM messages WHERE session_id = ?", Integer.class,
                sourceId)).isZero();
        send("DELETE", "/api/v1/sessions/" + branchId, null, access);
        send("DELETE", "/api/v1/sessions/" + sourceId, null, access);
    }

    private long startRun(String access, long workflowId, String input) throws Exception {
        HttpResponse<String> started = send("POST", "/api/v1/admin/workflows/" + workflowId + "/run",
                Map.of("input", input), access);
        assertThat(started.statusCode()).as(started.body()).isEqualTo(200);
        return JSON.readTree(started.body()).path("id").asLong();
    }

    private JsonNode awaitRunStatus(String access, long runId, String expected) throws Exception {
        long deadline = System.currentTimeMillis() + 20_000;
        JsonNode last = null;
        while (System.currentTimeMillis() < deadline) {
            HttpResponse<String> response = send("GET", "/api/v1/admin/workflow-runs/" + runId, null, access);
            assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
            last = JSON.readTree(response.body());
            if (expected.equals(last.path("status").asText())) {
                return last;
            }
            if ("FAILED".equals(last.path("status").asText()) && !"FAILED".equals(expected)) {
                throw new AssertionError("workflow run failed: " + last.path("errorMessage").asText());
            }
            Thread.sleep(150);
        }
        throw new AssertionError("等待状态 " + expected + " 超时，当前：" + (last == null ? "无" : last.toString()));
    }

    private String lastUserMessage() {
        assertThat(mainRequests).isNotEmpty();
        ModelRequest request = mainRequests.get(mainRequests.size() - 1);
        List<ChatMessage> messages = request.messages();
        for (int i = messages.size() - 1; i >= 0; i--) {
            if ("user".equals(messages.get(i).role())) {
                return messages.get(i).content() == null ? "" : messages.get(i).content();
            }
        }
        return "";
    }

    private void updateSettings(String access, Map<String, Object> values) throws Exception {
        HttpResponse<String> response = send("PUT", "/api/v1/admin/settings", Map.of("values", values), access);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    }

    private long createAgent(String access, String name) throws Exception {
        HttpResponse<String> created = send("POST", "/api/v1/agent-profiles",
                Map.of("name", name + " " + System.nanoTime(), "category", "测试", "systemPrompt", "你是测试 Agent"),
                access);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).get("id").asLong();
    }

    private String login() throws Exception {
        HttpResponse<String> login = send("POST", "/api/v1/auth/login",
                Map.of("username", "admin", "password", "plugento-dev"), null);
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
