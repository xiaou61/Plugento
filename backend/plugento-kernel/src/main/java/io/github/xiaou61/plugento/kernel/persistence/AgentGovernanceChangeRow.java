package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;

/** Agent 治理变更评审单（ADR-0105）：关联工作流审批运行，审批通过后显式应用拟变更字段。 */
public class AgentGovernanceChangeRow {
    public Long id;
    public Long workspaceId;
    public Long agentProfileId;
    public Long workflowId;
    public Long workflowRunId;
    public String status;
    public String proposedJson;
    public String note;
    public Long createdBy;
    public Instant createdAt;
    public Instant updatedAt;
    public Instant resolvedAt;
    public Long resolvedBy;
}
