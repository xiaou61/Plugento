package io.github.xiaou61.plugento.kernel.application;

import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.eval.EvalApi;
import io.github.xiaou61.plugento.kernel.api.governance.AgentGovernanceApi;
import io.github.xiaou61.plugento.kernel.api.observability.ObservabilityApi;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import io.github.xiaou61.plugento.kernel.api.workflow.WorkflowApi;
import io.github.xiaou61.plugento.kernel.persistence.AgentGovernanceChangeMapper;
import io.github.xiaou61.plugento.kernel.persistence.AgentGovernanceChangeRow;
import io.github.xiaou61.plugento.kernel.persistence.AgentGovernanceMapper;
import io.github.xiaou61.plugento.kernel.persistence.AgentGovernanceRow;
import io.github.xiaou61.plugento.kernel.persistence.AgentProfileMapper;
import io.github.xiaou61.plugento.kernel.persistence.AgentProfileRow;
import io.github.xiaou61.plugento.kernel.persistence.AgentTokenQuotaMapper;
import io.github.xiaou61.plugento.kernel.persistence.AgentTokenQuotaRow;
import io.github.xiaou61.plugento.kernel.persistence.AgentVersionMapper;
import io.github.xiaou61.plugento.kernel.persistence.CostBudgetMapper;
import io.github.xiaou61.plugento.kernel.persistence.CostBudgetRow;
import io.github.xiaou61.plugento.kernel.persistence.SessionMapper;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * Agent 治理中心（ADR-0105）：只聚合既有 Agent / 版本 / Token 配额 / 成本预算 / 评测 / 运行异常 / 工作流审批能力，
 * 新增的仅是每 Agent 治理元数据与变更评审单。
 */
@Service
public class AgentGovernanceService implements AgentGovernanceApi {

    private static final Set<String> RISKS = Set.of(RISK_LOW, RISK_MEDIUM, RISK_HIGH);
    private static final Set<String> AUTONOMIES = Set.of(AUTONOMY_READ_ONLY_AUTO, AUTONOMY_WRITE_CONFIRM,
            AUTONOMY_DUAL_CONFIRM);
    private static final Set<String> CHANGE_STATUSES = Set.of("PENDING", "APPROVED", "REJECTED");
    private static final int ANOMALY_WINDOW_HOURS = 168;
    private static final int MAX_REVIEW_CYCLE_DAYS = 3650;

    private static final Map<String, String> CHECK_LABELS = new LinkedHashMap<>();
    private static final Map<String, String> RISK_LABELS = Map.of(
            RISK_LOW, "低风险", RISK_MEDIUM, "中风险", RISK_HIGH, "高风险");
    private static final Map<String, String> AUTONOMY_LABELS = Map.of(
            AUTONOMY_READ_ONLY_AUTO, "只读自动", AUTONOMY_WRITE_CONFIRM, "写操作确认",
            AUTONOMY_DUAL_CONFIRM, "高风险双人确认");

    static {
        CHECK_LABELS.put(CHECK_OWNER_MISSING, "未指定负责人");
        CHECK_LABELS.put(CHECK_QUOTA_MISSING, "未设 Token 配额");
        CHECK_LABELS.put(CHECK_COST_BUDGET_MISSING, "未设成本预算");
        CHECK_LABELS.put(CHECK_BROAD_PERMISSION, "权限过宽");
        CHECK_LABELS.put(CHECK_EVAL_UNBOUND, "未绑评测");
        CHECK_LABELS.put(CHECK_STALE_REVIEW, "长期未评审");
    }

    private final AgentProfileMapper agentMapper;
    private final AgentVersionMapper versionMapper;
    private final AgentTokenQuotaMapper quotaMapper;
    private final CostBudgetMapper budgetMapper;
    private final AgentGovernanceMapper governanceMapper;
    private final AgentGovernanceChangeMapper changeMapper;
    private final SessionMapper sessionMapper;
    private final PlatformSettingsApi settingsApi;
    private final ObjectProvider<EvalApi> evalApiProvider;
    private final ObjectProvider<ObservabilityApi> observabilityApiProvider;
    private final ObjectProvider<WorkflowApi> workflowApiProvider;

    public AgentGovernanceService(AgentProfileMapper agentMapper, AgentVersionMapper versionMapper,
            AgentTokenQuotaMapper quotaMapper, CostBudgetMapper budgetMapper,
            AgentGovernanceMapper governanceMapper, AgentGovernanceChangeMapper changeMapper,
            SessionMapper sessionMapper, PlatformSettingsApi settingsApi,
            ObjectProvider<EvalApi> evalApiProvider, ObjectProvider<ObservabilityApi> observabilityApiProvider,
            ObjectProvider<WorkflowApi> workflowApiProvider) {
        this.agentMapper = agentMapper;
        this.versionMapper = versionMapper;
        this.quotaMapper = quotaMapper;
        this.budgetMapper = budgetMapper;
        this.governanceMapper = governanceMapper;
        this.changeMapper = changeMapper;
        this.sessionMapper = sessionMapper;
        this.settingsApi = settingsApi;
        this.evalApiProvider = evalApiProvider;
        this.observabilityApiProvider = observabilityApiProvider;
        this.workflowApiProvider = workflowApiProvider;
    }

    // ---------- 列表 / 详情 / 摘要 ----------

