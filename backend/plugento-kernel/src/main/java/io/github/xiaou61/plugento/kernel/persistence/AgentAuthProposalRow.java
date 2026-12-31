package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;

/** agent_auth_proposals 行（ADR-0104）：按次授权提案与一次性令牌（只存哈希与前缀）。 */
public class AgentAuthProposalRow {
    public Long id;
    public Long workspaceId;
    public Long runId;
    public Long sessionId;
    public Long stepId;
    public Long agentProfileId;
    public Long userId;
    public String toolName;
    public String operationSummary;
    public String argumentsHash;
    public String argumentsSummary;
    public String status;
    public String delegationJson;
    public String tokenHash;
    public String tokenPrefix;
    public Instant tokenExpiresAt;
    public Long decidedBy;
    public Instant decidedAt;
    public Instant consumedAt;
    public Instant expiresAt;
    public Instant createdAt;
}
