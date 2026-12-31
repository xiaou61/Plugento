import { describe, expect, it } from 'vitest';
import { buildGovernanceAgentQuery } from './api';
import { changeStatusMeta, changeSummary, fixLinkFor, formatQuota, riskMeta } from './helpers';
import type { GovernanceChangeRequestView } from './types';

describe('governance helpers', () => {
  it('maps check fix actions to one-click admin routes', () => {
    expect(fixLinkFor('AGENT_QUOTA', 7)).toBe('/agents?agentId=7&focus=quota');
    expect(fixLinkFor('EDIT_AGENT', 7)).toBe('/agents?agentId=7&focus=edit');
    expect(fixLinkFor('CREATE_COST_BUDGET', 7)).toBe('/cost?scope=AGENT&targetId=7');
    expect(fixLinkFor('CREATE_EVAL_DATASET', 7)).toBe('/eval?agentId=7');
    expect(fixLinkFor('EDIT_GOVERNANCE', 7)).toBeNull();
    expect(fixLinkFor('REVIEW_AGENT', 7)).toBeNull();
  });

  it('builds governance query only with non-empty filters', () => {
    expect(
      buildGovernanceAgentQuery({ page: 2, size: 20, keyword: ' ', riskLevel: '', autonomyLevel: 'DUAL_CONFIRM' }),
    ).toBe('page=2&size=20&autonomyLevel=DUAL_CONFIRM');
  });

  it('formats quota windows and risk labels', () => {
    expect(
      formatQuota({
        sharedFiveHourM: null,
        sharedWeeklyM: 10,
        sharedMonthlyM: 100,
        userFiveHourM: null,
        userWeeklyM: null,
        userMonthlyM: null,
        configured: true,
      }),
    ).toEqual(['共享周 10M', '共享月 100M']);
    expect(
      formatQuota({
        sharedFiveHourM: null,
        sharedWeeklyM: null,
        sharedMonthlyM: null,
        userFiveHourM: null,
        userWeeklyM: null,
        userMonthlyM: null,
        configured: false,
      }),
    ).toEqual([]);
    expect(riskMeta('HIGH')).toEqual({ label: '高风险', color: 'red' });
  });

  it('derives change review status and summary from stored + workflow state', () => {
    const base: GovernanceChangeRequestView = {
      id: 1,
      agentId: 9,
      agentName: 'Agent',
      workflowId: 3,
      workflowRunId: 4,
      status: 'PENDING',
      workflowRunStatus: 'WAITING_APPROVAL',
      currentStepIndex: 0,
      proposedOwnerUserId: 0,
      proposedOwnerName: null,
      proposedRiskLevel: 'HIGH',
      proposedAutonomyLevel: 'DUAL_CONFIRM',
      proposedReviewCycleDays: 30,
      note: '升级自主等级',
      createdBy: 1,
      createdAt: '2027-01-15T00:00:00Z',
      updatedAt: '2027-01-15T00:00:00Z',
      resolvedAt: null,
      resolvedBy: null,
    };
    expect(changeStatusMeta(base)).toEqual({ label: '等待人工审批', color: 'orange' });
    expect(changeStatusMeta({ ...base, workflowRunStatus: 'COMPLETED' })).toEqual({
      label: '审批通过，待应用',
      color: 'cyan',
    });
    expect(changeStatusMeta({ ...base, status: 'APPROVED', workflowRunStatus: 'COMPLETED' })).toEqual({
      label: '已审批并应用',
      color: 'green',
    });
    expect(changeSummary(base)).toContain('负责人 → 未指定');
    expect(changeSummary(base)).toContain('风险 → 高风险');
    expect(changeSummary(base)).toContain('自主 → 高风险双人确认');
    expect(changeSummary(base)).toContain('评审周期 → 30 天');
  });
});
