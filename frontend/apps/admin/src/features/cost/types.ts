export type ModelPriceView = {
  id: number;
  modelPattern: string;
  inputPricePerM: number;
  outputPricePerM: number;
  cachedInputPricePerM: number;
  currency: string;
  enabled: boolean;
  createdAt: string;
  updatedAt: string;
};

export type ModelPriceForm = {
  modelPattern: string;
  inputPricePerM: number;
  outputPricePerM: number;
  cachedInputPricePerM?: number;
  currency: string;
  enabled: boolean;
};

export type CostBudgetView = {
  id: number;
  scope: 'WORKSPACE' | 'AGENT' | 'USER' | string;
  targetId: number;
  period: 'DAILY' | 'MONTHLY' | string;
  limitAmount: number;
  enabled: boolean;
  createdBy: number;
  createdAt: string;
  updatedAt: string;
};

export type CostBudgetForm = {
  scope: string;
  targetId?: number | null;
  period: string;
  limitAmount: number;
  enabled: boolean;
};

export type BudgetStatusView = {
  id: number;
  scope: string;
  targetId: number;
  targetName: string;
  period: string;
  limitAmount: number;
  usedAmount: number;
  usedPercent: number;
  exceeded: boolean;
  periodStart: string;
  periodEnd: string;
};

export type ModelCostStat = {
  model: string;
  requests: number;
  promptTokens: number;
  completionTokens: number;
  cachedTokens: number;
  costAmount: number;
  currency: string;
};

export type CostBreakdownRow = {
  id: number | null;
  name: string;
  requests: number;
  promptTokens: number;
  completionTokens: number;
  cachedTokens: number;
  costAmount: number;
};

export type CostReportView = {
  days: number;
  from: string;
  to: string;
  totalCost: number;
  currency: string;
  requests: number;
  promptTokens: number;
  completionTokens: number;
  cachedTokens: number;
  byModel: ModelCostStat[];
  byAgent: CostBreakdownRow[];
  byUser: CostBreakdownRow[];
};
