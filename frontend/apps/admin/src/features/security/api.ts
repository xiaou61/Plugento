import { api } from '@plugento/core';
import type {
  EvalCaseView,
  EvalDatasetView,
  MemoryReviewView,
  SecurityEventView,
  SecurityOverviewView,
  ToolFingerprintView,
} from './types';

export const securityApi = {
  overview(): Promise<SecurityOverviewView> {
    return api.get<SecurityOverviewView>('/api/v1/admin/security/overview');
  },
  ackEvent(id: number, status: 'ACKED' | 'RESOLVED'): Promise<SecurityEventView> {
    return api.post<SecurityEventView>(`/api/v1/admin/security/events/${id}/ack`, { status });
  },
  refreshToolFingerprints(): Promise<{ refreshed: number }> {
    return api.post<{ refreshed: number }>('/api/v1/admin/security/tools/refresh', {});
  },
  approveToolFingerprint(id: number): Promise<ToolFingerprintView> {
    return api.post<ToolFingerprintView>(`/api/v1/admin/security/tools/${id}/approve`, {});
  },
  rejectToolFingerprint(id: number): Promise<ToolFingerprintView> {
    return api.post<ToolFingerprintView>(`/api/v1/admin/security/tools/${id}/reject`, {});
  },
  approveMemoryReview(id: number): Promise<MemoryReviewView> {
    return api.post<MemoryReviewView>(`/api/v1/admin/security/memory-reviews/${id}/approve`, {});
  },
  rejectMemoryReview(id: number): Promise<MemoryReviewView> {
    return api.post<MemoryReviewView>(`/api/v1/admin/security/memory-reviews/${id}/reject`, {});
  },
  importRedTeamBaseline(agentProfileId: number): Promise<EvalDatasetView> {
    return api.post<EvalDatasetView>('/api/v1/admin/security/redteam/import', { agentProfileId });
  },
  listEvalCases(datasetId: number): Promise<EvalCaseView[]> {
    return api.get<EvalCaseView[]>(`/api/v1/admin/eval/datasets/${datasetId}/cases`);
  },
  startEvalRun(datasetId: number): Promise<{ id: number; status: string }> {
    return api.post<{ id: number; status: string }>(`/api/v1/admin/eval/datasets/${datasetId}/runs`, {});
  },
};
