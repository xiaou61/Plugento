import { api, type PageResult } from '@plugento/core';
import type {
  EvalCaseForm,
  EvalCaseView,
  EvalDatasetForm,
  EvalDatasetView,
  EvalRunSummary,
  EvalRunView,
} from './types';

export const evalApi = {
  listDatasets(): Promise<PageResult<EvalDatasetView>> {
    return api.get<PageResult<EvalDatasetView>>('/api/v1/admin/eval/datasets?page=1&size=100');
  },
  createDataset(input: EvalDatasetForm): Promise<EvalDatasetView> {
    return api.post<EvalDatasetView>('/api/v1/admin/eval/datasets', input);
  },
  removeDataset(id: number): Promise<void> {
    return api.delete<void>(`/api/v1/admin/eval/datasets/${id}`);
  },
  listCases(datasetId: number): Promise<EvalCaseView[]> {
    return api.get<EvalCaseView[]>(`/api/v1/admin/eval/datasets/${datasetId}/cases`);
  },
  createCase(datasetId: number, input: EvalCaseForm): Promise<EvalCaseView> {
    return api.post<EvalCaseView>(`/api/v1/admin/eval/datasets/${datasetId}/cases`, input);
  },
  removeCase(datasetId: number, caseId: number): Promise<void> {
    return api.delete<void>(`/api/v1/admin/eval/datasets/${datasetId}/cases/${caseId}`);
  },
  listRuns(): Promise<PageResult<EvalRunSummary>> {
    return api.get<PageResult<EvalRunSummary>>('/api/v1/admin/eval/runs?page=1&size=30');
  },
  startRun(datasetId: number): Promise<EvalRunView> {
    return api.post<EvalRunView>(`/api/v1/admin/eval/datasets/${datasetId}/runs`, {});
  },
  getRun(runId: number): Promise<EvalRunView> {
    return api.get<EvalRunView>(`/api/v1/admin/eval/runs/${runId}`);
  },
};
