import { api, type PageResult } from '@plugento/core';
import type {
  EvalAnnotationView,
  EvalCaseForm,
  EvalCaseView,
  EvalDatasetExportView,
  EvalDatasetForm,
  EvalDatasetView,
  EvalExperimentView,
  EvalOnlineConfig,
  EvalOnlineSampleView,
  EvalOnlineScanResult,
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
  getOnlineConfig(): Promise<EvalOnlineConfig> {
    return api.get<EvalOnlineConfig>('/api/v1/admin/eval/online/config');
  },
  saveOnlineConfig(input: Partial<EvalOnlineConfig>): Promise<EvalOnlineConfig> {
    return api.put<EvalOnlineConfig>('/api/v1/admin/eval/online/config', input);
  },
  listOnlineSamples(status?: string): Promise<PageResult<EvalOnlineSampleView>> {
    const query = new URLSearchParams({ page: '1', size: '100' });
    if (status) query.set('status', status);
    return api.get<PageResult<EvalOnlineSampleView>>(`/api/v1/admin/eval/online/samples?${query.toString()}`);
  },
  scanOnline(sinceMinutes = 60): Promise<EvalOnlineScanResult> {
    return api.post<EvalOnlineScanResult>(`/api/v1/admin/eval/online/scan?sinceMinutes=${sinceMinutes}`, {});
  },
  listExperiments(): Promise<PageResult<EvalExperimentView>> {
    return api.get<PageResult<EvalExperimentView>>('/api/v1/admin/eval/experiments?page=1&size=50');
  },
  startExperiment(input: {
    name: string;
    datasetId: number;
    variantA: { label?: string; agentProfileId?: number; systemPrompt?: string; modelProfileId?: number };
    variantB: { label?: string; agentProfileId?: number; systemPrompt?: string; modelProfileId?: number };
  }): Promise<EvalExperimentView> {
    return api.post<EvalExperimentView>('/api/v1/admin/eval/experiments', input);
  },
  getExperiment(id: number): Promise<EvalExperimentView> {
    return api.get<EvalExperimentView>(`/api/v1/admin/eval/experiments/${id}`);
  },
  removeExperiment(id: number): Promise<void> {
    return api.delete<void>(`/api/v1/admin/eval/experiments/${id}`);
  },
};
