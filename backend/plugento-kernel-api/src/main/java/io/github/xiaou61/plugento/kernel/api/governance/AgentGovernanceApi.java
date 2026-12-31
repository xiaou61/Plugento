package io.github.xiaou61.plugento.kernel.api.governance;

import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Agent 治理中心端口（ADR-0105）：复用既有 ACL / 配额 / 成本预算 / 版本 / 评测 / 运行异常 / 审计能力，
 * 只新增每个 Agent 的治理元数据（负责人、风险等级、自主等级、评审周期、最近评审）与变更评审单。
 * 自主等级映射到 ToolGateway 策略：READ_ONLY_AUTO（只读自动）/ WRITE_CONFIRM（写操作确认）/
 * DUAL_CONFIRM（高风险双人确认）。变更评审复用工作流审批（WorkflowApi），通过后显式应用。
 */
public interface AgentGovernanceApi {

    String RISK_LOW = "LOW";
    String RISK_MEDIUM = "MEDIUM";
    String RISK_HIGH = "HIGH";

    String AUTONOMY_READ_ONLY_AUTO = "READ_ONLY_AUTO";
    String AUTONOMY_WRITE_CONFIRM = "WRITE_CONFIRM";
    String AUTONOMY_DUAL_CONFIRM = "DUAL_CONFIRM";

    String CHECK_OWNER_MISSING = "OWNER_MISSING";
    String CHECK_QUOTA_MISSING = "QUOTA_MISSING";
    String CHECK_COST_BUDGET_MISSING = "COST_BUDGET_MISSING";
    String CHECK_BROAD_PERMISSION = "BROAD_PERMISSION";
    String CHECK_EVAL_UNBOUND = "EVAL_UNBOUND";
    String CHECK_STALE_REVIEW = "STALE_REVIEW";

    /** 治理检查项（fixAction ∈ EDIT_GOVERNANCE / AGENT_QUOTA / CREATE_COST_BUDGET / EDIT_AGENT / CREATE_EVAL_DATASET / REVIEW_AGENT）。 */
    record GovernanceCheckView(String code, String label, String severity, String detail, String fixAction) {}

    /** Agent Token 配额摘要（与 AgentProfileApi.AgentQuotaView 同源；configured 表示任一项已配置）。 */
    record TokenQuotaView(BigDecimal sharedFiveHourM, BigDecimal sharedWeeklyM, BigDecimal sharedMonthlyM,
            BigDecimal userFiveHourM, BigDecimal userWeeklyM, BigDecimal userMonthlyM, boolean configured) {}

    record AnomalyBriefView(long id, long runId, String rule, String severity, String summary, Instant detectedAt) {}

    /** 治理中心 Agent 行：治理元数据 + 既有版本 / 工具 / 知识库 / 配额 / 预算 / 评测 / 异常 / 检查项聚合。 */
    record GovernanceAgentView(long agentId, String name, String icon, String category, boolean enabled,
            String runtimeKind, Long ownerUserId, String ownerName, String riskLevel, String autonomyLevel,
            int reviewCycleDays, Instant lastReviewedAt, Long lastReviewedBy, String lastReviewedByName,
            String reviewNote, boolean reviewOverdue, Integer daysSinceReview,
            Integer publishedVersionNo, int latestVersionNo, Integer canaryVersionNo, int canaryPercent,
            boolean pluginScopeRestricted, List<String> pluginKeys, boolean knowledgeScopeRestricted,
            List<String> knowledgeBaseKeys, TokenQuotaView quota, int costBudgetCount, boolean evalEnabled,
            int evalDatasetCount, String latestEvalStatus, Instant latestEvalAt,
            long recentAnomalyCount, List<AnomalyBriefView> recentAnomalies,
            List<GovernanceCheckView> checks) {}

    /**
     * 可被 R2-1 Agent Card / R2-6 Agent 身份复用的治理元数据卡片：不重复建表，
     * 统一从 agent_governance_profiles + agent_profiles 聚合（负责人 / 风险 / 自主等级 / 评审 / 边界）。
     */
    record GovernanceCardView(long agentId, String name, String description, String category,
            Long ownerUserId, String ownerName, String riskLevel, String autonomyLevel, int reviewCycleDays,
            Instant lastReviewedAt, List<String> pluginKeys, List<String> skillKeys,
            List<String> knowledgeBaseKeys, Integer publishedVersionNo) {}

