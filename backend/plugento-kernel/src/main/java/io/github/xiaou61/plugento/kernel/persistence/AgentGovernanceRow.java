package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;

/** 每 Agent 治理元数据（ADR-0105）：负责人、风险等级、自主等级、评审周期与最近评审。 */
public class AgentGovernanceRow {
    public Long id;
    public Long workspaceId;
    public Long agentProfileId;
    public Long ownerUserId;
    public String riskLevel;
    public String autonomyLevel;
    public Integer reviewCycleDays;
    public Instant lastReviewedAt;
    public Long lastReviewedBy;
    public String reviewNote;
    public Instant createdAt;
    public Instant updatedAt;
}