    @Override
    public PageResult<GovernanceAgentView> listAgents(long workspaceId, String keyword, String riskLevel,
            String autonomyLevel, String check, PageQuery query) {
        PageQuery page = query == null ? new PageQuery(1, 10) : query;
        String kw = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        String risk = normalizeOptional(riskLevel);
        String autonomy = normalizeOptional(autonomyLevel);
        String checkCode = normalizeOptional(check);
        List<GovernanceAgentView> filtered = buildAll(workspaceId).stream()
                .filter(view -> kw.isEmpty() || view.name().toLowerCase(Locale.ROOT).contains(kw)
                        || (view.ownerName() != null && view.ownerName().toLowerCase(Locale.ROOT).contains(kw)))
                .filter(view -> risk == null || risk.equals(view.riskLevel()))
                .filter(view -> autonomy == null || autonomy.equals(view.autonomyLevel()))
                .filter(view -> checkCode == null || view.checks().stream()
                        .anyMatch(item -> item.code().equals(checkCode)))
                .sorted((a, b) -> {
                    int byChecks = Integer.compare(b.checks().size(), a.checks().size());
                    return byChecks != 0 ? byChecks : Long.compare(a.agentId(), b.agentId());
                })
                .toList();
        return PageResult.slice(filtered, page);
    }

    @Override
    public GovernanceAgentView getAgent(long workspaceId, long agentId) {
        for (GovernanceAgentView view : buildAll(workspaceId)) {
            if (view.agentId() == agentId) {
                return view;
            }
        }
        throw new NotFoundException("Agent 不存在：" + agentId);
    }

    @Override
    public GovernanceCardView card(long workspaceId, long agentId) {
        AgentProfileRow agent = requireAgent(workspaceId, agentId);
        AgentGovernanceRow gov = governanceMapper.findByAgent(workspaceId, agentId).orElse(null);
        return toCard(agent, gov);
    }

    @Override
    public List<GovernanceCardView> cards(long workspaceId) {
        Map<Long, AgentGovernanceRow> governance = governanceMap(workspaceId);
        return agentMapper.listAllByWorkspace(workspaceId).stream()
                .map(agent -> toCard(agent, governance.get(agent.id))).toList();
    }

    @Override
    public GovernanceSummaryView summary(long workspaceId) {
        List<GovernanceAgentView> all = buildAll(workspaceId);
        int governed = (int) all.stream()
                .filter(view -> view.ownerUserId() != null || !RISK_MEDIUM.equals(view.riskLevel())
                        || !AUTONOMY_WRITE_CONFIRM.equals(view.autonomyLevel()))
                .count();
        int highRisk = (int) all.stream().filter(view -> RISK_HIGH.equals(view.riskLevel())).count();
        int staleReview = (int) all.stream().filter(GovernanceAgentView::reviewOverdue).count();
        Map<String, Integer> riskCounts = new LinkedHashMap<>();
        Map<String, Integer> autonomyCounts = new LinkedHashMap<>();
        for (String key : List.of(RISK_LOW, RISK_MEDIUM, RISK_HIGH)) {
            riskCounts.put(key, 0);
        }
        for (String key : List.of(AUTONOMY_READ_ONLY_AUTO, AUTONOMY_WRITE_CONFIRM, AUTONOMY_DUAL_CONFIRM)) {
            autonomyCounts.put(key, 0);
        }
        Map<String, Integer> checkCounts = new LinkedHashMap<>();
        for (String code : CHECK_LABELS.keySet()) {
            checkCounts.put(code, 0);
        }
        int openCheckTotal = 0;
        for (GovernanceAgentView view : all) {
            riskCounts.merge(view.riskLevel(), 1, Integer::sum);
            autonomyCounts.merge(view.autonomyLevel(), 1, Integer::sum);
            for (GovernanceCheckView item : view.checks()) {
                checkCounts.merge(item.code(), 1, Integer::sum);
                openCheckTotal++;
            }
        }
        List<DistributionView> riskList = riskCounts.entrySet().stream()
                .map(entry -> new DistributionView(entry.getKey(), RISK_LABELS.getOrDefault(entry.getKey(), entry.getKey()),
                        entry.getValue()))
                .toList();
        List<DistributionView> autonomyList = autonomyCounts.entrySet().stream()
                .map(entry -> new DistributionView(entry.getKey(),
                        AUTONOMY_LABELS.getOrDefault(entry.getKey(), entry.getKey()), entry.getValue()))
                .toList();
        List<GovernanceCheckStat> checkStats = checkCounts.entrySet().stream()
                .map(entry -> new GovernanceCheckStat(entry.getKey(), CHECK_LABELS.get(entry.getKey()),
                        checkSeverity(entry.getKey()), entry.getValue()))
                .toList();
        int pendingChanges = (int) changeMapper.countByStatus(workspaceId, "PENDING");
        return new GovernanceSummaryView(all.size(), governed, highRisk, riskList, autonomyList, staleReview,
                openCheckTotal, checkStats, pendingChanges, evalEnabled(workspaceId), workflowEnabled(workspaceId));
    }

    // ---------- 治理档案 / 评审 ----------