    record GovernanceCheckStat(String code, String label, String severity, int count) {}

    record DistributionView(String key, String label, int count) {}

    record GovernanceSummaryView(int agentCount, int governedCount, int highRiskCount,
            List<DistributionView> riskCounts, List<DistributionView> autonomyCounts,
            int staleReviewCount, int openCheckTotal, List<GovernanceCheckStat> checkStats,
            int pendingChangeRequests, boolean evalEnabled, boolean workflowEnabled) {}

    /** 治理档案更新（PATCH 语义：null 字段保持不变；ownerUserId=0 表示清除负责人）。 */
    record GovernanceProfileInput(Long ownerUserId, String riskLevel, String autonomyLevel,
            Integer reviewCycleDays) {}

    record GovernanceReviewInput(String note) {}

    /** 变更评审提交：至少提供一个拟变更字段；ownerUserId=0 表示清除负责人，null 保持不变。 */
    record GovernanceChangeInput(Long workflowId, String note, Long ownerUserId, String riskLevel,
            String autonomyLevel, Integer reviewCycleDays) {}

    /** 变更评审单；workflowRunStatus/currentStepIndex 读取时从工作流模块实时查询，不落库。 */
    record GovernanceChangeRequestView(long id, long agentId, String agentName, long workflowId,
            long workflowRunId, String status, String workflowRunStatus, Integer currentStepIndex,
            Long proposedOwnerUserId, String proposedOwnerName, String proposedRiskLevel,
            String proposedAutonomyLevel, Integer proposedReviewCycleDays, String note, long createdBy,
            Instant createdAt, Instant updatedAt, Instant resolvedAt, Long resolvedBy) {}

    /**
     * 工具网关自主等级决策：governed=false 时沿用工作区 POLICY 槽位（向后兼容）；
     * governed=true 时 confirmRequired 是否需要人工确认，dualConfirm 是否需要两位不同用户确认。
     */
    record AutonomyDecision(boolean governed, boolean confirmRequired, boolean dualConfirm, String autonomyLevel) {}

    PageResult<GovernanceAgentView> listAgents(long workspaceId, String keyword, String riskLevel,
            String autonomyLevel, String check, PageQuery query);

    GovernanceAgentView getAgent(long workspaceId, long agentId);

    /** 共享治理元数据卡片（R2-1 Agent Card / R2-6 身份复用）。 */
    GovernanceCardView card(long workspaceId, long agentId);

    List<GovernanceCardView> cards(long workspaceId);

    GovernanceSummaryView summary(long workspaceId);

    GovernanceAgentView updateProfile(long workspaceId, long actorId, long agentId, GovernanceProfileInput input);

    GovernanceAgentView recordReview(long workspaceId, long actorId, long agentId, GovernanceReviewInput input);

    GovernanceChangeRequestView createChangeRequest(long workspaceId, long actorId, long agentId,
            GovernanceChangeInput input);

    PageResult<GovernanceChangeRequestView> listChangeRequests(long workspaceId, Long agentId, String status,
            PageQuery query);

    GovernanceChangeRequestView applyChangeRequest(long workspaceId, long actorId, long requestId);

    GovernanceChangeRequestView rejectChangeRequest(long workspaceId, long actorId, long requestId);

    /** 工具网关调用前判定自主等级策略（READ_ONLY_AUTO / WRITE_CONFIRM / DUAL_CONFIRM）。 */
    AutonomyDecision policyFor(long workspaceId, Long agentProfileId, boolean readOnly, boolean destructive,
            boolean communityTrust);

    /** 该 Agent 是否允许工作区 ADMIN 在非会话成员时作为第二审批人确认高危工具调用（WRITE_CONFIRM / DUAL_CONFIRM）。 */
    boolean allowsAdminSecondApproval(long workspaceId, Long agentProfileId);

    /** Agent 删除时清理其治理档案与评审单（由 AgentProfileService 调用）。 */
    void cleanupAgent(long workspaceId, long agentId);
}
