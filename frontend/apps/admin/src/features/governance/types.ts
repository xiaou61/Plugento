export type GovernanceCheckView = {
  code: string;
  label: string;
  severity: string;
  detail: string;
  fixAction: string;
};

export type TokenQuotaView = {
  sharedFiveHourM: number | null;
  sharedWeeklyM: number | null;
  sharedMonthlyM: number | null;
  userFiveHourM: number | null;
  userWeeklyM: number | null;
  userMonthlyM: number | null;
  configured: boolean;
};

export type AnomalyBriefView = {
  id: number;
  runId: number;
  rule: string;
  severity: string;
  summary: string;
  detectedAt: string;
};

export type GovernanceAgentView = {
  agentId: number;
  name: string;
  icon: string;
  category: string;
  enabled: boolean;
  runtimeKind: string;
  ownerUserId: number | null;
  ownerName: string | null;
  riskLevel: string;
  autonomyLevel: string;
  reviewCycleDays: number;
  lastReviewedAt: string | null;
  lastReviewedBy: number | null;
  lastReviewedByName: string | null;
  reviewNote: string | null;
  reviewOverdue: boolean;
  daysSinceReview: number | null;
  publishedVersionNo: number | null;
  latestVersionNo: number;
  canaryVersionNo: number | null;
  canaryPercent: number;
  pluginScopeRestricted: boolean;
  pluginKeys: string[];
  knowledgeScopeRestricted: boolean;
  knowledgeBaseKeys: string[];
  quota: TokenQuotaView;
  costBudgetCount: number;
  evalEnabled: boolean;
  evalDatasetCount: number;
  latestEvalStatus: string | null;
  latestEvalAt: string | null;
  recentAnomalyCount: number;
  recentAnomalies: AnomalyBriefView[];
  checks: GovernanceCheckView[];
};

export type DistributionView = { key: string; label: string; count: number };

export type GovernanceCheckStat = {
  code: string;
  label: string;
  severity: string;
  count: number;
};

export type GovernanceSummaryView = {
  agentCount: number;
  governedCount: number;
  highRiskCount: number;
  riskCounts: DistributionView[];
  autonomyCounts: DistributionView[];
  staleReviewCount: number;
  openCheckTotal: number;
  checkStats: GovernanceCheckStat[];
  pendingChangeRequests: number;
  evalEnabled: boolean;
  workflowEnabled: boolean;
};

export type GovernanceProfileInput = {
  ownerUserId?: number | null;
  riskLevel?: string;
  autonomyLevel?: string;
  reviewCycleDays?: number;
};

export type GovernanceReviewInput = { note?: string };

export type GovernanceChangeInput = {
  workflowId: number;
  note?: string;
  ownerUserId?: number | null;
  riskLevel?: string;
  autonomyLevel?: string;
  reviewCycleDays?: number;
};

export type GovernanceChangeRequestView = {
  id: number;
  agentId: number;
  agentName: string;
  workflowId: number;
  workflowRunId: number;
  status: string;
  workflowRunStatus: string | null;
  currentStepIndex: number | null;
  proposedOwnerUserId: number | null;
  proposedOwnerName: string | null;
  proposedRiskLevel: string | null;
  proposedAutonomyLevel: string | null;
  proposedReviewCycleDays: number | null;
  note: string | null;
  createdBy: number;
  createdAt: string;
  updatedAt: string;
  resolvedAt: string | null;
  resolvedBy: number | null;
};

export type WorkflowOption = {
  id: number;
  name: string;
  enabled: boolean;
  steps: Array<{ type: string; name: string }>;
};

export type MemberOption = { id: number; username: string; displayName: string };