    @Override
    @Transactional
    public GovernanceAgentView updateProfile(long workspaceId, long actorId, long agentId,
            GovernanceProfileInput input) {
        requireAgent(workspaceId, agentId);
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        Instant now = Instant.now();
        AgentGovernanceRow row = governanceMapper.findByAgent(workspaceId, agentId).orElse(null);
        Map<String, Object> before = row == null ? null : snapshot(row);
        if (row == null) {
            row = newRow(workspaceId, agentId, now);
        } else {
            row.updatedAt = now;
        }
        if (input.ownerUserId() != null) {
            row.ownerUserId = resolveOwner(input.ownerUserId());
        }
        if (input.riskLevel() != null) {
            row.riskLevel = requireRisk(input.riskLevel());
        }
        if (input.autonomyLevel() != null) {
            row.autonomyLevel = requireAutonomy(input.autonomyLevel());
        }
        if (input.reviewCycleDays() != null) {
            row.reviewCycleDays = requireReviewCycle(input.reviewCycleDays());
        }
        saveRow(row, now);
        AuditChanges.record("agentGovernance", before, snapshot(row));
        return getAgent(workspaceId, agentId);
    }

    @Override
    @Transactional
    public GovernanceAgentView recordReview(long workspaceId, long actorId, long agentId, GovernanceReviewInput input) {
        requireAgent(workspaceId, agentId);
        String note = input == null ? null : Utils.trimToNull(input.note());
        if (note != null && note.length() > 500) {
            throw new IllegalArgumentException("评审说明不能超过 500 字符");
        }
        Instant now = Instant.now();
        AgentGovernanceRow row = governanceMapper.findByAgent(workspaceId, agentId).orElse(null);
        Map<String, Object> before = row == null ? null : snapshot(row);
        if (row == null) {
            row = newRow(workspaceId, agentId, now);
        }
        row.lastReviewedAt = now;
        row.lastReviewedBy = actorId;
        row.reviewNote = note;
        row.updatedAt = now;
        saveRow(row, now);
        AuditChanges.record("agentGovernance", before, snapshot(row));
        return getAgent(workspaceId, agentId);
    }

    // ---------- 变更评审（复用工作流审批） ----------

    @Override
    @Transactional
    public GovernanceChangeRequestView createChangeRequest(long workspaceId, long actorId, long agentId,
            GovernanceChangeInput input) {
        AgentProfileRow agent = requireAgent(workspaceId, agentId);
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        if (input.workflowId() == null || input.workflowId() <= 0) {
            throw new IllegalArgumentException("请选择用于变更评审的工作流");
        }
        Map<String, Object> proposed = new LinkedHashMap<>();
        if (input.ownerUserId() != null) {
            // 0 表示清除负责人：保留 0 值以便应用时识别清除动作（null 值会在序列化后无法与「未修改」区分）
            proposed.put("ownerUserId", input.ownerUserId() == 0 ? 0L : resolveOwner(input.ownerUserId()));
        }
        if (input.riskLevel() != null) {
            proposed.put("riskLevel", requireRisk(input.riskLevel()));
        }
        if (input.autonomyLevel() != null) {
            proposed.put("autonomyLevel", requireAutonomy(input.autonomyLevel()));
        }
        if (input.reviewCycleDays() != null) {
            proposed.put("reviewCycleDays", requireReviewCycle(input.reviewCycleDays()));
        }
        if (proposed.isEmpty()) {
            throw new IllegalArgumentException("至少提供一个拟变更字段（负责人 / 风险等级 / 自主等级 / 评审周期）");
        }
        String note = input.note() == null ? null : Utils.trimToNull(input.note());
        if (note != null && note.length() > 500) {
            throw new IllegalArgumentException("评审说明不能超过 500 字符");
        }
        WorkflowApi workflowApi = requireWorkflowApi(workspaceId);
        WorkflowApi.WorkflowView workflow;
        try {
            workflow = workflowApi.getWorkflow(workspaceId, input.workflowId());
        } catch (NotFoundException e) {
            throw new IllegalArgumentException("评审工作流不存在：" + input.workflowId());
        }
        if (!workflow.enabled()) {
            throw new IllegalArgumentException("评审工作流未启用：" + workflow.name());
        }
        boolean hasApproval = workflow.steps().stream()
                .anyMatch(step -> "APPROVAL".equalsIgnoreCase(step.type()));
        if (!hasApproval) {
            throw new IllegalArgumentException("所选工作流不包含审批步骤，不能用于变更评审");
        }
        String proposedJson = Utils.stringifyOrFallback(proposed, "{}");
        String runInput = Utils.truncate("治理变更评审：Agent「" + agent.name + "」（#" + agentId + "）"
                + (note == null ? "" : "\n申请说明：" + note) + "\n拟变更：" + proposedJson, 2000);
        WorkflowApi.WorkflowRunView run = workflowApi.startRun(workspaceId, actorId, workflow.id(), runInput);
        Instant now = Instant.now();
        AgentGovernanceChangeRow row = new AgentGovernanceChangeRow();
        row.workspaceId = workspaceId;
        row.agentProfileId = agentId;
        row.workflowId = workflow.id();
        row.workflowRunId = run.id();
        row.status = "PENDING";
        row.proposedJson = proposedJson;
        row.note = note;
        row.createdBy = actorId;
        row.createdAt = now;
        row.updatedAt = now;
        changeMapper.insert(row);
        AuditChanges.record("agentGovernanceChange", null, changeSnapshot(row));
        return toChangeView(row, agent.name, run);
    }

