export type ApprovalRecordView = {
  userId: number;
  action: string;
  toUserId: number | null;
  comment: string | null;
  at: string | null;
};

export type ApprovalStateView = {
  mode: string;
  approverUserIds: number[];
  timeoutMinutes: number | null;
  pendingApproverUserIds: number[];
  approvedUserIds: number[];
  records: ApprovalRecordView[];
};

export type ApprovalStepView = {
  index: number;
  name: string;
  type: string;
  status: string;
  startedAt: string | null;
  finishedAt: string | null;
  approval: ApprovalStateView | null;
};

export type ApprovalRunView = {
  id: number;
  workflowId: number;
  workflowName: string;
  triggeredBy: number;
  input: string;
  status: string;
  currentStepIndex: number;
  createdAt: string;
  updatedAt: string;
  steps: ApprovalStepView[];
};
