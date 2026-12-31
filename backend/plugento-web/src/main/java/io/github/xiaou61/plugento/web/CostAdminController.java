package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.kernel.api.admin.CostAdminApi;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 管理端成本与配额治理接口（ADR-0093）：模型单价、成本预算、预算状态与成本归因报表。 */
@RestController
@RequestMapping("/api/v1/admin/cost")
public class CostAdminController {

    private final CostAdminApi costApi;

    public CostAdminController(CostAdminApi costApi) {
        this.costApi = costApi;
    }

    @GetMapping("/prices")
    public PageResult<CostAdminApi.ModelPriceView> listPrices(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return costApi.listPrices(user.workspaceId(), new PageQuery(page, size));
    }

    @AuditAction(action = "model-price.create", description = "新建模型单价", targetType = "model-price")
    @PostMapping("/prices")
    public CostAdminApi.ModelPriceView createPrice(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody CostAdminApi.ModelPriceInput input,
            HttpServletRequest http) {
        CostAdminApi.ModelPriceView view = costApi.createPrice(user.workspaceId(), input);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(view.id()));
        return view;
    }

    @AuditAction(action = "model-price.update", description = "修改模型单价", targetType = "model-price")
    @PutMapping("/prices/{id}")
    public CostAdminApi.ModelPriceView updatePrice(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @RequestBody CostAdminApi.ModelPriceInput input,
            HttpServletRequest http) {
        CostAdminApi.ModelPriceView view = costApi.updatePrice(user.workspaceId(), id, input);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(view.id()));
        return view;
    }

    @AuditAction(action = "model-price.delete", description = "删除模型单价", targetType = "model-price")
    @DeleteMapping("/prices/{id}")
    public void deletePrice(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            HttpServletRequest http) {
        costApi.deletePrice(user.workspaceId(), id);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
    }

    @GetMapping("/budgets")
    public PageResult<CostAdminApi.BudgetView> listBudgets(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "50") int size) {
        return costApi.listBudgets(user.workspaceId(), new PageQuery(page, size));
    }

    @AuditAction(action = "cost-budget.create", description = "新建成本预算", targetType = "cost-budget")
    @PostMapping("/budgets")
    public CostAdminApi.BudgetView createBudget(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody CostAdminApi.BudgetInput input,
            HttpServletRequest http) {
        CostAdminApi.BudgetView view = costApi.createBudget(user.workspaceId(), user.userId(), input);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(view.id()));
        return view;
    }

    @AuditAction(action = "cost-budget.update", description = "修改成本预算", targetType = "cost-budget")
    @PutMapping("/budgets/{id}")
    public CostAdminApi.BudgetView updateBudget(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @RequestBody CostAdminApi.BudgetInput input,
            HttpServletRequest http) {
        CostAdminApi.BudgetView view = costApi.updateBudget(user.workspaceId(), id, input);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(view.id()));
        return view;
    }

    @AuditAction(action = "cost-budget.delete", description = "删除成本预算", targetType = "cost-budget")
    @DeleteMapping("/budgets/{id}")
    public void deleteBudget(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            HttpServletRequest http) {
        costApi.deleteBudget(user.workspaceId(), id);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
    }

    @GetMapping("/budgets/status")
    public List<CostAdminApi.BudgetStatusView> budgetStatuses(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user) {
        return costApi.listBudgetStatuses(user.workspaceId());
    }

    @GetMapping("/report")
    public CostAdminApi.CostReportView report(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(defaultValue = "30") int days) {
        return costApi.report(user.workspaceId(), days);
    }
}
