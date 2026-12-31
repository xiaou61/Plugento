import { api, type PageResult } from '@plugento/core';
import type {
  BudgetStatusView,
  CostBudgetForm,
  CostBudgetView,
  CostReportView,
  ModelPriceForm,
  ModelPriceView,
} from './types';

export const costApi = {
  report(days: number): Promise<CostReportView> {
    return api.get<CostReportView>(`/api/v1/admin/cost/report?days=${days}`);
  },
  listPrices(): Promise<PageResult<ModelPriceView>> {
    return api.get<PageResult<ModelPriceView>>('/api/v1/admin/cost/prices?page=1&size=100');
  },
  createPrice(input: ModelPriceForm): Promise<ModelPriceView> {
    return api.post<ModelPriceView>('/api/v1/admin/cost/prices', input);
  },
  updatePrice(id: number, input: ModelPriceForm): Promise<ModelPriceView> {
    return api.put<ModelPriceView>(`/api/v1/admin/cost/prices/${id}`, input);
  },
  removePrice(id: number): Promise<void> {
    return api.delete<void>(`/api/v1/admin/cost/prices/${id}`);
  },
  listBudgets(): Promise<PageResult<CostBudgetView>> {
    return api.get<PageResult<CostBudgetView>>('/api/v1/admin/cost/budgets?page=1&size=100');
  },
  budgetStatuses(): Promise<BudgetStatusView[]> {
    return api.get<BudgetStatusView[]>('/api/v1/admin/cost/budgets/status');
  },
  createBudget(input: CostBudgetForm): Promise<CostBudgetView> {
    return api.post<CostBudgetView>('/api/v1/admin/cost/budgets', input);
  },
  updateBudget(id: number, input: CostBudgetForm): Promise<CostBudgetView> {
    return api.put<CostBudgetView>(`/api/v1/admin/cost/budgets/${id}`, input);
  },
  removeBudget(id: number): Promise<void> {
    return api.delete<void>(`/api/v1/admin/cost/budgets/${id}`);
  },
};
