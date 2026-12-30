import type { ApprovalRecordView, ApprovalRunView, ApprovalStepView } from './types';

const ACTION_LABELS: Record<string, string> = {
  APPROVE: '同意',
  REJECT: '拒绝',
  TRANSFER: '转交',
  TIMEOUT_REJECT: '超时拒绝',
  ESCALATE: '超时前提醒',
};

export function formatApprovalTime(value?: string | null): string {
  if (!value) return '—';
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString();
}

export function formatApprovalRecord(record: ApprovalRecordView): string {
  const label = ACTION_LABELS[record.action] ?? record.action;
  const target = record.toUserId != null ? ` → #${record.toUserId}` : '';
  const comment = record.comment ? `：${record.comment}` : '';
  return `#${record.userId} ${label}${target}${comment}`;
}

export function approvalModeLabel(mode?: string | null): string {
  return mode === 'ALL' ? '会签' : '或签';
}

export function approvalTimeoutText(step?: ApprovalStepView): string {
  const timeout = step?.approval?.timeoutMinutes;
  if (!step || timeout == null) return '不限时';
  const deadline = step.startedAt ? new Date(new Date(step.startedAt).getTime() + timeout * 60_000) : null;
  return deadline && !Number.isNaN(deadline.getTime())
    ? `${timeout} 分钟（截止 ${deadline.toLocaleString()}）`
    : `${timeout} 分钟`;
}

export function currentApprovalStep(run: ApprovalRunView): ApprovalStepView | undefined {
  return run.steps.find((step) => step.index === run.currentStepIndex) ?? run.steps[run.currentStepIndex];
}
