package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;

/** agent_auth_policies 行（ADR-0104）：按次授权策略，命中工具调用时要求逐次人工确认。 */
public class AgentAuthPolicyRow {
    public Long id;
    public Long workspaceId;
    public String name;
    public String toolPattern;
    public Long agentProfileId;
    public Boolean enabled;
    public Long createdBy;
    public Instant createdAt;
    public Instant updatedAt;
}
