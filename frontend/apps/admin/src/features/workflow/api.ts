import { api, type PageResult } from '@plugento/core';
import type {
  DryRunView,
  WorkflowForm,
  WorkflowRunView,
  WorkflowTemplate,
  WorkflowVersion,
  WorkflowView,
} from './types';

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
  versions(workflowId: number, page = 1, size = 20): Promise<PageResult<WorkflowVersion>> {
    return api.get<PageResult<WorkflowVersion>>(
      `/api/v1/admin/workflows/${workflowId}/versions?page=${page}&size=${size}`,
    );
  },
  rollback(workflowId: number, versionNo: number): Promise<WorkflowView> {
    return api.post<WorkflowView>(`/api/v1/admin/workflows/${workflowId}/versions/${versionNo}/rollback`, {});
  },
  dryRun(workflowId: number, input: string): Promise<DryRunView> {
    return api.post<DryRunView>(`/api/v1/admin/workflows/${workflowId}/dry-run`, { input });
  },
  templates(): Promise<WorkflowTemplate[]> {
    return api.get<WorkflowTemplate[]>('/api/v1/workflow-templates');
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
