import type { WorkflowStepType } from './types';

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
};

let keySeq = 0;

export function nextStepKey(): string {
  keySeq += 1;
  return `step-${keySeq}`;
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
