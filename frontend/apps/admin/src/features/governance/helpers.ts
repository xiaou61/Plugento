import type { GovernanceChangeRequestView, TokenQuotaView } from './types';

export const RISK_OPTIONS = [
  { value: 'LOW', label: '低风险' },
  { value: 'MEDIUM', label: '中风险' },
  { value: 'HIGH', label: '高风险' },
];

export const AUTONOMY_OPTIONS = [
  { value: 'READ_ONLY_AUTO', label: '只读自动（仅可信只读工具自动执行）' },
  { value: 'WRITE_CONFIRM', label: '写操作确认（写操作需确认，高危双人确认）' },
  { value: 'DUAL_CONFIRM', label: '高风险双人确认（普通写自动，高危双人确认）' },
];

export const CHECK_OPTIONS = [
  { value: 'OWNER_MISSING', label: '未指定负责人' },
  { value: 'QUOTA_MISSING', label: '未设 Token 配额' },
  { value: 'COST_BUDGET_MISSING', label: '未设成本预算' },
  { value: 'BROAD_PERMISSION', label: '权限过宽' },
  { value: 'EVAL_UNBOUND', label: '未绑评测' },
  { value: 'STALE_REVIEW', label: '长期未评审' },
];

const RISK_LABELS: Record<string, string> = { LOW: '低风险', MEDIUM: '中风险', HIGH: '高风险' };
const RISK_COLORS: Record<string, string> = { LOW: 'green', MEDIUM: 'gold', HIGH: 'red' };
const AUTONOMY_LABELS: Record<string, string> = {
  READ_ONLY_AUTO: '只读自动',
  WRITE_CONFIRM: '写操作确认',
  DUAL_CONFIRM: '高风险双人确认',
};
const AUTONOMY_COLORS: Record<string, string> = {
  READ_ONLY_AUTO: 'blue',
  WRITE_CONFIRM: 'purple',
  DUAL_CONFIRM: 'magenta',
};
const EVAL_STATUS: Record<string, { label: string; color: string }> = {
  PASSED: { label: '最近评测通过', color: 'green' },
  FAILED: { label: '最近评测未通过', color: 'red' },
  RUNNING: { label: '评测运行中', color: 'blue' },
  NOT_RUN: { label: '评测未运行', color: 'default' },
};

export function riskMeta(level: string) {
  return { label: RISK_LABELS[level] ?? level, color: RISK_COLORS[level] ?? 'default' };
}

export function autonomyMeta(level: string) {
  return { label: AUTONOMY_LABELS[level] ?? level, color: AUTONOMY_COLORS[level] ?? 'default' };
}

export function evalStatusMeta(status: string | null) {
  if (!status) return null;
  return EVAL_STATUS[status] ?? { label: status, color: 'default' };
}

export function formatQuota(quota: TokenQuotaView): string[] {
  if (!quota.configured) return [];
  const labels: Array<[string, number | null]> = [
    ['共享 5h', quota.sharedFiveHourM],
    ['共享周', quota.sharedWeeklyM],
    ['共享月', quota.sharedMonthlyM],
    ['用户 5h', quota.userFiveHourM],
    ['用户周', quota.userWeeklyM],
    ['用户月', quota.userMonthlyM],
  ];
  return labels.filter(([, value]) => value != null && Number(value) > 0).map(([label, value]) => `${label} ${value}M`);
}

/** 治理检查项一键修复的目标路由；返回 null 表示在本页抽屉内处理（治理档案 / 评审）。 */
export function fixLinkFor(fixAction: string, agentId: number): string | null {
  switch (fixAction) {
    case 'AGENT_QUOTA':
      return `/agents?agentId=${agentId}&focus=quota`;
    case 'EDIT_AGENT':
      return `/agents?agentId=${agentId}&focus=edit`;
    case 'CREATE_COST_BUDGET':
      return `/cost?scope=AGENT&targetId=${agentId}`;
    case 'CREATE_EVAL_DATASET':
      return `/eval?agentId=${agentId}`;
    default:
      return null;
  }
}

export function changeStatusMeta(view: Pick<GovernanceChangeRequestView, 'status' | 'workflowRunStatus'>) {
  if (view.status === 'APPROVED') return { label: '已审批并应用', color: 'green' };
  if (view.status === 'REJECTED') return { label: '已驳回', color: 'default' };
  switch (view.workflowRunStatus) {
    case 'COMPLETED':
      return { label: '审批通过，待应用', color: 'cyan' };
    case 'FAILED':
      return { label: '审批被拒绝', color: 'red' };
    case 'CANCELLED':
      return { label: '审批已取消', color: 'default' };
    case 'WAITING_APPROVAL':
      return { label: '等待人工审批', color: 'orange' };
    case 'RUNNING':
    case 'PENDING':
      return { label: '审批进行中', color: 'blue' };
    default:
      return { label: '审批中', color: 'blue' };
  }
}

export function changeSummary(view: GovernanceChangeRequestView): string {
  const parts: string[] = [];
  if (view.proposedOwnerUserId != null) {
    parts.push(
      `负责人 → ${view.proposedOwnerName || (view.proposedOwnerUserId === 0 ? '未指定' : `#${view.proposedOwnerUserId}`)}`,
    );
  }
  if (view.proposedRiskLevel) parts.push(`风险 → ${riskMeta(view.proposedRiskLevel).label}`);
  if (view.proposedAutonomyLevel) parts.push(`自主 → ${autonomyMeta(view.proposedAutonomyLevel).label}`);
  if (view.proposedReviewCycleDays != null) parts.push(`评审周期 → ${view.proposedReviewCycleDays} 天`);
  return parts.join('；');
}
