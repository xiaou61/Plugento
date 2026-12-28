import { describe, expect, it } from 'vitest';
import { reorderSteps, type DraftStep } from './steps';

function make(key: string, patch: Partial<DraftStep> = {}): DraftStep {
  return {
    key,
    name: key,
    type: 'agent',
    agentProfileId: null,
    prompt: '',
    condition: '',
    trueStep: null,
    falseStep: null,
    ...patch,
  };
}

describe('reorderSteps', () => {
  it('条件分支目标随步骤重排换算，「结束」目标保持不变', () => {
    const a = make('a');
    const cond = make('cond', { type: 'condition', condition: 'x', trueStep: 2, falseStep: 4 });
    const c = make('c');
    const d = make('d');
    // 把 d 拖到最前：[d, a, cond, c]
    const result = reorderSteps([a, cond, c, d], [d, a, cond, c]);

    expect(result.resetTargets).toBe(0);
    // trueStep 原指向 c（旧下标 2）→ 新下标 3，仍在 cond（新下标 2）之后
    expect(result.steps[2].trueStep).toBe(3);
    // falseStep 原为 4（结束）→ 仍为 4
    expect(result.steps[2].falseStep).toBe(4);
  });

  it('重排后不再向后的分支目标重置为默认（下一步）', () => {
    const a = make('a');
    const cond = make('cond', { type: 'condition', condition: 'x', trueStep: 2 });
    const c = make('c');
    // 把条件步骤拖到末尾：[a, c, cond]，原目标 c（新下标 1）落在 cond（新下标 2）之前
    const result = reorderSteps([a, cond, c], [a, c, cond]);

    expect(result.resetTargets).toBe(1);
    expect(result.steps[2].trueStep).toBeNull();
    expect(result.steps[2].falseStep).toBeNull();
  });

  it('普通步骤与无目标的条件步骤原样返回，不计数', () => {
    const a = make('a');
    const cond = make('cond', { type: 'condition', condition: 'x' });
    const result = reorderSteps([a, cond], [cond, a]);

    expect(result.resetTargets).toBe(0);
    expect(result.steps[0]).toBe(cond);
    expect(result.steps[1]).toBe(a);
  });
});
