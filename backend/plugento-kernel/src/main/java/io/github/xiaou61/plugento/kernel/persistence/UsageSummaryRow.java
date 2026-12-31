package io.github.xiaou61.plugento.kernel.persistence;

import java.math.BigDecimal;

public class UsageSummaryRow {
    public Long requests;
    public Long promptTokens;
    public Long completionTokens;
    public Long cachedTokens;
    public BigDecimal totalCost;
    public Double avgLatencyMs;
}
