export type AsiStat = {
  asi: string;
  name: string;
  description: string;
  total: number;
  open: number;
};

export type SecurityOverviewView = {
  categories: AsiStat[];
  totalEvents: number;
  openEvents: number;
};

export type SecurityEventView = {
  id: number;
  eventType: string;
  asi: string;
  severity: string;
  title: string;
  detailJson: string | null;
  runId: number | null;
  sessionId: number | null;
  agentProfileId: number | null;
  status: string;
  ackedBy: number | null;
  ackedAt: string | null;
  createdAt: string;
};

export type ToolFingerprintView = {
  id: number;
  toolName: string;
  extensionId: string | null;
  status: 'TRUSTED' | 'CHANGED' | 'REJECTED' | string;
  trustedFingerprint: string;
  observedFingerprint: string;
  trustedDescription: string | null;
  observedDescription: string | null;
  trustedSchema: string | null;
  observedSchema: string | null;
  detectedAt: string | null;
  reviewedBy: number | null;
  reviewedAt: string | null;
  createdAt: string;
  updatedAt: string;
};

export type MemoryReviewView = {
  id: number;
  memoryId: number | null;
  changeType: 'CREATE' | 'UPDATE' | string;
  title: string;
  content: string;
  shared: boolean;
  agentProfileId: number | null;
  sourceSessionId: number | null;
  source: string;
  requestedBy: number;
  state: 'PENDING' | 'APPROVED' | 'REJECTED' | string;
  reviewedBy: number | null;
  reviewedAt: string | null;
  createdAt: string;
  updatedAt: string;
};

export type EvalDatasetView = {
  id: number;
  name: string;
  description: string | null;
  agentProfileId: number;
  caseCount: number;
  createdBy: number;
  createdAt: string;
  updatedAt: string;
};

export type EvalCaseView = {
  id: number;
  datasetId: number;
  name: string;
  input: string;
  expected: string;
  matchMode: string;
};
