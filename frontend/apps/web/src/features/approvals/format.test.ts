import { describe, expect, it } from 'vitest';
import type { ApprovalRunView } from './types';
import {
  approvalModeLabel,
  approvalTimeoutText,
  currentApprovalStep,
  formatApprovalRecord,
  formatApprovalTime,
} from './format';

describe('approvals 展示辅助函数', () => {
  it('审批记录与方式文案', () => {
    expect(formatApprovalRecord({ userId: 2, action: 'APPROVE', toUserId: null, comment: '同意', at: null })).toBe(
      '#2 同意：同意',
    );
    expect(formatApprovalRecord({ userId: 3, action: 'TRANSFER', toUserId: 9, comment: null, at: null })).toBe(
      '#3 转交 → #9',
    );
    expect(formatApprovalRecord({ userId: 0, action: 'TIMEOUT_REJECT', toUserId: null, comment: null, at: null })).toBe(
      '#0 超时拒绝',
    );
    expect(approvalModeLabel('ALL')).toBe('会签');
    expect(approvalModeLabel('ANY')).toBe('或签');
    expect(formatApprovalTime(null)).toBe('—');
  });

  it('当前审批步骤与超时时间文本', () => {
    const run: ApprovalRunView = {
      id: 1,
      workflowId: 2,
      workflowName: '报销',
      triggeredBy: 1,
      input: '申请',
      status: 'WAITING_APPROVAL',
      currentStepIndex: 1,
      createdAt: '2026-12-30T00:00:00Z',
      updatedAt: '2026-12-30T00:00:00Z',
      steps: [
        {
          index: 0,
          name: '草稿',
          type: 'agent',
          status: 'COMPLETED',
          startedAt: null,
          finishedAt: null,
          approval: null,
        },
        {
          index: 1,
          name: '部门审批',
          type: 'approval',
          status: 'WAITING_APPROVAL',
          startedAt: '2026-12-30T00:00:00Z',
          finishedAt: null,
          approval: {
            mode: 'ANY',
            approverUserIds: [5],
            timeoutMinutes: 30,
            pendingApproverUserIds: [5],
            approvedUserIds: [],
            records: [],
          },
        },
      ],
    };
    expect(currentApprovalStep(run)?.name).toBe('部门审批');
    expect(approvalTimeoutText(currentApprovalStep(run))).toContain('30 分钟（截止');
    expect(approvalTimeoutText(currentApprovalStep({ ...run, steps: run.steps.slice(0, 1) }))).toBe('不限时');
  });
});
