package io.github.xiaou61.plugento.kernel.api.admin;

import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * 成本与配额治理（Cost Guard，ADR-0093）：模型单价表、成本预算（工作区/Agent/用户 × 日/月）、
 * 成本归因报表（按模型/Agent/用户）与运行前预算拦截。
 */
public interface CostAdminApi {

    record ModelPriceView(long id, String modelPattern, BigDecimal inputPricePerM, BigDecimal outputPricePerM,
            BigDecimal cachedInputPricePerM, String currency, boolean enabled, Instant createdAt,
            Instant updatedAt) {}

    record ModelPriceInput(String modelPattern, BigDecimal inputPricePerM, BigDecimal outputPricePerM,
            BigDecimal cachedInputPricePerM, String currency, Boolean enabled) {}

    record BudgetView(long id, String scope, long targetId, String period, BigDecimal limitAmount,
            boolean enabled, long createdBy, Instant createdAt, Instant updatedAt) {}

    record BudgetInput(String scope, Long targetId, String period, BigDecimal limitAmount, Boolean enabled) {}

    record BudgetStatusView(long id, String scope, long targetId, String targetName, String period,
            BigDecimal limitAmount, BigDecimal usedAmount, int usedPercent, boolean exceeded,
            Instant periodStart, Instant periodEnd) {}

    record ModelCostStat(String model, long requests, long promptTokens, long completionTokens,
            long cachedTokens, BigDecimal costAmount, String currency) {}

    record CostBreakdownRow(Long id, String name, long requests, long promptTokens, long completionTokens,
            long cachedTokens, BigDecimal costAmount) {}

    record CostReportView(int days, Instant from, Instant to, BigDecimal totalCost, String currency,
            long requests, long promptTokens, long completionTokens, long cachedTokens,
            List<ModelCostStat> byModel, List<CostBreakdownRow> byAgent, List<CostBreakdownRow> byUser) {}

    PageResult<ModelPriceView> listPrices(long workspaceId, PageQuery query);

    ModelPriceView createPrice(long workspaceId, ModelPriceInput input);

    ModelPriceView updatePrice(long workspaceId, long id, ModelPriceInput input);

    void deletePrice(long workspaceId, long id);

    PageResult<BudgetView> listBudgets(long workspaceId, PageQuery query);

    BudgetView createBudget(long workspaceId, long userId, BudgetInput input);

    BudgetView updateBudget(long workspaceId, long id, BudgetInput input);

    void deleteBudget(long workspaceId, long id);

    List<BudgetStatusView> listBudgetStatuses(long workspaceId);

    CostReportView report(long workspaceId, int days);
}
