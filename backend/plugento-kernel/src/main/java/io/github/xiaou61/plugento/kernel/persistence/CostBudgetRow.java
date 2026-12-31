package io.github.xiaou61.plugento.kernel.persistence;

import java.math.BigDecimal;
import java.time.Instant;

public class CostBudgetRow {
    public Long id;
    public Long workspaceId;
    public String scope;
    public Long targetId;
    public String period;
    public BigDecimal limitAmount;
    public Boolean enabled;
    public Long createdBy;
    public Instant createdAt;
    public Instant updatedAt;
}
