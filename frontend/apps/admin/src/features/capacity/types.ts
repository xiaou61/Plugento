export type WorkspaceCapacityView = {
  backpressureEnabled: boolean;
  maxActiveRunsPerWorkspace: number;
  maxQueuedRunsPerWorkspace: number;
  activeRuns: number;
  pendingRuns: number;
  runningRuns: number;
  waitingConfirmationRuns: number;
  queuedRuns: number;
  saturated: boolean;
  queueSaturated: boolean;
  clusterLockEnabled: boolean;
  rejectedActive: number;
  rejectedQueued: number;
  generatedAt: string;
};
