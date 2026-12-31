import type { OnErrorMode, WorkflowFormStep, WorkflowStep, WorkflowStepType } from './types';

export type DraftSubStep = {
  /** 前端列表 key，不提交给后端 */
  key: string;
  name: string;
  agentProfileId: number | null;
  prompt: string;
};

export type DraftStep = {
  /** 前端排序用的稳定 key，不提交给后端 */
  key: string;
  name: string;
  type: WorkflowStepType;
  agentProfileId: number | null;
  prompt: string;
  condition: string;
  trueStep: number | null;
  falseStep: number | null;
  approvalMode: 'ANY' | 'ALL';
  approverUserIds: number[];
  timeoutMinutes: number | null;
  timeoutSeconds: number | null;
  maxRetries: number | null;
  subSteps: DraftSubStep[];
  onError: OnErrorMode;
  subWorkflowId: number | null;
  inputTemplate: string;
  remoteAgentId: number | null;
};

let keySeq = 0;
let subKeySeq = 0;

export function nextStepKey(): string {
  keySeq += 1;
  return `step-${keySeq}`;
}

export function nextSubStepKey(): string {
  subKeySeq += 1;
  return `sub-${subKeySeq}`;
}

export function createDraftStep(patch: Partial<DraftStep> = {}): DraftStep {
  return {
    key: nextStepKey(),
    name: '步骤',
    type: 'agent',
    agentProfileId: null,
    prompt: '{{input}}',
    condition: '',
    trueStep: null,
    falseStep: null,
    approvalMode: 'ANY',
    approverUserIds: [],
    timeoutMinutes: null,
    timeoutSeconds: null,
    maxRetries: null,
    subSteps: [],
    onError: 'fail',
    subWorkflowId: null,
    inputTemplate: '',
    remoteAgentId: null,
    ...patch,
  };
}

export function createDraftSubStep(patch: Partial<DraftSubStep> = {}): DraftSubStep {
  return {
    key: nextSubStepKey(),
    name: '子步骤',
    agentProfileId: null,
    prompt: '{{input}}',
    ...patch,
  };
}

/** 把后端步骤结构转换为编辑弹窗草稿（保留审批/超时/重试等既有配置，避免编辑时丢失）。 */
export function draftFromWorkflowStep(step: WorkflowStep): DraftStep {
  return createDraftStep({
    name: step.name,
    type: step.type,
    agentProfileId: step.agentProfileId ?? null,
    prompt: step.prompt ?? '',
    condition: step.condition ?? '',
    trueStep: step.trueStep ?? null,
    falseStep: step.falseStep ?? null,
    approvalMode: step.approvalMode === 'ALL' ? 'ALL' : 'ANY',
    approverUserIds: step.approverUserIds ?? [],
    timeoutMinutes: step.timeoutMinutes ?? null,
    timeoutSeconds: step.timeoutSeconds ?? null,
    maxRetries: step.maxRetries ?? null,
    subSteps: (step.subSteps ?? []).map((sub) =>
      createDraftSubStep({ name: sub.name, agentProfileId: sub.agentProfileId ?? null, prompt: sub.prompt ?? '' }),
    ),
    onError: step.onError === 'continue' ? 'continue' : 'fail',
    subWorkflowId: step.subWorkflowId ?? null,
    inputTemplate: step.inputTemplate ?? '',
    remoteAgentId: step.remoteAgentId ?? null,
  });
}

export function draftFromWorkflowSteps(steps: WorkflowStep[]): DraftStep[] {
  return steps.map(draftFromWorkflowStep);
}

/** 内置模板或版本步骤（无 index）→ 编辑草稿。 */
export function draftFromTemplateSteps(steps: WorkflowFormStep[]): DraftStep[] {
  return steps.map((step) => draftFromWorkflowStep(step));
}

/** 编辑草稿 → 提交后端的步骤结构（按类型裁剪无关字段）。 */
export function draftToPayload(steps: DraftStep[]): WorkflowFormStep[] {
  return steps.map((step) => {
    const base: WorkflowFormStep = {
      name: step.name.trim(),
      type: step.type,
      agentProfileId: step.type === 'agent' ? step.agentProfileId : null,
      prompt: step.type === 'agent' || step.type === 'a2a' ? step.prompt : '',
      condition: step.type === 'condition' ? step.condition.trim() : null,
      trueStep: step.type === 'condition' ? step.trueStep : null,
      falseStep: step.type === 'condition' ? step.falseStep : null,
      approvalMode: step.type === 'approval' ? step.approvalMode : null,
      approverUserIds: step.type === 'approval' ? step.approverUserIds : null,
      timeoutMinutes: step.type === 'approval' ? step.timeoutMinutes : null,
      timeoutSeconds:
        step.type === 'agent' || step.type === 'a2a' || step.type === 'parallel' || step.type === 'subflow'
          ? step.timeoutSeconds
          : null,
      maxRetries: step.type === 'agent' || step.type === 'a2a' ? step.maxRetries : null,
      subSteps:
        step.type === 'parallel'
          ? step.subSteps.map((sub) => ({
              name: sub.name.trim(),
              agentProfileId: sub.agentProfileId,
              prompt: sub.prompt.trim(),
            }))
          : null,
      onError: step.type === 'parallel' ? step.onError : null,
      subWorkflowId: step.type === 'subflow' ? step.subWorkflowId : null,
      inputTemplate: step.type === 'subflow' ? step.inputTemplate.trim() : null,
      remoteAgentId: step.type === 'a2a' ? step.remoteAgentId : null,
    };
    return base;
  });
}

/**
 * 重排步骤并同步条件分支目标：后端按步骤序号存跳转目标，重排后按原指向的步骤重新换算；
 * 不再向后的目标（后端要求只能向后跳）重置为默认（下一步），并返回重置数量。
 */
export function reorderSteps(oldSteps: DraftStep[], next: DraftStep[]): { steps: DraftStep[]; resetTargets: number } {
  const total = next.length;
  const newIndex = new Map(next.map((step, index) => [step, index] as const));
  let resetTargets = 0;
  const steps = next.map((step, index) => {
    if (step.type !== 'condition') return step;
    const remap = (target: number | null) => {
      if (target === null) return null;
      if (target >= total) return total; // total 表示「结束」
      const moved = oldSteps[target];
      const targetIndex = moved ? newIndex.get(moved) : undefined;
      if (targetIndex !== undefined && targetIndex > index) return targetIndex;
      resetTargets += 1;
      return null;
    };
    const trueStep = remap(step.trueStep);
    const falseStep = remap(step.falseStep);
    return trueStep === step.trueStep && falseStep === step.falseStep ? step : { ...step, trueStep, falseStep };
  });
  return { steps, resetTargets };
}