    @Override
    public PageResult<GovernanceChangeRequestView> listChangeRequests(long workspaceId, Long agentId, String status,
            PageQuery query) {
        PageQuery page = query == null ? new PageQuery(1, 10) : query;
        String normalized = normalizeOptional(status);
        if (normalized != null && !CHANGE_STATUSES.contains(normalized)) {
            throw new IllegalArgumentException("status 只支持 PENDING、APPROVED 或 REJECTED");
        }
        long total = changeMapper.count(workspaceId, agentId, normalized);
        Map<Long, String> names = agentMapper.listAllByWorkspace(workspaceId).stream()
                .collect(Collectors.toMap(row -> row.id, row -> row.name, (a, b) -> a));
        WorkflowApi workflowApi = workflowApi(workspaceId);
        List<GovernanceChangeRequestView> items = new ArrayList<>();
        for (AgentGovernanceChangeRow row : changeMapper.list(workspaceId, agentId, normalized, page.size(),
                page.offset())) {
            WorkflowApi.WorkflowRunView run = null;
            if (workflowApi != null && "PENDING".equals(row.status)) {
                try {
                    run = workflowApi.getRun(workspaceId, row.workflowRunId);
                } catch (RuntimeException ignored) {
                    // 工作流运行缺失时仍返回评审单，仅不显示实时审批进度
                }
            }
            items.add(toChangeView(row, names.getOrDefault(row.agentProfileId, "Agent #" + row.agentProfileId), run));
        }
        return PageResult.of(items, total, page);
    }

    @Override
    @Transactional
    public GovernanceChangeRequestView applyChangeRequest(long workspaceId, long actorId, long requestId) {
        AgentGovernanceChangeRow row = changeMapper.find(requestId, workspaceId)
                .orElseThrow(() -> new NotFoundException("变更评审单不存在：" + requestId));
        if (!"PENDING".equals(row.status)) {
            throw new IllegalArgumentException("变更评审单已处理：" + row.status);
        }
        WorkflowApi workflowApi = requireWorkflowApi(workspaceId);
        WorkflowApi.WorkflowRunView run = workflowApi.getRun(workspaceId, row.workflowRunId);
        if (!"COMPLETED".equals(run.status())) {
            throw new IllegalArgumentException("工作流审批尚未通过（当前状态：" + run.status() + "）");
        }
        Instant now = Instant.now();
        AgentGovernanceRow gov = governanceMapper.findByAgent(workspaceId, row.agentProfileId).orElse(null);
        Map<String, Object> before = gov == null ? null : snapshot(gov);
        if (gov == null) {
            gov = newRow(workspaceId, row.agentProfileId, now);
        }
        JsonNode proposed = readProposed(row.proposedJson);
        if (proposed.has("ownerUserId")) {
            long ownerUserId = proposed.path("ownerUserId").asLong(0);
            gov.ownerUserId = ownerUserId == 0 ? null : resolveOwner(ownerUserId);
        }
        if (proposed.hasNonNull("riskLevel")) {
            gov.riskLevel = requireRisk(proposed.path("riskLevel").asText());
        }
        if (proposed.hasNonNull("autonomyLevel")) {
            gov.autonomyLevel = requireAutonomy(proposed.path("autonomyLevel").asText());
        }
        if (proposed.hasNonNull("reviewCycleDays")) {
            gov.reviewCycleDays = requireReviewCycle(proposed.path("reviewCycleDays").asInt());
        }
        gov.updatedAt = now;
        saveRow(gov, now);
        AuditChanges.record("agentGovernance", before, snapshot(gov));
        int updated = changeMapper.resolve(row.id, workspaceId, "APPROVED", now, actorId, now);
        if (updated == 0) {
            throw new IllegalArgumentException("变更评审单已处理，请刷新后重试");
        }
        row.status = "APPROVED";
        row.resolvedAt = now;
        row.resolvedBy = actorId;
        row.updatedAt = now;
        return toChangeView(row, agentName(workspaceId, row.agentProfileId), run);
    }

    @Override
    @Transactional
    public GovernanceChangeRequestView rejectChangeRequest(long workspaceId, long actorId, long requestId) {
        AgentGovernanceChangeRow row = changeMapper.find(requestId, workspaceId)
                .orElseThrow(() -> new NotFoundException("变更评审单不存在：" + requestId));
        if (!"PENDING".equals(row.status)) {
            throw new IllegalArgumentException("变更评审单已处理：" + row.status);
        }
        WorkflowApi workflowApi = workflowApi(workspaceId);
        WorkflowApi.WorkflowRunView run = null;
        if (workflowApi != null) {
            try {
                run = workflowApi.getRun(workspaceId, row.workflowRunId);
                if (run != null && List.of("PENDING", "RUNNING", "WAITING_APPROVAL").contains(run.status())) {
                    workflowApi.cancelRun(workspaceId, actorId, row.workflowRunId);
                }
            } catch (RuntimeException ignored) {
                // 工作流取消失败不阻断驳回；评审单仍标记为已驳回
            }
        }
        Instant now = Instant.now();
        int updated = changeMapper.resolve(row.id, workspaceId, "REJECTED", now, actorId, now);
        if (updated == 0) {
            throw new IllegalArgumentException("变更评审单已处理，请刷新后重试");
        }
        AuditChanges.record("agentGovernanceChange", changeSnapshot(row), Map.of("status", "REJECTED"));
        row.status = "REJECTED";
        row.resolvedAt = now;
        row.resolvedBy = actorId;
        row.updatedAt = now;
        return toChangeView(row, agentName(workspaceId, row.agentProfileId), run);
    }

