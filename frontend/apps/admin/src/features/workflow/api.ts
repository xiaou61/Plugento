import { api } from '@plugento/core';
import type { WorkflowForm, WorkflowRunView, WorkflowView } from './types';

export const workflowApi = {
  create(input: WorkflowForm): Promise<WorkflowView> {
    return api.post<WorkflowView>('/api/v1/admin/workflows', input);
  },
  update(id: number, input: WorkflowForm): Promise<WorkflowView> {
    return api.put<WorkflowView>(`/api/v1/admin/workflows/${id}`, input);
  },
  remove(id: number): Promise<void> {
    return api.delete<void>(`/api/v1/admin/workflows/${id}`);
  },
  run(id: number, input: string, sourceSessionId?: number | null): Promise<WorkflowRunView> {
    return api.post<WorkflowRunView>(`/api/v1/admin/workflows/${id}/run`, {
      input,
      sourceSessionId: sourceSessionId ?? null,
    });
  },
  getRun(id: number): Promise<WorkflowRunView> {
    return api.get<WorkflowRunView>(`/api/v1/admin/workflow-runs/${id}`);
  },
  decide(runId: number, stepIndex: number, approve: boolean, comment?: string): Promise<WorkflowRunView> {
    return api.post<WorkflowRunView>(`/api/v1/admin/workflow-runs/${runId}/steps/${stepIndex}/decision`, {
      approve,
      comment: comment ?? null,
    });
  },
  transfer(runId: number, stepIndex: number, toUserId: number, comment?: string): Promise<WorkflowRunView> {
    return api.post<WorkflowRunView>(`/api/v1/admin/workflow-runs/${runId}/steps/${stepIndex}/transfer`, {
      toUserId,
      comment: comment ?? null,
    });
  },
  cancelRun(runId: number): Promise<WorkflowRunView> {
    return api.post<WorkflowRunView>(`/api/v1/admin/workflow-runs/${runId}/cancel`, {});
  },
};
