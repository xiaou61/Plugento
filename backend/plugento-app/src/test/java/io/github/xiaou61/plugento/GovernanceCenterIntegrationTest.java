package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.kernel.api.core.ToolCall;
import io.github.xiaou61.plugento.kernel.api.core.ToolDescriptor;
import io.github.xiaou61.plugento.kernel.api.core.ToolResult;
import io.github.xiaou61.plugento.kernel.api.extension.TrustLevel;
import io.github.xiaou61.plugento.kernel.api.governance.AgentGovernanceApi;
import io.github.xiaou61.plugento.kernel.api.model.ModelChunk;
import io.github.xiaou61.plugento.kernel.api.model.ModelEndpoint;
import io.github.xiaou61.plugento.kernel.api.model.ModelProvider;
import io.github.xiaou61.plugento.kernel.api.model.ModelRequest;
import io.github.xiaou61.plugento.kernel.api.slot.SlotType;
import io.github.xiaou61.plugento.kernel.api.tool.ToolProvider;
import io.github.xiaou61.plugento.kernel.slot.SlotRegistry;
import io.github.xiaou61.plugento.kernel.tool.ToolRegistry;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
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

/** Agent 治理中心（ADR-0105）：治理档案与检查项、自主等级策略、双人确认、变更评审复用工作流审批。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class GovernanceCenterIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PLUGIN = "gov-probe-plugin";
    private static final String TOOL = PLUGIN + "__write";

    @LocalServerPort
    int port;

    @Autowired
    SlotRegistry slotRegistry;

    @Autowired
    ToolRegistry toolRegistry;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    AgentGovernanceApi governanceApi;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final AtomicInteger toolInvocations = new AtomicInteger();

    @BeforeEach
    void setUp() {
        toolInvocations.set(0);
        toolRegistry.register(PLUGIN, TrustLevel.BUILTIN, new ToolProvider() {
            @Override
            public List<ToolDescriptor> listTools() {
                return List.of(new ToolDescriptor(TOOL, "治理探针写操作", "{}", false, true, PLUGIN));
            }

            @Override
            public ToolResult invoke(String toolName, String argumentsJson) {
                toolInvocations.incrementAndGet();
                return new ToolResult(null, "written:" + argumentsJson, false, List.of());
            }
        });
        slotRegistry.register(SlotType.MODEL_PROVIDER, "gov-probe-model", ModelProvider.class,
                new ModelProvider() {
                    @Override
                    public void stream(ModelRequest request, ModelEndpoint endpoint, Consumer<ModelChunk> onChunk) {
                        long toolMessages = request.messages().stream().filter(m -> "tool".equals(m.role())).count();
                        if (toolMessages == 0) {
                            onChunk.accept(new ModelChunk("", List.of(new ToolCall("call_gov", TOOL, "{\"x\":1}")),
                                    true, 3, 2));
                        } else {
                            onChunk.accept(new ModelChunk("工具执行完成", List.of(), true, 2, 3));
                        }
                    }
                });
    }

    @AfterEach
    void cleanup() {
        toolRegistry.unregister(PLUGIN);
        jdbcTemplate.update("DELETE FROM agent_governance_change_requests WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM agent_governance_profiles WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM workflow_run_steps WHERE run_id IN "
                + "(SELECT id FROM workflow_runs WHERE workspace_id = 1)");
        jdbcTemplate.update("DELETE FROM workflow_runs WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM workflow_definitions WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM workspace_settings WHERE workspace_id = 1 AND setting_key IN "
                + "('features.eval', 'features.workflow', 'features.observability')");
        jdbcTemplate.update("DELETE FROM eval_results WHERE run_id IN (SELECT id FROM eval_runs WHERE workspace_id = 1)");
        jdbcTemplate.update("DELETE FROM eval_runs WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM eval_cases WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM eval_datasets WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM audit_logs WHERE workspace_id = 1 AND action LIKE 'governance.%'");
        jdbcTemplate.update("DELETE FROM agent_profile_versions WHERE agent_profile_id IN "
                + "(SELECT id FROM agent_profiles WHERE workspace_id = 1 AND name LIKE 'GovProbe-%')");
        jdbcTemplate.update("DELETE FROM agent_profiles WHERE workspace_id = 1 AND name LIKE 'GovProbe-%'");
        jdbcTemplate.update("DELETE FROM sessions WHERE workspace_id = 1 AND title LIKE '治理探针会话%'");
    }

    @Test
    @DisplayName("治理档案、检查项、评审记录与聚合摘要：只聚合现有能力并给出可修复检查项")
    void governanceProfileChecksAndSummary() throws Exception {
        String admin = login("admin", "plugento-dev");
        long adminId = JSON.readTree(send("GET", "/api/v1/auth/me", null, admin).body()).path("id").asLong();
        long agentId = createAgent(admin, "GovProbe-Checks", null);
        try {
            JsonNode initial = getAgent(admin, agentId);
            assertThat(initial.path("ownerUserId").isNull()).isTrue();
            assertThat(initial.path("riskLevel").asText()).isEqualTo("MEDIUM");
            assertThat(initial.path("autonomyLevel").asText()).isEqualTo("WRITE_CONFIRM");
            assertThat(initial.path("reviewCycleDays").asInt()).isEqualTo(90);
            assertThat(initial.path("latestVersionNo").asInt()).isEqualTo(1);
            assertThat(initial.path("publishedVersionNo").asInt()).isEqualTo(1);
            assertThat(checkCodes(initial)).contains("OWNER_MISSING", "QUOTA_MISSING", "COST_BUDGET_MISSING",
                    "BROAD_PERMISSION", "STALE_REVIEW");
            assertThat(checkCodes(initial)).doesNotContain("EVAL_UNBOUND");

            // 治理档案更新：负责人、风险等级、自主等级、评审周期
            HttpResponse<String> updated = send("PUT", "/api/v1/admin/governance/agents/" + agentId, Map.of(
                    "ownerUserId", adminId, "riskLevel", "HIGH", "autonomyLevel", "DUAL_CONFIRM",
                    "reviewCycleDays", 30), admin);
            assertThat(updated.statusCode()).as(updated.body()).isEqualTo(200);
            JsonNode afterUpdate = JSON.readTree(updated.body());
            assertThat(afterUpdate.path("ownerUserId").asLong()).isEqualTo(adminId);
            assertThat(afterUpdate.path("ownerName").asText()).isNotBlank();
            assertThat(afterUpdate.path("riskLevel").asText()).isEqualTo("HIGH");
            assertThat(afterUpdate.path("autonomyLevel").asText()).isEqualTo("DUAL_CONFIRM");
            assertThat(afterUpdate.path("reviewCycleDays").asInt()).isEqualTo(30);
            assertThat(checkCodes(afterUpdate)).doesNotContain("OWNER_MISSING");

            // 参数校验
            assertThat(send("PUT", "/api/v1/admin/governance/agents/" + agentId,
                    Map.of("riskLevel", "BAD"), admin).statusCode()).isEqualTo(400);
            assertThat(send("PUT", "/api/v1/admin/governance/agents/" + agentId,
                    Map.of("autonomyLevel", "AUTO_EVERYTHING"), admin).statusCode()).isEqualTo(400);
            assertThat(send("PUT", "/api/v1/admin/governance/agents/" + agentId,
                    Map.of("reviewCycleDays", 0), admin).statusCode()).isEqualTo(400);
            assertThat(send("PUT", "/api/v1/admin/governance/agents/" + agentId,
                    Map.of("ownerUserId", 999999), admin).statusCode()).isEqualTo(400);
            assertThat(send("GET", "/api/v1/admin/governance/agents/999999", null, admin).statusCode())
                    .isEqualTo(404);

            // 记录评审
            HttpResponse<String> reviewed = send("POST", "/api/v1/admin/governance/agents/" + agentId + "/review",
                    Map.of("note", "季度治理评审通过"), admin);
            assertThat(reviewed.statusCode()).as(reviewed.body()).isEqualTo(200);
            JsonNode afterReview = JSON.readTree(reviewed.body());
            assertThat(afterReview.path("lastReviewedAt").isNull()).isFalse();
            assertThat(afterReview.path("lastReviewedBy").asLong()).isEqualTo(adminId);
            assertThat(afterReview.path("reviewNote").asText()).isEqualTo("季度治理评审通过");
            assertThat(afterReview.path("reviewOverdue").asBoolean()).isFalse();
            assertThat(checkCodes(afterReview)).doesNotContain("STALE_REVIEW", "OWNER_MISSING");

            // 列表筛选与摘要
            JsonNode filtered = JSON.readTree(send("GET",
                    "/api/v1/admin/governance/agents?page=1&size=50&riskLevel=HIGH&keyword=GovProbe-Checks",
                    null, admin).body());
            assertThat(filtered.path("items").toString()).contains("GovProbe-Checks");
            JsonNode staleFiltered = JSON.readTree(send("GET",
                    "/api/v1/admin/governance/agents?page=1&size=50&check=STALE_REVIEW&keyword=GovProbe-Checks",
                    null, admin).body());
            assertThat(staleFiltered.path("total").asInt()).isZero();
            JsonNode summary = JSON.readTree(send("GET", "/api/v1/admin/governance/summary", null, admin).body());
            assertThat(summary.path("agentCount").asInt()).isGreaterThanOrEqualTo(1);
            assertThat(summary.path("highRiskCount").asInt()).isGreaterThanOrEqualTo(1);
            assertThat(summary.path("checkStats").toString()).contains("OWNER_MISSING").contains("STALE_REVIEW");

            // 清理负责人 → OWNER_MISSING 复现
            HttpResponse<String> cleared = send("PUT", "/api/v1/admin/governance/agents/" + agentId,
                    Map.of("ownerUserId", 0), admin);
            assertThat(cleared.statusCode()).as(cleared.body()).isEqualTo(200);
            assertThat(JSON.readTree(cleared.body()).path("ownerUserId").isNull()).isTrue();
            assertThat(checkCodes(JSON.readTree(cleared.body()))).contains("OWNER_MISSING");

            // 开启评测模块并绑定评测集 → EVAL_UNBOUND 消失
            assertThat(send("PUT", "/api/v1/admin/settings", Map.of("values", Map.of("features.eval", true)),
                    admin).statusCode()).isEqualTo(200);
            HttpResponse<String> dataset = send("POST", "/api/v1/admin/eval/datasets",
                    Map.of("name", "GovProbe 门禁评测", "agentProfileId", agentId), admin);
            assertThat(dataset.statusCode()).as(dataset.body()).isEqualTo(200);
            JsonNode withEval = getAgent(admin, agentId);
            assertThat(withEval.path("evalEnabled").asBoolean()).isTrue();
            assertThat(withEval.path("evalDatasetCount").asInt()).isEqualTo(1);
            assertThat(checkCodes(withEval)).doesNotContain("EVAL_UNBOUND");

            // 审计动作
            for (String action : List.of("governance.agent.update", "governance.agent.review")) {
                JsonNode audit = JSON.readTree(send("GET",
                        "/api/v1/admin/audit-logs?page=1&size=10&action=" + action, null, admin).body());
                assertThat(audit.path("items").toString()).contains(action);
            }
            // 共享治理卡片（R2-1/R2-6 复用）
            JsonNode card = JSON.readTree(JSON.writeValueAsString(governanceApi.card(1L, agentId)));
            assertThat(card.path("riskLevel").asText()).isEqualTo("HIGH");
            assertThat(card.path("autonomyLevel").asText()).isEqualTo("DUAL_CONFIRM");
        } finally {
            send("DELETE", "/api/v1/agent-profiles/" + agentId, null, admin);
        }
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM agent_governance_profiles WHERE agent_profile_id = ?", Long.class, agentId))
                .isZero();
    }

    @Test
    @DisplayName("自主等级策略矩阵：只读自动 / 写操作确认 / 高风险双人确认映射 ToolGateway 判定")
    void autonomyPolicyMatrix() throws Exception {
        String admin = login("admin", "plugento-dev");
        long agentId = createAgent(admin, "GovProbe-Matrix", List.of(PLUGIN));
        try {
            // 无治理记录 → 沿用工作区 POLICY 槽位（不接管）
            assertThat(governanceApi.policyFor(1L, agentId, true, false, false).governed()).isFalse();
            assertThat(governanceApi.allowsAdminSecondApproval(1L, agentId)).isFalse();

            // READ_ONLY_AUTO：仅可信只读自动，写操作（含高危）单人确认
            updateProfile(admin, agentId, Map.of("autonomyLevel", "READ_ONLY_AUTO"));
            AgentGovernanceApi.AutonomyDecision readAutoRead =
                    governanceApi.policyFor(1L, agentId, true, false, false);
            assertThat(readAutoRead.governed()).isTrue();
            assertThat(readAutoRead.confirmRequired()).isFalse();
            assertThat(readAutoRead.dualConfirm()).isFalse();
            AgentGovernanceApi.AutonomyDecision readAutoWrite =
                    governanceApi.policyFor(1L, agentId, false, true, false);
            assertThat(readAutoWrite.confirmRequired()).isTrue();
            assertThat(readAutoWrite.dualConfirm()).isFalse();
            assertThat(governanceApi.allowsAdminSecondApproval(1L, agentId)).isFalse();

            // WRITE_CONFIRM：普通写单人确认，高危（destructive / community）双人确认
            updateProfile(admin, agentId, Map.of("autonomyLevel", "WRITE_CONFIRM"));
            AgentGovernanceApi.AutonomyDecision writeConfirmRead =
                    governanceApi.policyFor(1L, agentId, true, false, false);
            assertThat(writeConfirmRead.confirmRequired()).isFalse();
            AgentGovernanceApi.AutonomyDecision writeConfirmNormal =
                    governanceApi.policyFor(1L, agentId, false, false, false);
            assertThat(writeConfirmNormal.confirmRequired()).isTrue();
            assertThat(writeConfirmNormal.dualConfirm()).isFalse();
            AgentGovernanceApi.AutonomyDecision writeConfirmDestructive =
                    governanceApi.policyFor(1L, agentId, false, true, false);
            assertThat(writeConfirmDestructive.confirmRequired()).isTrue();
            assertThat(writeConfirmDestructive.dualConfirm()).isTrue();
            AgentGovernanceApi.AutonomyDecision writeConfirmCommunity =
                    governanceApi.policyFor(1L, agentId, true, false, true);
            assertThat(writeConfirmCommunity.confirmRequired()).isTrue();
            assertThat(writeConfirmCommunity.dualConfirm()).isTrue();
            assertThat(governanceApi.allowsAdminSecondApproval(1L, agentId)).isTrue();

            // DUAL_CONFIRM：可信普通写自动执行，高危双人确认
            updateProfile(admin, agentId, Map.of("autonomyLevel", "DUAL_CONFIRM"));
            AgentGovernanceApi.AutonomyDecision dualNormal =
                    governanceApi.policyFor(1L, agentId, false, false, false);
            assertThat(dualNormal.confirmRequired()).isFalse();
            assertThat(dualNormal.dualConfirm()).isFalse();
            AgentGovernanceApi.AutonomyDecision dualDestructive =
                    governanceApi.policyFor(1L, agentId, false, true, false);
            assertThat(dualDestructive.confirmRequired()).isTrue();
            assertThat(dualDestructive.dualConfirm()).isTrue();
        } finally {
            send("DELETE", "/api/v1/agent-profiles/" + agentId, null, admin);
            jdbcTemplate.update("DELETE FROM agent_governance_profiles WHERE agent_profile_id = ?", agentId);
        }
    }

    @Test
    @DisplayName("高风险双人确认：同一用户重复确认被拒，两位不同管理员先后确认后工具才执行")
    void dualConfirmationRequiresTwoDistinctApprovers() throws Exception {
        String admin = login("admin", "plugento-dev");
        long agentId = createAgent(admin, "GovProbe-Dual", List.of(PLUGIN));
        long secondAdminId = 0;
        String secondAdmin = null;
        long sessionId = 0;
        try {
            updateProfile(admin, agentId, Map.of("autonomyLevel", "DUAL_CONFIRM", "riskLevel", "HIGH"));
            String username = "govprobe_" + System.nanoTime();
            HttpResponse<String> member = send("POST", "/api/v1/members", Map.of(
                    "username", username, "password", "admin-pass-123",
                    "displayName", "治理第二审批人", "role", "ADMIN"), admin);
            assertThat(member.statusCode()).as(member.body()).isEqualTo(200);
            secondAdminId = JSON.readTree(member.body()).path("id").asLong();
            secondAdmin = login(username, "admin-pass-123");

            HttpResponse<String> session = send("POST", "/api/v1/sessions",
                    Map.of("title", "治理探针会话 " + System.nanoTime(), "agentProfileId", agentId), admin);
            assertThat(session.statusCode()).as(session.body()).isEqualTo(200);
            sessionId = JSON.readTree(session.body()).path("id").asLong();
            HttpResponse<String> runResp = send("POST", "/api/v1/sessions/" + sessionId + "/runs",
                    Map.of("content", "执行高危写操作"), admin);
            assertThat(runResp.statusCode()).as(runResp.body()).isEqualTo(200);
            long runId = JSON.readTree(runResp.body()).path("id").asLong();

            HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port
                            + "/api/v1/runs/" + runId + "/events?afterSeq=0"))
                    .timeout(Duration.ofSeconds(60))
                    .header("Cookie", admin)
                    .GET()
                    .build();
            int stagesSeen = 0;
            boolean finished = false;
            HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
                String currentEvent = null;
                String currentData = null;
                String line;
                while ((line = reader.readLine()) != null) {
                    if (!line.isEmpty()) {
                        if (line.startsWith("event:")) {
                            currentEvent = line.substring(6).trim();
                        } else if (line.startsWith("data:")) {
                            currentData = line.substring(5).trim();
                        }
                        continue;
                    }
                    if ("confirmation.required".equals(currentEvent) && currentData != null) {
                        JsonNode data = JSON.readTree(currentData);
                        int stage = data.path("stage").asInt();
                        assertThat(data.path("requiredApprovals").asInt()).isEqualTo(2);
                        stagesSeen++;
                        if (stage == 1) {
                            HttpResponse<String> first = send("POST", "/api/v1/runs/" + runId + "/confirm",
                                    Map.of("stepId", data.path("stepId").asLong(), "approve", true), admin);
                            assertThat(first.statusCode()).isEqualTo(204);
                        } else if (stage == 2) {
                            // 同一管理员重复确认：等待项保持，不推进运行
                            HttpResponse<String> duplicate = send("POST", "/api/v1/runs/" + runId + "/confirm",
                                    Map.of("stepId", data.path("stepId").asLong(), "approve", true), admin);
                            assertThat(duplicate.statusCode()).isEqualTo(204);
                            // 非会话成员的工作区 ADMIN 可作为第二位审批人确认
                            HttpResponse<String> second = send("POST", "/api/v1/runs/" + runId + "/confirm",
                                    Map.of("stepId", data.path("stepId").asLong(), "approve", true), secondAdmin);
                            assertThat(second.statusCode()).isEqualTo(204);
                        }
                    } else if ("run.finished".equals(currentEvent)) {
                        finished = true;
                        break;
                    }
                    currentEvent = null;
                    currentData = null;
                }
            }
            assertThat(stagesSeen).as("双人确认应依次发出两段 confirmation.required").isEqualTo(2);
            assertThat(finished).isTrue();
            assertThat(toolInvocations.get()).isEqualTo(1);
            JsonNode run = JSON.readTree(send("GET", "/api/v1/runs/" + runId, null, admin).body());
            assertThat(run.path("status").asText()).isEqualTo("COMPLETED");
        } finally {
            if (sessionId > 0) {
                send("DELETE", "/api/v1/sessions/" + sessionId, null, admin);
            }
            if (secondAdminId > 0) {
                send("DELETE", "/api/v1/members/" + secondAdminId, null, admin);
            }
            send("DELETE", "/api/v1/agent-profiles/" + agentId, null, admin);
        }
    }

    @Test
    @DisplayName("变更评审复用工作流审批：提交→审批通过→显式应用；驳回与未通过拒绝应用")
    void changeReviewReusesWorkflowApproval() throws Exception {
        String admin = login("admin", "plugento-dev");
        long adminId = JSON.readTree(send("GET", "/api/v1/auth/me", null, admin).body()).path("id").asLong();
        long agentId = createAgent(admin, "GovProbe-Change", List.of(PLUGIN));
        long workflowId = 0;
        long plainWorkflowId = 0;
        try {
            updateProfile(admin, agentId, Map.of("autonomyLevel", "WRITE_CONFIRM", "riskLevel", "MEDIUM"));

            // 工作流模块未启用 → 400
            HttpResponse<String> disabled = send("POST", "/api/v1/admin/governance/agents/" + agentId
                    + "/change-requests", Map.of("workflowId", 1, "autonomyLevel", "DUAL_CONFIRM"), admin);
            assertThat(disabled.statusCode()).isEqualTo(400);
            assertThat(disabled.body()).contains("工作流");

            assertThat(send("PUT", "/api/v1/admin/settings", Map.of("values", Map.of("features.workflow", true)),
                    admin).statusCode()).isEqualTo(200);

            HttpResponse<String> createdWorkflow = send("POST", "/api/v1/admin/workflows", Map.of(
                    "name", "治理变更评审 " + System.nanoTime(),
                    "steps", List.of(Map.of("name", "治理审批", "type", "approval"))), admin);
            assertThat(createdWorkflow.statusCode()).as(createdWorkflow.body()).isEqualTo(200);
            workflowId = JSON.readTree(createdWorkflow.body()).path("id").asLong();

            // 不含审批步骤的工作流被拒绝
            HttpResponse<String> plainWorkflow = send("POST", "/api/v1/admin/workflows", Map.of(
                    "name", "无审批工作流 " + System.nanoTime(),
                    "steps", List.of(Map.of("name", "Agent 步骤", "type", "agent", "agentProfileId", agentId,
                            "prompt", "处理 {{input}}"))), admin);
            assertThat(plainWorkflow.statusCode()).as(plainWorkflow.body()).isEqualTo(200);
            plainWorkflowId = JSON.readTree(plainWorkflow.body()).path("id").asLong();
            HttpResponse<String> noApproval = send("POST", "/api/v1/admin/governance/agents/" + agentId
                    + "/change-requests", Map.of("workflowId", plainWorkflowId, "autonomyLevel", "DUAL_CONFIRM"),
                    admin);
            assertThat(noApproval.statusCode()).isEqualTo(400);
            assertThat(noApproval.body()).contains("不包含审批步骤");

            // 提交变更评审
            HttpResponse<String> submitted = send("POST", "/api/v1/admin/governance/agents/" + agentId
                    + "/change-requests", Map.of("workflowId", workflowId, "note", "升级为高风险双人确认",
                    "ownerUserId", adminId, "riskLevel", "HIGH", "autonomyLevel", "DUAL_CONFIRM",
                    "reviewCycleDays", 30), admin);
            assertThat(submitted.statusCode()).as(submitted.body()).isEqualTo(200);
            JsonNode change = JSON.readTree(submitted.body());
            long changeId = change.path("id").asLong();
            long workflowRunId = change.path("workflowRunId").asLong();
            assertThat(change.path("status").asText()).isEqualTo("PENDING");

            JsonNode waiting = awaitChangeWorkflowStatus(admin, agentId, workflowRunId, "WAITING_APPROVAL");
            assertThat(waiting.path("status").asText()).isEqualTo("PENDING");

            // 审批通过前不能应用
            HttpResponse<String> premature = send("POST",
                    "/api/v1/admin/governance/change-requests/" + changeId + "/apply", Map.of(), admin);
            assertThat(premature.statusCode()).isEqualTo(400);
            assertThat(premature.body()).contains("尚未通过");

            // 工作流审批通过 → 应用变更
            HttpResponse<String> approved = send("POST",
                    "/api/v1/admin/workflow-runs/" + workflowRunId + "/steps/0/decision",
                    Map.of("approve", true), admin);
            assertThat(approved.statusCode()).as(approved.body()).isEqualTo(200);
            awaitWorkflowRunStatus(admin, workflowRunId, "COMPLETED");
            JsonNode completed = awaitChangeWorkflowStatus(admin, agentId, workflowRunId, "COMPLETED");
            assertThat(completed.path("status").asText()).isEqualTo("PENDING");

            HttpResponse<String> applied = send("POST",
                    "/api/v1/admin/governance/change-requests/" + changeId + "/apply", Map.of(), admin);
            assertThat(applied.statusCode()).as(applied.body()).isEqualTo(200);
            assertThat(JSON.readTree(applied.body()).path("status").asText()).isEqualTo("APPROVED");
            JsonNode afterApply = getAgent(admin, agentId);
            assertThat(afterApply.path("ownerUserId").asLong()).isEqualTo(adminId);
            assertThat(afterApply.path("riskLevel").asText()).isEqualTo("HIGH");
            assertThat(afterApply.path("autonomyLevel").asText()).isEqualTo("DUAL_CONFIRM");
            assertThat(afterApply.path("reviewCycleDays").asInt()).isEqualTo(30);
            // 已处理评审单再次应用被拒
            assertThat(send("POST", "/api/v1/admin/governance/change-requests/" + changeId + "/apply",
                    Map.of(), admin).statusCode()).isEqualTo(400);

            // 驳回路径：不改变治理档案，并取消等待中的工作流运行
            HttpResponse<String> second = send("POST", "/api/v1/admin/governance/agents/" + agentId
                    + "/change-requests", Map.of("workflowId", workflowId, "riskLevel", "LOW"), admin);
            assertThat(second.statusCode()).as(second.body()).isEqualTo(200);
            long secondChangeId = JSON.readTree(second.body()).path("id").asLong();
            long secondRunId = JSON.readTree(second.body()).path("workflowRunId").asLong();
            awaitChangeWorkflowStatus(admin, agentId, secondRunId, "WAITING_APPROVAL");
            HttpResponse<String> rejected = send("POST",
                    "/api/v1/admin/governance/change-requests/" + secondChangeId + "/reject", Map.of(), admin);
            assertThat(rejected.statusCode()).as(rejected.body()).isEqualTo(200);
            assertThat(JSON.readTree(rejected.body()).path("status").asText()).isEqualTo("REJECTED");
            assertThat(getAgent(admin, agentId).path("riskLevel").asText()).isEqualTo("HIGH");

            JsonNode changes = JSON.readTree(send("GET",
                    "/api/v1/admin/governance/change-requests?agentId=" + agentId + "&page=1&size=10", null, admin)
                    .body());
            assertThat(changes.path("total").asInt()).isEqualTo(2);
            for (String action : List.of("governance.change.create", "governance.change.apply",
                    "governance.change.reject")) {
                JsonNode audit = JSON.readTree(send("GET",
                        "/api/v1/admin/audit-logs?page=1&size=10&action=" + action, null, admin).body());
                assertThat(audit.path("items").toString()).contains(action);
            }
        } finally {
            if (workflowId > 0) {
                send("DELETE", "/api/v1/admin/workflows/" + workflowId, null, admin);
            }
            if (plainWorkflowId > 0) {
                send("DELETE", "/api/v1/admin/workflows/" + plainWorkflowId, null, admin);
            }
            send("DELETE", "/api/v1/agent-profiles/" + agentId, null, admin);
        }
    }

    // ---------- helpers ----------

    private long createAgent(String admin, String name, List<String> pluginKeys) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("category", "测试");
        body.put("systemPrompt", "治理测试 Agent");
        if (pluginKeys != null) {
            body.put("pluginKeys", pluginKeys);
        }
        HttpResponse<String> resp = send("POST", "/api/v1/agent-profiles", body, admin);
        assertThat(resp.statusCode()).as(resp.body()).isEqualTo(200);
        return JSON.readTree(resp.body()).path("id").asLong();
    }

    private void updateProfile(String admin, long agentId, Map<String, Object> body) throws Exception {
        HttpResponse<String> resp = send("PUT", "/api/v1/admin/governance/agents/" + agentId, body, admin);
        assertThat(resp.statusCode()).as(resp.body()).isEqualTo(200);
    }

    private JsonNode getAgent(String admin, long agentId) throws Exception {
        HttpResponse<String> resp = send("GET", "/api/v1/admin/governance/agents/" + agentId, null, admin);
        assertThat(resp.statusCode()).as(resp.body()).isEqualTo(200);
        return JSON.readTree(resp.body());
    }

    private static List<String> checkCodes(JsonNode agent) {
        List<String> codes = new ArrayList<>();
        for (JsonNode check : agent.path("checks")) {
            codes.add(check.path("code").asText());
        }
        return codes;
    }

    private JsonNode awaitChangeWorkflowStatus(String admin, long agentId, long workflowRunId, String expected)
            throws Exception {
        long deadline = System.currentTimeMillis() + 20_000;
        JsonNode last = null;
        while (System.currentTimeMillis() < deadline) {
            HttpResponse<String> resp = send("GET",
                    "/api/v1/admin/governance/change-requests?agentId=" + agentId + "&page=1&size=10", null, admin);
            assertThat(resp.statusCode()).as(resp.body()).isEqualTo(200);
            for (JsonNode item : JSON.readTree(resp.body()).path("items")) {
                if (item.path("workflowRunId").asLong() == workflowRunId) {
                    last = item;
                    if (expected.equals(item.path("workflowRunStatus").asText())) {
                        return item;
                    }
                }
            }
            Thread.sleep(150);
        }
        throw new AssertionError("等待变更评审工作流状态 " + expected + " 超时，当前：" + last);
    }

    private void awaitWorkflowRunStatus(String admin, long runId, String expected) throws Exception {
        long deadline = System.currentTimeMillis() + 20_000;
        JsonNode last = null;
        while (System.currentTimeMillis() < deadline) {
            HttpResponse<String> resp = send("GET", "/api/v1/admin/workflow-runs/" + runId, null, admin);
            assertThat(resp.statusCode()).as(resp.body()).isEqualTo(200);
            last = JSON.readTree(resp.body());
            if (expected.equals(last.path("status").asText())) {
                return;
            }
            Thread.sleep(150);
        }
        throw new AssertionError("等待工作流运行状态 " + expected + " 超时，当前：" + last);
    }

    private String login(String username, String password) throws Exception {
        HttpResponse<String> login = send("POST", "/api/v1/auth/login",
                Map.of("username", username, "password", password), null);
        assertThat(login.statusCode()).as(login.body()).isEqualTo(200);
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
