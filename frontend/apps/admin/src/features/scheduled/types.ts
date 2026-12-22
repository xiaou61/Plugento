export type ScheduledTaskView = {
  id: number;
  sessionId: number;
  name: string;
  cronExpression: string;
  prompt: string;
  enabled: boolean;
  createdBy: number;
  lastRunAt: string | null;
  lastError: string | null;
  nextRunAt: string | null;
  createdAt: string;
  updatedAt: string;
};

export type ScheduledTaskForm = {
  name: string;
  sessionId: number;
  cronExpression: string;
  prompt: string;
  enabled?: boolean;
};
