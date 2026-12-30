import { api, type PageResult } from '@plugento/core';
import type { ApprovalRunView } from './types';

export const approvalsApi = {
  pending(page: number, size: number): Promise<PageResult<ApprovalRunView>> {
    return api.get<PageResult<ApprovalRunView>>(`/api/v1/workflow-approvals/pending?page=${page}&size=${size}`);
  },
  decide(runId: number, stepIndex: number, approve: boolean, comment: string): Promise<ApprovalRunView> {
    return api.post<ApprovalRunView>(`/api/v1/workflow-approvals/${runId}/steps/${stepIndex}/decision`, {
      approve,
      comment: comment.trim() || undefined,
    });
  },
  transfer(runId: number, stepIndex: number, toUserId: number, comment: string): Promise<ApprovalRunView> {
    return api.post<ApprovalRunView>(`/api/v1/workflow-approvals/${runId}/steps/${stepIndex}/transfer`, {
      toUserId,
      comment: comment.trim() || undefined,
    });
  },
};
