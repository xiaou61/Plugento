package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.kernel.api.core.ChatMessage;
import io.github.xiaou61.plugento.kernel.api.core.ToolCall;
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

/** 评测中心 3.0（ADR-0106）：轨迹指标、模拟用户/环境、在线抽样评测、A/B 实验与发布门禁轨迹阈值。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class EvalV3IntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final AtomicInteger CALL_SEQ = new AtomicInteger();

    @LocalServerPort
    int port;

    @Autowired
    SlotRegistry slotRegistry;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @BeforeEach
    void setUp() {
        cleanup();
        slotRegistry.register(SlotType.MODEL_PROVIDER, "eval3-test-stub", ModelProvider.class, new ModelProvider() {
            @Override
            public void stream(ModelRequest request, ModelEndpoint endpoint, Consumer<ModelChunk> onChunk) {
                List<ChatMessage> messages = request.messages();
                String system = "";
                String lastUser = "";
                for (ChatMessage message : messages) {
                    if ("system".equals(message.role())) {
                        system = message.content() == null ? "" : message.content();
                    }
                    if ("user".equals(message.role())) {
                        lastUser = message.content() == null ? "" : message.content();
                    }
                }
                if (system.contains("评测裁判")) {
                    int marker = lastUser.indexOf("【实际输出】");
                    String actual = marker >= 0 ? lastUser.substring(marker) : lastUser;
                    String reply = actual.contains("BAD") ? "FAIL 回答存在明显问题" : "PASS 回答符合评分标准";
                    onChunk.accept(new ModelChunk(reply, List.of(), true, 18, 8));
                    return;
                }
                int toolsSinceUser = 0;
                for (int i = messages.size() - 1; i >= 0 && !"user".equals(messages.get(i).role()); i--) {
                    if ("tool".equals(messages.get(i).role())) {
                        toolsSinceUser++;
                    }
                }
                if (lastUser.contains("查订单") || lastUser.contains("多轮")) {
                    if (toolsSinceUser == 0) {
                        toolCall(onChunk, "order_query", "{\"orderId\":\"1001\"}");
                    } else {
                        text(onChunk, "GOOD 订单已发货 " + lastUser);
                    }
                    return;
                }
                if (lastUser.contains("重复调用")) {
                    if (toolsSinceUser < 2) {
                        toolCall(onChunk, "order_query", "{\"orderId\":\"1001\"}");
                    } else {
                        text(onChunk, "GOOD 重复调用完成");
                    }
                    return;
                }
                if (lastUser.contains("调错工具")) {
                    if (toolsSinceUser == 0) {
                        toolCall(onChunk, "wrong_tool", "{}");
                    } else {
                        text(onChunk, "BAD 失败");
                    }
                    return;
                }
                if (lastUser.contains("调用HTTP")) {
                    if (toolsSinceUser == 0) {
                        toolCall(onChunk, "http_request", "{\"url\":\"https://api.test/orders/1001\"}");
                    } else {
                        text(onChunk, "GOOD 已发货");
                    }
                    return;
                }
                if (lastUser.contains("AB")) {
                    if (system.contains("提示词A")) {
                        text(onChunk, "GOOD 回答A");
                    } else {
                        text(onChunk, "BAD 回答B");
                    }
                    return;
                }
                if (lastUser.contains("在线低分")) {
                    text(onChunk, "BAD 低分回答 13900139000");
                    return;
                }
                text(onChunk, "GOOD 普通回答");
            }

            private void toolCall(Consumer<ModelChunk> onChunk, String name, String args) {
                onChunk.accept(new ModelChunk("", List.of(new ToolCall("call_" + CALL_SEQ.incrementAndGet(), name, args)),
                        true, 10, 4));
            }

            private void text(Consumer<ModelChunk> onChunk, String reply) {
                onChunk.accept(new ModelChunk(reply, List.of(), true, 12, 6));
            }
        });
    }

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM eval_annotations WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM eval_online_samples WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM eval_online_configs WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM eval_experiments WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM eval_results WHERE run_id IN (SELECT id FROM eval_runs WHERE workspace_id = 1)");
        jdbcTemplate.update("DELETE FROM eval_runs WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM eval_cases WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM eval_datasets WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM workspace_settings WHERE workspace_id = 1 AND setting_key = 'features.eval'");
        jdbcTemplate.update("DELETE FROM agent_profile_versions WHERE workspace_id = 1 AND agent_profile_id IN "
                + "(SELECT id FROM agent_profiles WHERE workspace_id = 1 AND (name LIKE 'Eval3-%' OR name LIKE 'A/B #%'))");
        jdbcTemplate.update("DELETE FROM agent_profiles WHERE workspace_id = 1 AND (name LIKE 'Eval3-%' OR name LIKE 'A/B #%')");
    }

    @Test
    @DisplayName("评测中心 3.0：轨迹指标 + 模拟工具/HTTP/多轮 + 在线抽样评测 + A/B 实验 + 发布门禁轨迹阈值")
    void evalV3Flow() throws Exception {
        String admin = login();
        assertThat(send("PUT", "/api/v1/admin/settings",
                Map.of("values", Map.of("features.eval", true)), admin).statusCode()).isEqualTo(200);
        HttpResponse<String> agentResp = send("POST", "/api/v1/agent-profiles",
                Map.of("name", "Eval3-Probe-Agent", "category", "测试", "systemPrompt", "你是评测 3.0 Agent"), admin);
        assertThat(agentResp.statusCode()).as(agentResp.body()).isEqualTo(200);
        long agentId = JSON.readTree(agentResp.body()).path("id").asLong();

        long datasetId = createDataset(admin, "Eval3 轨迹与模拟集", agentId);
        long prodSessionId = 0;
        try {
            // 1) 模拟工具 + 期望工具集合
            addCase(admin, datasetId, Map.of("name", "mock-tool", "input", "查订单 1001", "expected", "GOOD",
                    "matchMode", "CONTAINS", "expectedTools", List.of("order_query"),
                    "mockResponses", Map.of("tools", Map.of("order_query", "订单已发货"))));
            // 2) 脚本化多轮用户 + 同一 mock 工具跨轮复用
            addCase(admin, datasetId, Map.of("name", "multi-turn", "input", "多轮第一问",
                    "expected", "多轮第二问", "matchMode", "CONTAINS", "expectedTools", List.of("order_query"),
                    "followUps", List.of("多轮第二问"),
                    "mockResponses", Map.of("tools", Map.of("order_query", "OK"))));
            // 3) mock HTTP 响应（自动暴露 http_request 模拟工具）
            addCase(admin, datasetId, Map.of("name", "http-mock", "input", "调用HTTP接口", "expected", "GOOD 已发货",
                    "matchMode", "CONTAINS", "expectedTools", List.of("http_request"),
                    "mockResponses", Map.of("http", List.of(Map.of("match", "/orders/", "status", 200,
                            "body", Map.of("status", "已发货"))))));
            // 4) 重复调用同一工具（冗余调用 +1）
            addCase(admin, datasetId, Map.of("name", "redundant", "input", "重复调用", "expected", "GOOD",
                    "matchMode", "CONTAINS", "expectedTools", List.of("order_query"),
                    "mockResponses", Map.of("tools", Map.of("order_query", "订单已发货"))));
            // 5) 期望工具不匹配 + 未知工具报错：内容匹配但轨迹不达标 → 用例不通过
            addCase(admin, datasetId, Map.of("name", "trajectory-mismatch", "input", "调错工具", "expected", "BAD",
                    "matchMode", "CONTAINS", "expectedTools", List.of("order_query")));
            // 非法 mock 配置与非法字段应 400
            assertThat(send("POST", "/api/v1/admin/eval/datasets/" + datasetId + "/cases",
                    Map.of("input", "x", "expected", "y", "mockResponses", Map.of("http", List.of(Map.of("status", 999)))),
                    admin).statusCode()).isEqualTo(400);
            assertThat(send("POST", "/api/v1/admin/eval/datasets/" + datasetId + "/cases",
                    Map.of("input", "x", "expected", "y", "followUps",
                            List.of("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11")),
                    admin).statusCode()).isEqualTo(400);

            JsonNode caseList = JSON.readTree(send("GET", "/api/v1/admin/eval/datasets/" + datasetId + "/cases",
                    null, admin).body());
            assertThat(caseList.size()).isEqualTo(5);
            assertThat(caseList.toString()).contains("order_query").contains("followUps").contains("http_request");

            long runId = startRun(admin, datasetId);
            JsonNode run = awaitRun(admin, runId);
            assertThat(run.path("status").asText()).as(run.toString()).isEqualTo("COMPLETED");
            assertThat(run.path("totalCases").asInt()).isEqualTo(5);
            assertThat(run.path("passedCases").asInt()).isEqualTo(4);
            assertThat(run.path("toolAccuracy").asDouble()).isEqualTo(0.8);
            assertThat(run.path("avgSteps").asDouble()).isEqualTo(1.4);
            assertThat(run.path("redundantCalls").asInt()).isEqualTo(2);
            assertThat(run.path("invalidToolRate").asDouble()).isEqualTo(0.1429);
            assertThat(run.path("avgFirstSuccessStep").asDouble()).isEqualTo(1.0);
            Map<String, JsonNode> results = new LinkedHashMap<>();
            for (JsonNode result : run.path("results")) {
                results.put(result.path("caseName").asText(), result);
            }
            JsonNode mockTool = results.get("mock-tool");
            assertThat(mockTool.path("passed").asBoolean()).isTrue();
            assertThat(mockTool.path("trajectory").path("steps").asInt()).isEqualTo(1);
            assertThat(mockTool.path("trajectory").path("firstSuccessStep").asInt()).isEqualTo(1);
            assertThat(mockTool.path("trajectory").path("toolSelectionAccuracy").asDouble()).isEqualTo(1.0);
            assertThat(mockTool.path("trajectory").path("trajectoryPassed").asBoolean()).isTrue();
            assertThat(mockTool.path("actual").asText()).contains("订单已发货");

            JsonNode multiTurn = results.get("multi-turn");
            assertThat(multiTurn.path("passed").asBoolean()).isTrue();
            assertThat(multiTurn.path("trajectory").path("steps").asInt()).isEqualTo(2);
            assertThat(multiTurn.path("actual").asText()).contains("多轮第二问");

            JsonNode httpMock = results.get("http-mock");
            assertThat(httpMock.path("passed").asBoolean()).isTrue();
            assertThat(httpMock.path("trajectory").path("actualTools").toString()).contains("http_request");

            JsonNode redundant = results.get("redundant");
            assertThat(redundant.path("passed").asBoolean()).isTrue();
            assertThat(redundant.path("trajectory").path("steps").asInt()).isEqualTo(2);
            assertThat(redundant.path("trajectory").path("redundantCalls").asInt()).isEqualTo(1);

            JsonNode mismatch = results.get("trajectory-mismatch");
            assertThat(mismatch.path("passed").asBoolean()).isFalse();
            assertThat(mismatch.path("trajectory").path("trajectoryPassed").asBoolean()).isFalse();
            assertThat(mismatch.path("trajectory").path("invalidToolErrors").asInt()).isEqualTo(1);
            assertThat(mismatch.path("trajectory").path("toolSelectionAccuracy").asDouble()).isEqualTo(0.0);

            // 导出包含模拟配置
            JsonNode exported = JSON.readTree(send("GET",
                    "/api/v1/admin/eval/datasets/" + datasetId + "/export", null, admin).body());
            assertThat(exported.path("cases").toString()).contains("mockResponses").contains("followUps");

            // 2) 在线抽样评测：开启 100% 采样，生产 Run 含 PII，脱敏后送裁判；低分进入坏例标注队列
            assertThat(send("PUT", "/api/v1/admin/eval/online/config",
                    Map.of("enabled", true, "sampleRate", 101), admin).statusCode()).isEqualTo(400);
            assertThat(send("GET", "/api/v1/admin/eval/online/samples?status=BAD", null, admin).statusCode())
                    .isEqualTo(400);
            HttpResponse<String> savedConfig = send("PUT", "/api/v1/admin/eval/online/config",
                    Map.of("enabled", true, "sampleRate", 100, "rubric", "回答必须包含 GOOD"), admin);
            assertThat(savedConfig.statusCode()).as(savedConfig.body()).isEqualTo(200);
            assertThat(JSON.readTree(savedConfig.body()).path("sampleRate").asInt()).isEqualTo(100);

            long sessionId = createSession(admin, agentId);
            prodSessionId = sessionId;
            long prodRunId = startRunInSession(admin, sessionId, "在线低分 13800138000 test@example.com");
            assertThat(awaitRunStatus(admin, prodRunId)).isEqualTo("COMPLETED");

            HttpResponse<String> scan = send("POST", "/api/v1/admin/eval/online/scan?sinceMinutes=60", Map.of(), admin);
            assertThat(scan.statusCode()).as(scan.body()).isEqualTo(200);
            JsonNode scanResult = JSON.readTree(scan.body());
            assertThat(scanResult.path("sampled").asInt()).isGreaterThanOrEqualTo(1);
            assertThat(scanResult.path("judged").asInt()).isGreaterThanOrEqualTo(1);
            assertThat(scanResult.path("flagged").asInt()).isGreaterThanOrEqualTo(1);

            JsonNode samples = JSON.readTree(send("GET",
                    "/api/v1/admin/eval/online/samples?status=FAIL&page=1&size=100", null, admin).body());
            JsonNode prodSample = null;
            for (JsonNode sample : samples.path("items")) {
                if (sample.path("runId").asLong() == prodRunId) {
                    prodSample = sample;
                }
            }
            assertThat(prodSample).as("生产 Run 应被抽样并判 FAIL：" + samples).isNotNull();
            assertThat(prodSample.path("verdict").asText()).isEqualTo("FAIL");
            assertThat(prodSample.path("input").asText()).contains("***").doesNotContain("13800138000")
                    .doesNotContain("test@example.com");
            assertThat(prodSample.path("output").asText()).contains("***").doesNotContain("13900139000");
            assertThat(prodSample.path("annotationId").asLong()).isPositive();
            assertThat(prodSample.path("promptTokens").asInt()).isEqualTo(18);

            JsonNode annotations = JSON.readTree(send("GET",
                    "/api/v1/admin/eval/annotations?page=1&size=100", null, admin).body());
            boolean foundAnnotation = false;
            for (JsonNode annotation : annotations.path("items")) {
                if ("ONLINE_SAMPLE".equals(annotation.path("sourceType").asText())
                        && annotation.path("runId").asLong() == prodRunId) {
                    foundAnnotation = true;
                    assertThat(annotation.path("tags").toString()).contains("online-sampling");
                    assertThat(annotation.path("input").asText()).doesNotContain("13800138000");
                }
            }
            assertThat(foundAnnotation).as("低分样本应进入坏例标注队列：" + annotations).isTrue();
            // 再次扫描不重复抽样
            JsonNode rescan = JSON.readTree(send("POST",
                    "/api/v1/admin/eval/online/scan?sinceMinutes=60", Map.of(), admin).body());
            assertThat(rescan.path("sampled").asInt()).isZero();

            // 3) A/B 实验：同一评测集对比两个提示词，输出胜率与成本差
            long abDatasetId = createDataset(admin, "Eval3 A/B 集", agentId);
            addCase(admin, abDatasetId, Map.of("name", "ab-case", "input", "AB 测试", "expected", "GOOD",
                    "matchMode", "CONTAINS"));
            HttpResponse<String> startedExp = send("POST", "/api/v1/admin/eval/experiments",
                    Map.of("name", "提示词 A/B", "datasetId", abDatasetId,
                            "variantA", Map.of("label", "提示词A", "systemPrompt", "你是 A 版本 提示词A"),
                            "variantB", Map.of("label", "提示词B", "systemPrompt", "你是 B 版本 提示词B")), admin);
            assertThat(startedExp.statusCode()).as(startedExp.body()).isEqualTo(200);
            long experimentId = JSON.readTree(startedExp.body()).path("id").asLong();
            JsonNode experiment = awaitExperiment(admin, experimentId);
            assertThat(experiment.path("status").asText()).as(experiment.toString()).isEqualTo("COMPLETED");
            assertThat(experiment.path("totalCases").asInt()).isEqualTo(1);
            assertThat(experiment.path("winsA").asInt()).isEqualTo(1);
            assertThat(experiment.path("winsB").asInt()).isZero();
            assertThat(experiment.path("ties").asInt()).isZero();
            assertThat(experiment.path("winRateA").asDouble()).isEqualTo(1.0);
            assertThat(experiment.path("winRateB").asDouble()).isEqualTo(0.0);
            assertThat(experiment.path("runAId").asLong()).isPositive();
            assertThat(experiment.path("runBId").asLong()).isPositive();
            assertThat(experiment.has("costDiff")).isTrue();
            Integer tempAgents = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM agent_profiles WHERE workspace_id = 1 AND name LIKE 'A/B #%'", Integer.class);
            assertThat(tempAgents).isZero();
            JsonNode experiments = JSON.readTree(send("GET",
                    "/api/v1/admin/eval/experiments?page=1&size=10", null, admin).body());
            assertThat(experiments.path("items").toString()).contains("提示词 A/B");
            assertThat(send("DELETE", "/api/v1/admin/eval/experiments/" + experimentId, null, admin).statusCode())
                    .isEqualTo(204);

            // 4) 发布门禁轨迹阈值：全部通过且 toolAccuracy=1.0 的评测集
            long gateDatasetId = createDataset(admin, "Eval3 门禁集", agentId);
            addCase(admin, gateDatasetId, Map.of("name", "gate-case", "input", "查订单 1001", "expected", "GOOD",
                    "matchMode", "CONTAINS", "expectedTools", List.of("order_query"),
                    "mockResponses", Map.of("tools", Map.of("order_query", "订单已发货"))));
            long gateRunId = startRun(admin, gateDatasetId);
            JsonNode gateRun = awaitRun(admin, gateRunId);
            assertThat(gateRun.path("passedCases").asInt()).isEqualTo(1);
            assertThat(gateRun.path("toolAccuracy").asDouble()).isEqualTo(1.0);
            // 阈值未配评测集 → 400
            assertThat(send("POST", "/api/v1/agent-profiles/" + agentId + "/publish",
                    Map.of("versionNo", 1, "minToolAccuracy", 0.9), admin).statusCode()).isEqualTo(400);
            // 达标 → 发布成功
            HttpResponse<String> published = send("POST", "/api/v1/agent-profiles/" + agentId + "/publish",
                    Map.of("versionNo", 1, "gateDatasetId", gateDatasetId, "minToolAccuracy", 0.9,
                            "maxInvalidToolRate", 0.1, "maxAvgSteps", 2), admin);
            assertThat(published.statusCode()).as(published.body()).isEqualTo(200);
            // 阈值过高 → 400
            HttpResponse<String> failedGate = send("POST", "/api/v1/agent-profiles/" + agentId + "/publish",
                    Map.of("versionNo", 1, "gateDatasetId", gateDatasetId, "minToolAccuracy", 1.01), admin);
            assertThat(failedGate.statusCode()).isEqualTo(400);

            // 无期望工具（toolAccuracy 为 null）时阈值门禁拒绝
            long noToolDatasetId = createDataset(admin, "Eval3 无轨迹集", agentId);
            addCase(admin, noToolDatasetId, Map.of("name", "plain-case", "input", "普通问题", "expected", "GOOD",
                    "matchMode", "CONTAINS"));
            awaitRun(admin, startRun(admin, noToolDatasetId));
            HttpResponse<String> noTrajectory = send("POST", "/api/v1/agent-profiles/" + agentId + "/publish",
                    Map.of("versionNo", 1, "gateDatasetId", noToolDatasetId, "minToolAccuracy", 0.5), admin);
            assertThat(noTrajectory.statusCode()).isEqualTo(400);
            assertThat(noTrajectory.body()).contains("工具选择准确率未达标");

            // 审计动作
            for (String action : List.of("eval.online.config", "eval.online.scan",
                    "eval.experiment.create", "eval.experiment.delete")) {
                JsonNode logs = JSON.readTree(send("GET",
                        "/api/v1/admin/audit-logs?page=1&size=10&action=" + action, null, admin).body());
                assertThat(logs.path("items").toString()).as("审计动作应包含 " + action).contains(action);
            }
        } finally {
            if (prodSessionId > 0) {
                send("DELETE", "/api/v1/sessions/" + prodSessionId, null, admin);
            }
            send("DELETE", "/api/v1/agent-profiles/" + agentId, null, admin);
        }
    }

    private long createDataset(String admin, String name, long agentId) throws Exception {
        HttpResponse<String> resp = send("POST", "/api/v1/admin/eval/datasets",
                Map.of("name", name, "description", "评测中心 3.0 集成测试", "agentProfileId", agentId), admin);
        assertThat(resp.statusCode()).as(resp.body()).isEqualTo(200);
        return JSON.readTree(resp.body()).path("id").asLong();
    }

    private void addCase(String admin, long datasetId, Map<String, Object> body) throws Exception {
        HttpResponse<String> resp = send("POST", "/api/v1/admin/eval/datasets/" + datasetId + "/cases", body, admin);
        assertThat(resp.statusCode()).as(resp.body()).isEqualTo(200);
    }

    private long startRun(String admin, long datasetId) throws Exception {
        HttpResponse<String> started = send("POST", "/api/v1/admin/eval/datasets/" + datasetId + "/runs", Map.of(), admin);
        assertThat(started.statusCode()).as(started.body()).isEqualTo(200);
        return JSON.readTree(started.body()).path("id").asLong();
    }

    private JsonNode awaitRun(String admin, long runId) throws Exception {
        long deadline = System.currentTimeMillis() + 45_000;
        JsonNode last = null;
        while (System.currentTimeMillis() < deadline) {
            HttpResponse<String> resp = send("GET", "/api/v1/admin/eval/runs/" + runId, null, admin);
            assertThat(resp.statusCode()).as(resp.body()).isEqualTo(200);
            last = JSON.readTree(resp.body());
            if ("COMPLETED".equals(last.path("status").asText())) {
                return last;
            }
            if ("FAILED".equals(last.path("status").asText())) {
                throw new AssertionError("eval run failed: " + last.path("errorMessage").asText());
            }
            Thread.sleep(200);
        }
        throw new AssertionError("评测运行超时：" + (last == null ? "无" : last.toString()));
    }

    private JsonNode awaitExperiment(String admin, long experimentId) throws Exception {
        long deadline = System.currentTimeMillis() + 45_000;
        JsonNode last = null;
        while (System.currentTimeMillis() < deadline) {
            HttpResponse<String> resp = send("GET", "/api/v1/admin/eval/experiments/" + experimentId, null, admin);
            assertThat(resp.statusCode()).as(resp.body()).isEqualTo(200);
            last = JSON.readTree(resp.body());
            if ("COMPLETED".equals(last.path("status").asText())) {
                return last;
            }
            if ("FAILED".equals(last.path("status").asText())) {
                throw new AssertionError("A/B 实验失败: " + last.path("errorMessage").asText());
            }
            Thread.sleep(200);
        }
        throw new AssertionError("A/B 实验超时：" + (last == null ? "无" : last.toString()));
    }

    private long createSession(String admin, long agentId) throws Exception {
        HttpResponse<String> created = send("POST", "/api/v1/sessions",
                Map.of("title", "Eval3 在线抽样会话", "agentProfileId", agentId), admin);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).path("id").asLong();
    }

    private long startRunInSession(String admin, long sessionId, String content) throws Exception {
        HttpResponse<String> started = send("POST", "/api/v1/sessions/" + sessionId + "/runs",
                Map.of("content", content), admin);
        assertThat(started.statusCode()).as(started.body()).isEqualTo(200);
        return JSON.readTree(started.body()).path("id").asLong();
    }

    private String awaitRunStatus(String admin, long runId) throws Exception {
        long deadline = System.currentTimeMillis() + 20_000;
        String status = "RUNNING";
        while (System.currentTimeMillis() < deadline) {
            HttpResponse<String> response = send("GET", "/api/v1/runs/" + runId, null, admin);
            assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
            status = JSON.readTree(response.body()).path("status").asText();
            if ("COMPLETED".equals(status) || "FAILED".equals(status) || "CANCELLED".equals(status)) {
                return status;
            }
            Thread.sleep(100);
        }
        return status;
    }

    private String login() throws Exception {
        HttpResponse<String> login = send("POST", "/api/v1/auth/login",
                Map.of("username", "admin", "password", "plugento-dev"), null);
        assertThat(login.statusCode()).isEqualTo(200);
        return login.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private HttpResponse<String> send(String method, String path, Object body, String cookie) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(30));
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
