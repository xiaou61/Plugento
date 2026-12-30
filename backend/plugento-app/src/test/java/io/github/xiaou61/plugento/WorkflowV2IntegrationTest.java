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

/** 工作流 2.0（ADR-0084）：并行步骤、子流程步骤与内置工作流模板。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class WorkflowV2IntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;

    @Autowired
    SlotRegistry slotRegistry;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final List<ModelRequest> mainRequests = Collections.synchronizedList(new ArrayList<>());

    @BeforeEach
    void setup() {
        cleanup();
        mainRequests.clear();
        slotRegistry.register(SlotType.MODEL_PROVIDER, "test-workflow-v2-stub", ModelProvider.class,
                new ModelProvider() {
                    @Override
                    public void stream(ModelRequest request, ModelEndpoint endpoint, Consumer<ModelChunk> onChunk) {
                        mainRequests.add(request);
                        String prompt = lastUserContent(request);
                        if (prompt.contains("失败任务")) {
                            throw new IllegalStateException("模型执行失败");
                        }
                        String answer;
                        if (prompt.contains("甲任务")) {
                            answer = "结果甲";
                        } else if (prompt.contains("乙任务")) {
                            answer = "结果乙";
                        } else if (prompt.contains("子流程执行")) {
                            answer = "子流程结果";
                        } else if (prompt.contains("汇总")) {
                            answer = "汇总完成";
                        } else {
                            answer = "默认回答";
                        }
                        onChunk.accept(new ModelChunk(answer, List.of(), true, 3, 4));
                    }
                });
    }

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM workflow_run_steps WHERE run_id IN "
                + "(SELECT id FROM workflow_runs WHERE workspace_id = 1)");
        jdbcTemplate.update("DELETE FROM workflow_runs WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM workflow_definition_versions WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM workflow_definitions WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM workspace_settings WHERE workspace_id = 1 "
                + "AND setting_key = 'features.workflow'");
        jdbcTemplate.update("DELETE FROM agent_profiles WHERE workspace_id = 1 AND name LIKE 'V2 % Agent %'");
    }

    @Test
    @DisplayName("并行步骤：虚拟线程并发执行子步骤，聚合输出供后续 {{previous}} 使用，视图暴露子步骤结果")
    void parallelStepAggregatesOutputs() throws Exception {
        String access = login();
        updateSettings(access, Map.of("features.workflow", true));
        long agentA = createAgent(access, "V2 甲 Agent");
        long agentB = createAgent(access, "V2 乙 Agent");
        Map<String, Object> parallel = new LinkedHashMap<>();
        parallel.put("name", "并行调研");
        parallel.put("type", "parallel");
        parallel.put("onError", "fail");
        parallel.put("subSteps", List.of(
                Map.of("name", "甲", "agentProfileId", agentA, "prompt", "甲任务：{{input}}"),
                Map.of("name", "乙", "agentProfileId", agentB, "prompt", "乙任务：{{input}}")));
        long workflowId = workflowId(access, "并行工作流", List.of(parallel,
                Map.of("name", "汇总", "type", "agent", "agentProfileId", agentA, "prompt", "汇总：{{previous}}")));

        // dry-run 渲染各子步骤提示词
        HttpResponse<String> dry = send("POST", "/api/v1/admin/workflows/" + workflowId + "/dry-run",
                Map.of("input", "主题X"), access);
        assertThat(dry.statusCode()).as(dry.body()).isEqualTo(200);
        JsonNode dryStep = JSON.readTree(dry.body()).path("steps").get(0);
        assertThat(dryStep.path("type").asText()).isEqualTo("parallel");
        assertThat(dryStep.path("renderedPrompt").asText()).contains("[甲]").contains("甲任务：主题X")
                .contains("[乙]").contains("乙任务：主题X");

        long runId = startRun(access, workflowId, "主题X");
        JsonNode completed = awaitRunStatus(access, runId, "COMPLETED");
        JsonNode step0 = completed.path("steps").get(0);
        assertThat(step0.path("status").asText()).isEqualTo("COMPLETED");
        assertThat(step0.path("output").asText()).contains("[甲] 结果甲").contains("[乙] 结果乙");
        assertThat(step0.path("subSteps").size()).isEqualTo(2);
        for (JsonNode sub : step0.path("subSteps")) {
            assertThat(sub.path("status").asText()).isEqualTo("COMPLETED");
            assertThat(sub.path("output").asText()).isNotBlank();
            assertThat(sub.path("sessionId").isNumber()).isTrue();
            assertThat(sub.path("childRunId").isNumber()).isTrue();
        }
        assertThat(step0.path("subSteps").get(0).path("name").asText()).isEqualTo("甲");
        assertThat(step0.path("subSteps").get(0).path("output").asText()).isEqualTo("结果甲");
        assertThat(step0.path("subSteps").get(1).path("output").asText()).isEqualTo("结果乙");
        assertThat(completed.path("steps").get(1).path("status").asText()).isEqualTo("COMPLETED");
        // 后续步骤的 {{previous}} 使用并行聚合输出
        assertThat(lastUserContent(mainRequests.get(mainRequests.size() - 1)))
                .contains("汇总：[甲] 结果甲").contains("[乙] 结果乙");
    }

    @Test
    @DisplayName("并行步骤失败策略：fail 任一失败则步骤/运行失败；continue 标注失败项且步骤 COMPLETED")
    void parallelStepFailureStrategies() throws Exception {
        String access = login();
        updateSettings(access, Map.of("features.workflow", true));
        long agent = createAgent(access, "V2 失败策略 Agent");
        List<Map<String, Object>> subSteps = List.of(
                Map.of("name", "甲", "agentProfileId", agent, "prompt", "甲任务：{{input}}"),
                Map.of("name", "坏步骤", "agentProfileId", agent, "prompt", "失败任务：{{input}}"));

        Map<String, Object> failStep = new LinkedHashMap<>();
        failStep.put("name", "并行失败");
        failStep.put("type", "parallel");
        failStep.put("onError", "fail");
        failStep.put("subSteps", subSteps);
        long failWorkflow = workflowId(access, "并行 fail 工作流", List.of(failStep));
        long failRun = startRun(access, failWorkflow, "输入F");
        JsonNode failed = awaitRunStatus(access, failRun, "FAILED");
        assertThat(failed.path("errorMessage").asText()).contains("并行步骤失败").contains("坏步骤");
        assertThat(failed.path("steps").get(0).path("status").asText()).isEqualTo("FAILED");
        assertThat(failed.path("steps").get(0).path("subSteps").get(1).path("status").asText()).isEqualTo("FAILED");
        assertThat(failed.path("steps").get(0).path("subSteps").get(1).path("errorMessage").asText()).isNotBlank();

        Map<String, Object> continueStep = new LinkedHashMap<>();
        continueStep.put("name", "并行继续");
        continueStep.put("type", "parallel");
        continueStep.put("onError", "continue");
        continueStep.put("subSteps", subSteps);
        long continueWorkflow = workflowId(access, "并行 continue 工作流", List.of(continueStep));
        long continueRun = startRun(access, continueWorkflow, "输入C");
        JsonNode continued = awaitRunStatus(access, continueRun, "COMPLETED");
        JsonNode step = continued.path("steps").get(0);
        assertThat(step.path("status").asText()).isEqualTo("COMPLETED");
        assertThat(step.path("output").asText()).contains("[甲] 结果甲").contains("[坏步骤] 失败：");
        assertThat(step.path("errorMessage").asText()).contains("部分子步骤失败");
        assertThat(step.path("subSteps").get(0).path("status").asText()).isEqualTo("COMPLETED");
        assertThat(step.path("subSteps").get(1).path("status").asText()).isEqualTo("FAILED");
    }

    @Test
    @DisplayName("子流程步骤：以父运行触发者创建子运行并记录 parentRunId，子流程输出作为步骤输出；自引用/环/不存在 400")
    void subflowStepRunsChildWorkflow() throws Exception {
        String access = login();
        updateSettings(access, Map.of("features.workflow", true));
        long agent = createAgent(access, "V2 子流程 Agent");
        long childWorkflow = workflowId(access, "子工作流",
                List.of(Map.of("name", "子步骤", "type", "agent", "agentProfileId", agent,
                        "prompt", "子流程执行：{{input}}")));
        Map<String, Object> subflowStep = new LinkedHashMap<>();
        subflowStep.put("name", "调用子流程");
        subflowStep.put("type", "subflow");
        subflowStep.put("subWorkflowId", childWorkflow);
        subflowStep.put("inputTemplate", "子流程输入：{{input}}");
        long parentWorkflow = workflowId(access, "父工作流", List.of(subflowStep));

        long parentRunId = startRun(access, parentWorkflow, "父输入");
        JsonNode completed = awaitRunStatus(access, parentRunId, "COMPLETED");
        JsonNode step = completed.path("steps").get(0);
        assertThat(step.path("status").asText()).isEqualTo("COMPLETED");
        assertThat(step.path("output").asText()).isEqualTo("子流程结果");
        assertThat(step.path("subWorkflowId").asLong()).isEqualTo(childWorkflow);
        assertThat(step.path("inputTemplate").asText()).isEqualTo("子流程输入：{{input}}");
        long childRunId = step.path("childRunId").asLong();
        assertThat(childRunId).isPositive();
        HttpResponse<String> childResp = send("GET", "/api/v1/admin/workflow-runs/" + childRunId, null, access);
        assertThat(childResp.statusCode()).as(childResp.body()).isEqualTo(200);
        JsonNode childRun = JSON.readTree(childResp.body());
        assertThat(childRun.path("status").asText()).isEqualTo("COMPLETED");
        assertThat(childRun.path("parentRunId").asLong()).isEqualTo(parentRunId);
        assertThat(childRun.path("input").asText()).contains("子流程输入：父输入");
        Long storedParent = jdbcTemplate.queryForObject(
                "SELECT parent_run_id FROM workflow_runs WHERE id = ?", Long.class, childRunId);
        assertThat(storedParent).isEqualTo(parentRunId);
        assertThat(lastUserContent(mainRequests.get(mainRequests.size() - 1))).contains("子流程执行：子流程输入：父输入");

        // 自引用 400
        Map<String, Object> selfStep = new LinkedHashMap<>();
        selfStep.put("name", "自引用");
        selfStep.put("type", "subflow");
        selfStep.put("subWorkflowId", parentWorkflow);
        HttpResponse<String> selfRef = send("PUT", "/api/v1/admin/workflows/" + parentWorkflow,
                Map.of("name", "父工作流自引用", "steps", List.of(selfStep)), access);
        assertThat(selfRef.statusCode()).as(selfRef.body()).isEqualTo(400);

        // 环 A -> B -> A 400
        long workflowA = workflowId(access, "环工作流A",
                List.of(Map.of("name", "A 步骤", "type", "agent", "agentProfileId", agent, "prompt", "{{input}}")));
        Map<String, Object> refA = new LinkedHashMap<>();
        refA.put("name", "引用 A");
        refA.put("type", "subflow");
        refA.put("subWorkflowId", workflowA);
        long workflowB = workflowId(access, "环工作流B", List.of(refA));
        Map<String, Object> refB = new LinkedHashMap<>();
        refB.put("name", "引用 B");
        refB.put("type", "subflow");
        refB.put("subWorkflowId", workflowB);
        HttpResponse<String> cycle = send("PUT", "/api/v1/admin/workflows/" + workflowA,
                Map.of("name", "环工作流A", "steps", List.of(refB)), access);
        assertThat(cycle.statusCode()).as(cycle.body()).isEqualTo(400);

        // 不存在的子流程工作流 400
        Map<String, Object> missing = new LinkedHashMap<>();
        missing.put("name", "缺失子流程");
        missing.put("type", "subflow");
        missing.put("subWorkflowId", 999999L);
        HttpResponse<String> notFound = send("POST", "/api/v1/admin/workflows",
                Map.of("name", "不存在子流程工作流", "steps", List.of(missing)), access);
        assertThat(notFound.statusCode()).as(notFound.body()).isEqualTo(400);

        // 并行/子流程步骤校验：子步骤数量与失败策略
        Map<String, Object> emptyParallel = new LinkedHashMap<>();
        emptyParallel.put("name", "空并行");
        emptyParallel.put("type", "parallel");
        emptyParallel.put("subSteps", List.of());
        assertThat(send("POST", "/api/v1/admin/workflows",
                Map.of("name", "空并行工作流", "steps", List.of(emptyParallel)), access).statusCode()).isEqualTo(400);
        Map<String, Object> badOnError = new LinkedHashMap<>();
        badOnError.put("name", "非法策略");
        badOnError.put("type", "parallel");
        badOnError.put("onError", "ignore");
        badOnError.put("subSteps", List.of(Map.of("name", "甲", "agentProfileId", agent, "prompt", "甲任务")));
        assertThat(send("POST", "/api/v1/admin/workflows",
                Map.of("name", "非法策略工作流", "steps", List.of(badOnError)), access).statusCode()).isEqualTo(400);
    }

    @Test
    @DisplayName("内置工作流模板：登录成员 GET /api/v1/workflow-templates 返回并行调研/审批后发布/子流程示例；版本与 dry-run 可用")
    void templatesAndExistingEndpoints() throws Exception {
        String access = login();
        updateSettings(access, Map.of("features.workflow", true));
        HttpResponse<String> resp = send("GET", "/api/v1/workflow-templates", null, access);
        assertThat(resp.statusCode()).as(resp.body()).isEqualTo(200);
        JsonNode templates = JSON.readTree(resp.body());
        assertThat(templates.isArray()).isTrue();
        assertThat(templates.size()).isGreaterThanOrEqualTo(3);
        List<String> keys = new ArrayList<>();
        for (JsonNode template : templates) {
            keys.add(template.path("key").asText());
            assertThat(template.path("name").asText()).isNotBlank();
            assertThat(template.path("description").asText()).isNotBlank();
            assertThat(template.path("steps").size()).isGreaterThanOrEqualTo(2);
        }
        assertThat(keys).contains("parallel-research", "approval-publish", "subflow-example");
        JsonNode parallelTemplate = templates.get(0);
        assertThat(parallelTemplate.path("steps").get(0).path("type").asText()).isEqualTo("parallel");
        assertThat(parallelTemplate.path("steps").get(0).path("subSteps").size()).isEqualTo(3);

        long agent = createAgent(access, "V2 模板 Agent");
        long workflowId = workflowId(access, "模板测试工作流",
                List.of(Map.of("name", "步骤", "type", "agent", "agentProfileId", agent, "prompt", "处理：{{input}}")));
        HttpResponse<String> versions = send("GET",
                "/api/v1/admin/workflows/" + workflowId + "/versions?page=1&size=10", null, access);
        assertThat(versions.statusCode()).as(versions.body()).isEqualTo(200);
        assertThat(JSON.readTree(versions.body()).path("total").asLong()).isEqualTo(1);
        HttpResponse<String> dry = send("POST", "/api/v1/admin/workflows/" + workflowId + "/dry-run",
                Map.of("input", "模板输入"), access);
        assertThat(dry.statusCode()).as(dry.body()).isEqualTo(200);
        assertThat(JSON.readTree(dry.body()).path("steps").get(0).path("renderedPrompt").asText())
                .contains("处理：模板输入");
    }

    private long workflowId(String access, String name, List<Map<String, Object>> steps) throws Exception {
        HttpResponse<String> created = send("POST", "/api/v1/admin/workflows",
                Map.of("name", name + " " + System.nanoTime(), "steps", steps), access);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).path("id").asLong();
    }

    private long startRun(String access, long workflowId, String input) throws Exception {
        HttpResponse<String> started = send("POST", "/api/v1/admin/workflows/" + workflowId + "/run",
                Map.of("input", input), access);
        assertThat(started.statusCode()).as(started.body()).isEqualTo(200);
        return JSON.readTree(started.body()).path("id").asLong();
    }

    private JsonNode awaitRunStatus(String access, long runId, String expected) throws Exception {
        long deadline = System.currentTimeMillis() + 25_000;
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

    private String lastUserContent(ModelRequest request) {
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