    // ---------- ToolGateway 自主等级策略 ----------

    @Override
    public AutonomyDecision policyFor(long workspaceId, Long agentProfileId, boolean readOnly, boolean destructive,
            boolean communityTrust) {
        if (agentProfileId == null) {
            return new AutonomyDecision(false, false, false, null);
        }
        AgentGovernanceRow row = governanceMapper.findByAgent(workspaceId, agentProfileId).orElse(null);
        if (row == null || row.autonomyLevel == null || !AUTONOMIES.contains(row.autonomyLevel)) {
            return new AutonomyDecision(false, false, false, null);
        }
        boolean readOnlyTrusted = readOnly && !communityTrust;
        boolean highRisk = destructive || communityTrust;
        boolean confirm;
        boolean dual;
        switch (row.autonomyLevel) {
            case AUTONOMY_READ_ONLY_AUTO -> {
                // 只读自动：仅可信只读自动执行，其余写操作单人确认
                confirm = !readOnlyTrusted;
                dual = false;
            }
            case AUTONOMY_DUAL_CONFIRM -> {
                // 高风险双人确认：可信普通写操作自动执行，destructive / community 工具需两位不同审批人
                confirm = !readOnlyTrusted && highRisk;
                dual = confirm;
            }
            default -> {
                // WRITE_CONFIRM 写操作确认：非只读一律单人确认，高危（destructive / community）双人确认
                confirm = !readOnlyTrusted;
                dual = confirm && highRisk;
            }
        }
        return new AutonomyDecision(true, confirm, dual, row.autonomyLevel);
    }

    @Override
    public boolean allowsAdminSecondApproval(long workspaceId, Long agentProfileId) {
        if (agentProfileId == null) {
            return false;
        }
        AgentGovernanceRow row = governanceMapper.findByAgent(workspaceId, agentProfileId).orElse(null);
        return row != null && (AUTONOMY_WRITE_CONFIRM.equals(row.autonomyLevel)
                || AUTONOMY_DUAL_CONFIRM.equals(row.autonomyLevel));
    }

    @Override
    @Transactional
    public void cleanupAgent(long workspaceId, long agentId) {
        changeMapper.deleteByAgent(workspaceId, agentId);
        governanceMapper.deleteByAgent(workspaceId, agentId);
    }

    // ---------- 聚合实现 ----------

