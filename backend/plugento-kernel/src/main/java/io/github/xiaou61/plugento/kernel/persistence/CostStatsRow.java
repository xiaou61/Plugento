package io.github.xiaou61.plugento.kernel.persistence;

import java.math.BigDecimal;

/** 成本报表聚合行（按模型 / Agent / 用户）。 */
public class CostStatsRow {
    public Long groupId;
    public String groupName;
    public Long requests;
    public Long promptTokens;
    public Long completionTokens;
    public Long cachedTokens;
    public BigDecimal costAmount;
}
