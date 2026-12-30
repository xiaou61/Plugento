package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.workflow.application.WorkflowService;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

/** HITL 审批节点增强（ADR-0074）：或签/会签、指定审批人、审批意见、转交、超时自动拒绝与成员待审批接口。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class WorkflowApprovalIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    WorkflowService workflowService;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @BeforeEach
    void setup() {
        cleanup();
    }

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM workflow_run_steps WHERE run_id IN "
                + "(SELECT id FROM workflow_runs WHERE workspace_id = 1)");
        jdbcTemplate.update("DELETE FROM workflow_runs WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM workflow_definitions WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM workspace_settings WHERE workspace_id = 1 "
                + "AND setting_key = 'features.workflow'");
        String members = "SELECT id FROM users WHERE username LIKE 'wfappr_%'";
        jdbcTemplate.update("DELETE FROM auth_sessions WHERE user_id IN (" + members + ")");
        jdbcTemplate.update("DELETE FROM memberships WHERE user_id IN (" + members + ")");
        jdbcTemplate.update("DELETE FROM users WHERE username LIKE 'wfappr_%'");
    }

    @Test
    @DisplayName("审批节点增强：或签/会签/指定审批人/意见/转交/超时自动拒绝/管理员兜底与成员待审批")
    void workflowApprovalEnhancements() throws Exception {
        String admin = login("admin", "plugento-dev");
        updateSettings(admin, Map.of("features.workflow", true));
        Member m1 = createMember(admin, "审批人甲");
        Member m2 = createMember(admin, "审批人乙");
        Member m3 = createMember(admin, "无关成员丙");
        List<Long> workflowIds = new ArrayList<>();
        try {
            // 1) 定义校验：审批模式、超时范围、审批人存在性、会签必须有审批人
            assertThat(createWorkflow(admin, "非法模式", List.of(approvalStep("审批", "FOO", null, null)))
                    .statusCode()).isEqualTo(400);
            assertThat(createWorkflow(admin, "非法超时", List.of(approvalStep("审批", "ANY", List.of(m1.id), 0)))
                    .statusCode()).isEqualTo(400);
            assertThat(createWorkflow(admin, "会签无审批人",
                    List.of(approvalStep("审批", "ALL", List.of(), null))).statusCode()).isEqualTo(400);
            assertThat(createWorkflow(admin, "审批人不存在",
                    List.of(approvalStep("审批", "ANY", List.of(999999999L), null))).statusCode()).isEqualTo(400);

            // 2) 或签（ANY）+ 指定审批人 + 审批意见 + 成员待审批接口
            long wfAny = workflowId(admin, "或签审批",
                    List.of(approvalStep("部门审批", "ANY", List.of(m1.id, m2.id), null)));
            workflowIds.add(wfAny);
            JsonNode wfView = JSON.readTree(send("GET", "/api/v1/admin/workflows/" + wfAny, null, admin).body());
            assertThat(wfView.path("steps").get(0).path("approvalMode").asText()).isEqualTo("ANY");
            assertThat(wfView.path("steps").get(0).path("approverUserIds").toString())
                    .contains(String.valueOf(m1.id)).contains(String.valueOf(m2.id));
            long runAny = startRun(admin, wfAny, "报销申请");
            JsonNode waitingAny = awaitRunStatus(admin, runAny, "WAITING_APPROVAL");
            JsonNode approvalAny = waitingAny.path("steps").get(0).path("approval");
            assertThat(waitingAny.path("steps").get(0).path("startedAt").isNull()).isFalse();
            assertThat(approvalAny.path("mode").asText()).isEqualTo("ANY");
            assertThat(approvalAny.path("pendingApproverUserIds").size()).isEqualTo(2);
            assertThat(approvalAny.path("approvedUserIds").size()).isZero();
            assertThat(approvalAny.path("records").size()).isZero();

            assertThat(pendingContains(m1.token, runAny)).isTrue();
            assertThat(pendingContains(m2.token, runAny)).isTrue();
            assertThat(pendingContains(m3.token, runAny)).isFalse();
            // 指定审批人后，不在列表内的 ADMIN 与无关成员均不可审批
            assertThat(decide(admin, "/api/v1/workflow-approvals/" + runAny + "/steps/0/decision", true, "管理员")
                    .statusCode()).isEqualTo(403);
            assertThat(decide(m3.token, "/api/v1/workflow-approvals/" + runAny + "/steps/0/decision", true, null)
                    .statusCode()).isEqualTo(403);
            HttpResponse<String> approvedAny = decide(m1.token,
                    "/api/v1/workflow-approvals/" + runAny + "/steps/0/decision", true, "同意报销");
            assertThat(approvedAny.statusCode()).as(approvedAny.body()).isEqualTo(200);
            JsonNode doneAny = awaitRunStatus(admin, runAny, "COMPLETED");
            JsonNode stepDone = doneAny.path("steps").get(0);
            assertThat(stepDone.path("status").asText()).isEqualTo("COMPLETED");
            assertThat(stepDone.path("approval").path("approvedUserIds").toString()).contains(String.valueOf(m1.id));
            JsonNode recordAny = stepDone.path("approval").path("records").get(0);
            assertThat(recordAny.path("action").asText()).isEqualTo("APPROVE");
            assertThat(recordAny.path("userId").asLong()).isEqualTo(m1.id);
            assertThat(recordAny.path("comment").asText()).isEqualTo("同意报销");
            assertThat(recordAny.path("at").isNull()).isFalse();
            // 已结束后再次审批：当前没有等待审批的步骤
            assertThat(decide(m2.token, "/api/v1/workflow-approvals/" + runAny + "/steps/0/decision", true, null)
                    .statusCode()).isEqualTo(400);

            // 3) 会签（ALL）：逐人累计，全部通过才通过；任一人拒绝即失败并保留意见
            long wfAll = workflowId(admin, "会签审批",
                    List.of(approvalStep("会签审批", "ALL", List.of(m1.id, m2.id), null)));
            workflowIds.add(wfAll);
            long runAllReject = startRun(admin, wfAll, "会签-拒绝");
            awaitRunStatus(admin, runAllReject, "WAITING_APPROVAL");
            HttpResponse<String> firstApprove = decide(m1.token,
                    "/api/v1/workflow-approvals/" + runAllReject + "/steps/0/decision", true, "会签同意");
            assertThat(firstApprove.statusCode()).as(firstApprove.body()).isEqualTo(200);
            JsonNode partial = JSON.readTree(firstApprove.body());
            assertThat(partial.path("status").asText()).isEqualTo("WAITING_APPROVAL");
            assertThat(partial.path("steps").get(0).path("approval").path("approvedUserIds").toString())
                    .contains(String.valueOf(m1.id));
            assertThat(partial.path("steps").get(0).path("approval").path("records").size()).isEqualTo(1);
            // 同一人重复审批被拒
            assertThat(decide(m1.token, "/api/v1/workflow-approvals/" + runAllReject + "/steps/0/decision", true,
                    null).statusCode()).isEqualTo(400);
            // 会签未完成前 m1 仍是待审批（但已通过不计入我的待审批）
            assertThat(pendingContains(m1.token, runAllReject)).isFalse();
            assertThat(pendingContains(m2.token, runAllReject)).isTrue();
            HttpResponse<String> rejected = decide(m2.token,
                    "/api/v1/workflow-approvals/" + runAllReject + "/steps/0/decision", false, "预算不足");
            assertThat(rejected.statusCode()).as(rejected.body()).isEqualTo(200);
            JsonNode failed = JSON.readTree(rejected.body());
            assertThat(failed.path("status").asText()).isEqualTo("FAILED");
            assertThat(failed.path("errorMessage").asText()).contains("审批被拒绝：会签审批：预算不足");
            assertThat(failed.path("steps").get(0).path("status").asText()).isEqualTo("REJECTED");
            assertThat(failed.path("steps").get(0).path("errorMessage").asText()).contains("审批被拒绝：预算不足");
            JsonNode lastReject = failed.path("steps").get(0).path("approval").path("records").get(1);
            assertThat(lastReject.path("action").asText()).isEqualTo("REJECT");
            assertThat(lastReject.path("comment").asText()).isEqualTo("预算不足");

            long runAllPass = startRun(admin, wfAll, "会签-通过");
            awaitRunStatus(admin, runAllPass, "WAITING_APPROVAL");
            assertThat(decide(m1.token, "/api/v1/workflow-approvals/" + runAllPass + "/steps/0/decision", true, null)
                    .statusCode()).isEqualTo(200);
            HttpResponse<String> secondAll = decide(m2.token,
                    "/api/v1/workflow-approvals/" + runAllPass + "/steps/0/decision", true, "同意");
            assertThat(secondAll.statusCode()).as(secondAll.body()).isEqualTo(200);
            JsonNode allDone = awaitRunStatus(admin, runAllPass, "COMPLETED");
            assertThat(allDone.path("steps").get(0).path("approval").path("approvedUserIds").size()).isEqualTo(2);
            assertThat(allDone.path("steps").get(0).path("approval").path("records").size()).isEqualTo(2);

            // 4) 转交：当前审批人转交后由目标用户审批，原审批人与无关成员不可再审批
            long wfTransfer = workflowId(admin, "转交审批",
                    List.of(approvalStep("转交审批", "ANY", List.of(m1.id), null)));
            workflowIds.add(wfTransfer);
            long runT = startRun(admin, wfTransfer, "转交申请");
            awaitRunStatus(admin, runT, "WAITING_APPROVAL");
            assertThat(transfer(m1.token, "/api/v1/workflow-approvals/" + runT + "/steps/0/transfer", m2.id,
                    "请王五处理").statusCode()).isEqualTo(200);
            JsonNode transferred = JSON.readTree(send("GET", "/api/v1/admin/workflow-runs/" + runT, null, admin).body());
            JsonNode tApproval = transferred.path("steps").get(0).path("approval");
            assertThat(tApproval.path("pendingApproverUserIds").toString())
                    .isEqualTo("[" + m2.id + "]");
            JsonNode tRecord = tApproval.path("records").get(0);
            assertThat(tRecord.path("action").asText()).isEqualTo("TRANSFER");
            assertThat(tRecord.path("userId").asLong()).isEqualTo(m1.id);
            assertThat(tRecord.path("toUserId").asLong()).isEqualTo(m2.id);
            assertThat(tRecord.path("comment").asText()).isEqualTo("请王五处理");
            assertThat(pendingContains(m1.token, runT)).isFalse();
            assertThat(pendingContains(m2.token, runT)).isTrue();
            assertThat(decide(m1.token, "/api/v1/workflow-approvals/" + runT + "/steps/0/decision", true, null)
                    .statusCode()).isEqualTo(403);
            HttpResponse<String> transferDone = decide(m2.token,
                    "/api/v1/workflow-approvals/" + runT + "/steps/0/decision", true, "转交后同意");
            assertThat(transferDone.statusCode()).as(transferDone.body()).isEqualTo(200);
            JsonNode tDone = awaitRunStatus(admin, runT, "COMPLETED");
            assertThat(tDone.path("steps").get(0).path("approval").path("records").size()).isEqualTo(2);

            long runT2 = startRun(admin, wfTransfer, "转交校验");
            awaitRunStatus(admin, runT2, "WAITING_APPROVAL");
            assertThat(transfer(m1.token, "/api/v1/workflow-approvals/" + runT2 + "/steps/0/transfer", m1.id, null)
                    .statusCode()).isEqualTo(400);
            assertThat(transfer(m1.token, "/api/v1/workflow-approvals/" + runT2 + "/steps/0/transfer",
                    999999999L, null).statusCode()).isEqualTo(400);
            assertThat(transfer(m2.token, "/api/v1/workflow-approvals/" + runT2 + "/steps/0/transfer", m3.id, null)
                    .statusCode()).isEqualTo(403);

            // 5) 超时自动拒绝：配置 1 分钟，回拨 started_at 后触发扫描；未配置超时的运行不受影响
            long wfTimeout = workflowId(admin, "限时审批",
                    List.of(approvalStep("限时审批", "ANY", List.of(m1.id), 1)));
            workflowIds.add(wfTimeout);
            long runTo = startRun(admin, wfTimeout, "限时申请");
            awaitRunStatus(admin, runTo, "WAITING_APPROVAL");
            jdbcTemplate.update("UPDATE workflow_run_steps SET started_at = DATE_SUB(NOW(3), INTERVAL 2 MINUTE) "
                    + "WHERE run_id = ? AND step_index = 0", runTo);
            assertThat(workflowService.expireOverdueApprovals()).isGreaterThanOrEqualTo(1);
            JsonNode timedOut = JSON.readTree(send("GET", "/api/v1/admin/workflow-runs/" + runTo, null, admin).body());
            assertThat(timedOut.path("status").asText()).isEqualTo("FAILED");
            assertThat(timedOut.path("errorMessage").asText()).contains("审批超时自动拒绝：限时审批");
            assertThat(timedOut.path("steps").get(0).path("status").asText()).isEqualTo("REJECTED");
            assertThat(timedOut.path("steps").get(0).path("errorMessage").asText()).isEqualTo("审批超时自动拒绝");
            JsonNode toRecords = timedOut.path("steps").get(0).path("approval").path("records");
            assertThat(toRecords.get(toRecords.size() - 1).path("action").asText()).isEqualTo("TIMEOUT_REJECT");
            assertThat(decide(m1.token, "/api/v1/workflow-approvals/" + runTo + "/steps/0/decision", true, null)
                    .statusCode()).isEqualTo(400);
            // runT2 未配置超时，扫描后仍等待审批
            assertThat(JSON.readTree(send("GET", "/api/v1/admin/workflow-runs/" + runT2, null, admin).body())
                    .path("status").asText()).isEqualTo("WAITING_APPROVAL");

            // 6) 未指定审批人（旧行为兼容）：任意 ADMIN 可审批，普通成员 403
            long wfLegacy = workflowId(admin, "管理员审批", List.of(approvalStep("管理员审批", null, null, null)));
            workflowIds.add(wfLegacy);
            long runL = startRun(admin, wfLegacy, "管理员兜底申请");
            awaitRunStatus(admin, runL, "WAITING_APPROVAL");
            assertThat(pendingContains(admin, runL)).isTrue();
            assertThat(pendingContains(m3.token, runL)).isFalse();
            assertThat(decide(m3.token, "/api/v1/workflow-approvals/" + runL + "/steps/0/decision", true, null)
                    .statusCode()).isEqualTo(403);
            HttpResponse<String> adminApproved = decide(admin,
                    "/api/v1/admin/workflow-runs/" + runL + "/steps/0/decision", true, "管理员同意");
            assertThat(adminApproved.statusCode()).as(adminApproved.body()).isEqualTo(200);
            assertThat(awaitRunStatus(admin, runL, "COMPLETED").path("status").asText()).isEqualTo("COMPLETED");

            // 7) 审计：审批与转交留痕，审批意见过长 400
            assertThat(decide(m1.token, "/api/v1/workflow-approvals/" + runT2 + "/steps/0/decision", true,
                    "x".repeat(501)).statusCode()).isEqualTo(400);
            long deadline = System.currentTimeMillis() + 5000;
            while (System.currentTimeMillis() < deadline) {
                Long count = jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM audit_logs WHERE action = 'workflow.run.transfer' AND actor_username = ?",
                        Long.class, m1.username);
                if (count != null && count > 0) {
                    break;
                }
                Thread.sleep(100);
            }
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM audit_logs WHERE action = 'workflow.run.transfer' AND actor_username = ?",
                    Long.class, m1.username)).isGreaterThanOrEqualTo(1);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM audit_logs WHERE action = 'workflow.run.decide' AND actor_username = ?",
                    Long.class, m1.username)).isGreaterThanOrEqualTo(1);
        } finally {
            for (Long workflowId : workflowIds) {
                send("DELETE", "/api/v1/admin/workflows/" + workflowId, null, admin);
            }
        }
    }

    private Map<String, Object> approvalStep(String name, String mode, List<Long> approvers, Integer timeoutMinutes) {
        Map<String, Object> step = new LinkedHashMap<>();
        step.put("name", name);
        step.put("type", "approval");
        if (mode != null) {
            step.put("approvalMode", mode);
        }
        if (approvers != null) {
            step.put("approverUserIds", approvers);
        }
        if (timeoutMinutes != null) {
            step.put("timeoutMinutes", timeoutMinutes);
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

    private HttpResponse<String> decide(String token, String path, boolean approve, String comment) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("approve", approve);
        body.put("comment", comment);
        return send("POST", path, body, token);
    }

    private HttpResponse<String> transfer(String token, String path, long toUserId, String comment) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("toUserId", toUserId);
        body.put("comment", comment);
        return send("POST", path, body, token);
    }

    private boolean pendingContains(String token, long runId) throws Exception {
        HttpResponse<String> response = send("GET", "/api/v1/workflow-approvals/pending?page=1&size=50", null, token);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        for (JsonNode item : JSON.readTree(response.body()).path("items")) {
            if (item.path("id").asLong() == runId) {
                return true;
            }
        }
        return false;
    }

    private void updateSettings(String admin, Map<String, Object> values) throws Exception {
        HttpResponse<String> response = send("PUT", "/api/v1/admin/settings", Map.of("values", values), admin);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    }

    private record Member(long id, String username, String token) {}

    private Member createMember(String admin, String displayName) throws Exception {
        String username = "wfappr_" + System.nanoTime();
        HttpResponse<String> created = send("POST", "/api/v1/members", Map.of(
                "username", username, "password", "member-pass-123",
                "displayName", displayName, "role", "MEMBER"), admin);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        long id = JSON.readTree(created.body()).path("id").asLong();
        return new Member(id, username, login(username, "member-pass-123"));
    }

    private String login(String username, String password) throws Exception {
        HttpResponse<String> login = send("POST", "/api/v1/auth/login",
                Map.of("username", username, "password", password), null);
        assertThat(login.statusCode()).as(login.body()).isEqualTo(200);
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