    private List<GovernanceAgentView> buildAll(long workspaceId) {
        Instant now = Instant.now();
        Map<Long, AgentGovernanceRow> governance = governanceMap(workspaceId);
        Map<Long, List<AgentTokenQuotaRow>> quotas = quotaMapper.listByWorkspace(workspaceId).stream()
                .collect(Collectors.groupingBy(row -> row.agentProfileId));
        Map<Long, Integer> budgetCounts = new HashMap<>();
        for (CostBudgetRow budget : budgetMapper.listByWorkspace(workspaceId)) {
            if ("AGENT".equals(budget.scope) && Boolean.TRUE.equals(budget.enabled) && budget.targetId != null) {
                budgetCounts.merge(budget.targetId, 1, Integer::sum);
            }
        }
        boolean evalEnabled = evalEnabled(workspaceId);
        Map<Long, List<EvalApi.DatasetHealth>> evalByAgent = new HashMap<>();
        if (evalEnabled) {
            EvalApi evalApi = evalApiProvider.getIfAvailable();
            if (evalApi != null) {
                for (EvalApi.DatasetHealth health : evalApi.datasetHealth(workspaceId)) {
                    evalByAgent.computeIfAbsent(health.agentProfileId(), key -> new ArrayList<>()).add(health);
                }
            }
        }
        boolean observabilityEnabled = observabilityEnabled(workspaceId);
        Map<Long, ObservabilityApi.AgentAnomalySummary> anomalies = new HashMap<>();
        if (observabilityEnabled) {
            ObservabilityApi observabilityApi = observabilityApiProvider.getIfAvailable();
            if (observabilityApi != null) {
                anomalies.putAll(observabilityApi.anomaliesByAgent(workspaceId, ANOMALY_WINDOW_HOURS));
            }
        }
        boolean knowledgeEnabled = featureEnabled(workspaceId, "knowledge");
        List<GovernanceAgentView> out = new ArrayList<>();
        for (AgentProfileRow agent : agentMapper.listAllByWorkspace(workspaceId)) {
            AgentGovernanceRow gov = governance.get(agent.id);
            List<AgentTokenQuotaRow> agentQuotas = quotas.getOrDefault(agent.id, List.of());
            TokenQuotaView quota = toQuotaView(agentQuotas);
            int budgetCount = budgetCounts.getOrDefault(agent.id, 0);
            List<EvalApi.DatasetHealth> datasets = evalByAgent.getOrDefault(agent.id, List.of());
            String evalStatus = evalEnabled ? evalStatus(datasets) : null;
            Instant evalAt = evalEnabled ? evalAt(datasets) : null;
            ObservabilityApi.AgentAnomalySummary anomalySummary = anomalies.get(agent.id);
            long anomalyCount = anomalySummary == null ? 0 : anomalySummary.total();
            List<AnomalyBriefView> recent = anomalySummary == null ? List.of()
                    : anomalySummary.recent().stream()
                            .map(item -> new AnomalyBriefView(item.id(), item.runId(), item.rule(), item.severity(),
                                    item.summary(), item.detectedAt()))
                            .toList();
            String risk = gov == null || gov.riskLevel == null ? RISK_MEDIUM : gov.riskLevel;
            String autonomy = gov == null || gov.autonomyLevel == null ? AUTONOMY_WRITE_CONFIRM
                    : gov.autonomyLevel;
            int cycle = gov == null || gov.reviewCycleDays == null ? 90 : gov.reviewCycleDays;
            Instant lastReviewedAt = gov == null ? null : gov.lastReviewedAt;
            Long ownerUserId = gov == null ? null : gov.ownerUserId;
            Long lastReviewedBy = gov == null ? null : gov.lastReviewedBy;
            List<String> pluginKeys = AgentProfileService.parsePluginKeys(agent.pluginKeysJson);
            List<String> knowledgeKeys = AgentProfileService.parseKnowledgeBaseKeys(agent.knowledgeBaseKeysJson);
            boolean stale = lastReviewedAt == null
                    || lastReviewedAt.plusSeconds(cycle * 86400L).isBefore(now);
            Integer daysSince = lastReviewedAt == null ? null
                    : (int) Math.max(0, Duration.between(lastReviewedAt, now).toDays());
            List<GovernanceCheckView> checks = buildChecks(agent, ownerUserId, quota, budgetCount, pluginKeys,
                    knowledgeKeys, knowledgeEnabled, evalEnabled, datasets.size(), lastReviewedAt, stale, cycle);
            out.add(new GovernanceAgentView(
                    agent.id, agent.name,
                    agent.icon == null || agent.icon.isBlank() ? "🤖" : agent.icon,
                    agent.category == null || agent.category.isBlank() ? "通用" : agent.category,
                    Boolean.TRUE.equals(agent.enabled),
                    agent.runtimeKind == null || agent.runtimeKind.isBlank() ? "NATIVE" : agent.runtimeKind,
                    ownerUserId, ownerUserId == null ? null : displayName(ownerUserId),
                    risk, autonomy, cycle, lastReviewedAt, lastReviewedBy,
                    lastReviewedBy == null ? null : displayName(lastReviewedBy),
                    gov == null ? null : gov.reviewNote, stale, daysSince,
                    agent.publishedVersionNo, versionMapper.maxVersionNo(agent.id),
                    agent.canaryVersionNo, agent.canaryPercent == null ? 0 : agent.canaryPercent,
                    pluginKeys != null, pluginKeys == null ? List.of() : List.copyOf(pluginKeys),
                    knowledgeKeys != null, knowledgeKeys == null ? List.of() : List.copyOf(knowledgeKeys),
                    quota, budgetCount, evalEnabled, datasets.size(), evalStatus, evalAt,
                    anomalyCount, recent, List.copyOf(checks)));
        }
        return out;
    }

    private static List<GovernanceCheckView> buildChecks(AgentProfileRow agent, Long ownerUserId,
            TokenQuotaView quota, int budgetCount, List<String> pluginKeys, List<String> knowledgeKeys,
            boolean knowledgeEnabled, boolean evalEnabled, int datasetCount, Instant lastReviewedAt, boolean stale,
            int reviewCycleDays) {
        List<GovernanceCheckView> checks = new ArrayList<>();
        if (ownerUserId == null) {
            checks.add(new GovernanceCheckView(CHECK_OWNER_MISSING, CHECK_LABELS.get(CHECK_OWNER_MISSING), "WARN",
                    "未指定 Agent 负责人（owner）", "EDIT_GOVERNANCE"));
        }
        if (!quota.configured()) {
            checks.add(new GovernanceCheckView(CHECK_QUOTA_MISSING, CHECK_LABELS.get(CHECK_QUOTA_MISSING), "WARN",
                    "未配置 Agent Token 配额（共享与用户默认窗口均未设置）", "AGENT_QUOTA"));
        }
        if (budgetCount == 0) {
            checks.add(new GovernanceCheckView(CHECK_COST_BUDGET_MISSING,
                    CHECK_LABELS.get(CHECK_COST_BUDGET_MISSING), "WARN", "未配置启用的 Agent 级成本预算",
                    "CREATE_COST_BUDGET"));
        }
        boolean broadPlugins = pluginKeys == null;
        boolean broadKnowledge = knowledgeEnabled && knowledgeKeys == null;
        if (broadPlugins || broadKnowledge) {
            String detail = broadPlugins && broadKnowledge ? "插件与知识库权限均未收窄（允许全部已启用项）"
                    : broadPlugins ? "插件权限未收窄（允许全部已启用插件工具）" : "知识库权限未收窄（允许全部已启用知识库）";
            checks.add(new GovernanceCheckView(CHECK_BROAD_PERMISSION, CHECK_LABELS.get(CHECK_BROAD_PERMISSION),
                    "WARN", detail, "EDIT_AGENT"));
        }
        if (evalEnabled && datasetCount == 0) {
            checks.add(new GovernanceCheckView(CHECK_EVAL_UNBOUND, CHECK_LABELS.get(CHECK_EVAL_UNBOUND), "INFO",
                    "未绑定评测集（发布门禁与回归验证缺少依据）", "CREATE_EVAL_DATASET"));
        }
        if (stale) {
            String detail = lastReviewedAt == null ? "尚未进行治理评审"
                    : "距上次评审已超过评审周期 " + reviewCycleDays + " 天";
            checks.add(new GovernanceCheckView(CHECK_STALE_REVIEW, CHECK_LABELS.get(CHECK_STALE_REVIEW), "WARN",
                    detail, "REVIEW_AGENT"));
        }
        return checks;
    }

