package io.github.xiaou61.plugento.kernel.persistence;

import java.math.BigDecimal;
import java.time.Instant;

public class AgentTokenQuotaRow {
    public Long id;
    public Long workspaceId;
    public Long agentProfileId;
    public String scope;
    public Long userId;
    public String windowType;
    public BigDecimal limitM;
    public Instant createdAt;
    public Instant updatedAt;
}
