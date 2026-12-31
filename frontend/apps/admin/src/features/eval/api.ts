import { api, type PageResult } from '@plugento/core';
import type {
  EvalAnnotationView,
  EvalCaseForm,
  EvalCaseView,
  EvalDatasetExportView,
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
  exportDataset(datasetId: number): Promise<EvalDatasetExportView> {
    return api.get<EvalDatasetExportView>(`/api/v1/admin/eval/datasets/${datasetId}/export`);
  },
  importCases(datasetId: number, cases: Array<Record<string, unknown>>): Promise<EvalCaseView[]> {
    return api.post<EvalCaseView[]>(`/api/v1/admin/eval/datasets/${datasetId}/import`, { cases });
  },
  listAnnotations(status?: string): Promise<PageResult<EvalAnnotationView>> {
    const query = new URLSearchParams({ page: '1', size: '100' });
    if (status) query.set('status', status);
    return api.get<PageResult<EvalAnnotationView>>(`/api/v1/admin/eval/annotations?${query.toString()}`);
  },
  createAnnotation(input: {
    sourceType: string;
    sourceId: number;
    title: string;
    input?: string;
    actual?: string;
    note?: string;
    tags?: string[];
  }): Promise<EvalAnnotationView> {
    return api.post<EvalAnnotationView>('/api/v1/admin/eval/annotations', input);
  },
  updateAnnotation(
    id: number,
    input: { note?: string; tags?: string[]; status?: string; assigneeId?: number },
  ): Promise<EvalAnnotationView> {
    return api.put<EvalAnnotationView>(`/api/v1/admin/eval/annotations/${id}`, input);
  },
  claimAnnotation(id: number): Promise<EvalAnnotationView> {
    return api.post<EvalAnnotationView>(`/api/v1/admin/eval/annotations/${id}/claim`, {});
  },
  removeAnnotation(id: number): Promise<void> {
    return api.delete<void>(`/api/v1/admin/eval/annotations/${id}`);
  },
};