    private static String evalStatus(List<EvalApi.DatasetHealth> datasets) {
        EvalApi.DatasetHealth latest = null;
        for (EvalApi.DatasetHealth health : datasets) {
            if (health.latestRunStatus() == null) {
                continue;
            }
            if (latest == null || isAfter(health.latestRunAt(), latest.latestRunAt())) {
                latest = health;
            }
        }
        if (latest == null) {
            return "NOT_RUN";
        }
        String status = latest.latestRunStatus();
        if ("COMPLETED".equalsIgnoreCase(status)) {
            Integer total = latest.totalCases();
            Integer passed = latest.passedCases();
            return total != null && total > 0 && passed != null && passed.equals(total) ? "PASSED" : "FAILED";
        }
        if ("FAILED".equalsIgnoreCase(status)) {
            return "FAILED";
        }
        if ("PENDING".equalsIgnoreCase(status) || "RUNNING".equalsIgnoreCase(status)) {
            return "RUNNING";
        }
        return "NOT_RUN";
    }

    private static boolean isAfter(Instant a, Instant b) {
        if (a == null) {
            return false;
        }
        return b == null || a.isAfter(b);
    }

    private static Instant evalAt(List<EvalApi.DatasetHealth> datasets) {
        Instant latest = null;
        for (EvalApi.DatasetHealth health : datasets) {
            if (health.latestRunAt() != null && (latest == null || health.latestRunAt().isAfter(latest))) {
                latest = health.latestRunAt();
            }
        }
        return latest;
    }

    private static TokenQuotaView toQuotaView(List<AgentTokenQuotaRow> rows) {
        BigDecimal[] shared = new BigDecimal[3];
        BigDecimal[] user = new BigDecimal[3];
        for (AgentTokenQuotaRow row : rows) {
            if (row.userId == null || row.userId != 0) {
                continue;
            }
            int index = switch (row.windowType == null ? "" : row.windowType) {
                case "FIVE_HOUR" -> 0;
                case "WEEKLY" -> 1;
                case "MONTHLY" -> 2;
                default -> -1;
            };
            if (index < 0) {
                continue;
            }
            if ("SHARED".equals(row.scope)) {
                shared[index] = row.limitM;
            } else if ("USER".equals(row.scope)) {
                user[index] = row.limitM;
            }
        }
        boolean configured = shared[0] != null || shared[1] != null || shared[2] != null
                || user[0] != null || user[1] != null || user[2] != null;
        return new TokenQuotaView(shared[0], shared[1], shared[2], user[0], user[1], user[2], configured);
    }

    private GovernanceCardView toCard(AgentProfileRow agent, AgentGovernanceRow gov) {
        Long ownerUserId = gov == null ? null : gov.ownerUserId;
        return new GovernanceCardView(agent.id, agent.name, agent.description,
                agent.category == null || agent.category.isBlank() ? "通用" : agent.category,
                ownerUserId, ownerUserId == null ? null : displayName(ownerUserId),
                gov == null || gov.riskLevel == null ? RISK_MEDIUM : gov.riskLevel,
                gov == null || gov.autonomyLevel == null ? AUTONOMY_WRITE_CONFIRM : gov.autonomyLevel,
                gov == null || gov.reviewCycleDays == null ? 90 : gov.reviewCycleDays,
                gov == null ? null : gov.lastReviewedAt,
                AgentProfileService.parsePluginKeys(agent.pluginKeysJson),
                AgentProfileService.parseSkillKeys(agent.skillKeysJson),
                AgentProfileService.parseKnowledgeBaseKeys(agent.knowledgeBaseKeysJson),
                agent.publishedVersionNo);
    }

    private GovernanceChangeRequestView toChangeView(AgentGovernanceChangeRow row, String agentName,
            WorkflowApi.WorkflowRunView run) {
        JsonNode proposed = readProposed(row.proposedJson);
        Long proposedOwner = proposed.hasNonNull("ownerUserId") ? proposed.path("ownerUserId").asLong() : null;
        return new GovernanceChangeRequestView(row.id, row.agentProfileId, agentName, row.workflowId,
                row.workflowRunId, row.status, run == null ? null : run.status(),
                run == null ? null : run.currentStepIndex(), proposedOwner,
                proposedOwner == null ? null : displayName(proposedOwner),
                proposed.hasNonNull("riskLevel") ? proposed.path("riskLevel").asText() : null,
                proposed.hasNonNull("autonomyLevel") ? proposed.path("autonomyLevel").asText() : null,
                proposed.hasNonNull("reviewCycleDays") ? proposed.path("reviewCycleDays").asInt() : null,
                row.note, row.createdBy == null ? 0L : row.createdBy, row.createdAt, row.updatedAt,
                row.resolvedAt, row.resolvedBy);
    }

    private static JsonNode readProposed(String json) {
        try {
            JsonNode node = Utils.jsonMapper().readTree(json == null || json.isBlank() ? "{}" : json);
            return node == null ? Utils.jsonMapper().createObjectNode() : node;
        } catch (RuntimeException e) {
            return Utils.jsonMapper().createObjectNode();
        }
    }

    // ---------- 持久化辅助 ----------

    private Map<Long, AgentGovernanceRow> governanceMap(long workspaceId) {
        Map<Long, AgentGovernanceRow> out = new HashMap<>();
        for (AgentGovernanceRow row : governanceMapper.listByWorkspace(workspaceId)) {
            out.put(row.agentProfileId, row);
        }
        return out;
    }

    private AgentGovernanceRow newRow(long workspaceId, long agentId, Instant now) {
        AgentGovernanceRow row = new AgentGovernanceRow();
        row.workspaceId = workspaceId;
        row.agentProfileId = agentId;
        row.riskLevel = RISK_MEDIUM;
        row.autonomyLevel = AUTONOMY_WRITE_CONFIRM;
        row.reviewCycleDays = 90;
        row.createdAt = now;
        row.updatedAt = now;
        return row;
    }

    private void saveRow(AgentGovernanceRow row, Instant now) {
        row.updatedAt = now;
        if (row.id == null) {
            governanceMapper.insert(row);
        } else {
            governanceMapper.update(row);
        }
    }

    private AgentProfileRow requireAgent(long workspaceId, long agentId) {
        return agentMapper.findById(agentId, workspaceId)
                .orElseThrow(() -> new NotFoundException("Agent 不存在：" + agentId));
    }

    private String agentName(long workspaceId, long agentId) {
        return agentMapper.findById(agentId, workspaceId).map(row -> row.name).orElse("Agent #" + agentId);
    }

    private String displayName(long userId) {
        try {
            return sessionMapper.findUserDisplayName(userId);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private Long resolveOwner(long ownerUserId) {
        if (ownerUserId == 0) {
            return null;
        }
        if (ownerUserId < 0) {
            throw new IllegalArgumentException("负责人用户 ID 不合法");
        }
        if (displayName(ownerUserId) == null) {
            throw new IllegalArgumentException("负责人用户不存在：" + ownerUserId);
        }
        return ownerUserId;
    }

    private static String requireRisk(String raw) {
        String value = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (!RISKS.contains(value)) {
            throw new IllegalArgumentException("风险等级只支持 LOW、MEDIUM、HIGH");
        }
        return value;
    }

    private static String requireAutonomy(String raw) {
        String value = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (!AUTONOMIES.contains(value)) {
            throw new IllegalArgumentException("自主等级只支持 READ_ONLY_AUTO、WRITE_CONFIRM、DUAL_CONFIRM");
        }
        return value;
    }

    private static int requireReviewCycle(int days) {
        if (days < 1 || days > MAX_REVIEW_CYCLE_DAYS) {
            throw new IllegalArgumentException("评审周期需在 1~" + MAX_REVIEW_CYCLE_DAYS + " 天之间");
        }
        return days;
    }

    private static String checkSeverity(String code) {
        return CHECK_EVAL_UNBOUND.equals(code) ? "INFO" : "WARN";
    }

    private static String normalizeOptional(String value) {
        return value == null || value.isBlank() ? null : value.trim().toUpperCase(Locale.ROOT);
    }

    private static Map<String, Object> snapshot(AgentGovernanceRow row) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("ownerUserId", row.ownerUserId);
        map.put("riskLevel", row.riskLevel);
        map.put("autonomyLevel", row.autonomyLevel);
        map.put("reviewCycleDays", row.reviewCycleDays);
        map.put("lastReviewedAt", row.lastReviewedAt);
        map.put("lastReviewedBy", row.lastReviewedBy);
        map.put("reviewNote", row.reviewNote);
        return map;
    }

    private static Map<String, Object> changeSnapshot(AgentGovernanceChangeRow row) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("agentProfileId", row.agentProfileId);
        map.put("workflowId", row.workflowId);
        map.put("workflowRunId", row.workflowRunId);
        map.put("status", row.status);
        map.put("proposedJson", row.proposedJson);
        map.put("note", row.note);
        return map;
    }

    private boolean featureEnabled(long workspaceId, String moduleId) {
        try {
            return settingsApi.isFeatureEnabled(workspaceId, moduleId);
        } catch (RuntimeException e) {
            return false;
        }
    }

    private boolean evalEnabled(long workspaceId) {
        return featureEnabled(workspaceId, "eval");
    }

    private boolean observabilityEnabled(long workspaceId) {
        return featureEnabled(workspaceId, "observability");
    }

    private boolean workflowEnabled(long workspaceId) {
        return featureEnabled(workspaceId, "workflow") && workflowApiProvider.getIfAvailable() != null;
    }

    private WorkflowApi workflowApi(long workspaceId) {
        if (!workflowEnabled(workspaceId)) {
            return null;
        }
        return workflowApiProvider.getIfAvailable();
    }

    private WorkflowApi requireWorkflowApi(long workspaceId) {
        if (!featureEnabled(workspaceId, "workflow")) {
            throw new IllegalArgumentException("变更评审复用工作流审批，请先在系统设置中启用工作流模块");
        }
        WorkflowApi api = workflowApiProvider.getIfAvailable();
        if (api == null) {
            throw new IllegalArgumentException("工作流模块未装配，无法发起变更评审");
        }
        return api;
    }
}
