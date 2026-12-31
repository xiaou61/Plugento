import { describe, expect, it } from 'vitest';
import { createDraftStep, draftFromTemplateSteps, draftToPayload, reorderSteps, type DraftStep } from './steps';

function make(key: string, patch: Partial<DraftStep> = {}): DraftStep {
  return createDraftStep({ name: key, key, ...patch });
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

describe('draftFromTemplateSteps', () => {
  it('模板步骤转为编辑草稿，保留并行子步骤与子流程字段', () => {
    const drafts = draftFromTemplateSteps([
      {
        name: '并行调研',
        type: 'parallel',
        agentProfileId: null,
        prompt: '',
        onError: 'continue',
        subSteps: [
          { name: '甲', agentProfileId: null, prompt: '甲 {{input}}' },
          { name: '乙', agentProfileId: null, prompt: '乙 {{input}}' },
        ],
      },
      { name: '子流程', type: 'subflow', agentProfileId: null, prompt: '', inputTemplate: '{{previous}}' },
    ]);
    expect(drafts).toHaveLength(2);
    expect(drafts[0].type).toBe('parallel');
    expect(drafts[0].onError).toBe('continue');
    expect(drafts[0].subSteps.map((sub) => sub.name)).toEqual(['甲', '乙']);
    expect(drafts[0].subSteps[0].key).not.toBe(drafts[1].key);
    expect(drafts[1].inputTemplate).toBe('{{previous}}');
    expect(drafts[1].subWorkflowId).toBeNull();
  });
});

describe('draftToPayload', () => {
  it('按步骤类型裁剪无关字段并保留并行/子流程/审批配置', () => {
    const steps = [
      make('agent', { type: 'agent', agentProfileId: 7, prompt: '处理 {{input}}', timeoutSeconds: 60, maxRetries: 2 }),
      make('approval', { type: 'approval', approvalMode: 'ALL', approverUserIds: [1, 2], timeoutMinutes: 30 }),
      make('parallel', {
        type: 'parallel',
        onError: 'continue',
        subSteps: [{ key: 's1', name: '甲', agentProfileId: 7, prompt: '甲' }],
      }),
      make('subflow', { type: 'subflow', subWorkflowId: 9, inputTemplate: ' 输入 {{previous}} ' }),
      make('a2a', { type: 'a2a', remoteAgentId: 5, prompt: '远程处理 {{input}}', timeoutSeconds: 120, maxRetries: 1 }),
    ];
    const payload = draftToPayload(steps);
    expect(payload[0]).toMatchObject({
      type: 'agent',
      agentProfileId: 7,
      prompt: '处理 {{input}}',
      timeoutSeconds: 60,
      maxRetries: 2,
      subSteps: null,
      subWorkflowId: null,
    });
    expect(payload[1]).toMatchObject({
      type: 'approval',
      agentProfileId: null,
      prompt: '',
      approvalMode: 'ALL',
      approverUserIds: [1, 2],
      timeoutMinutes: 30,
    });
    expect(payload[2]).toMatchObject({
      type: 'parallel',
      onError: 'continue',
      subSteps: [{ name: '甲', agentProfileId: 7, prompt: '甲' }],
    });
    expect(payload[3]).toMatchObject({
      type: 'subflow',
      subWorkflowId: 9,
      inputTemplate: '输入 {{previous}}',
    });
    expect(payload[3].subSteps).toBeNull();
    expect(payload[4]).toMatchObject({
      type: 'a2a',
      remoteAgentId: 5,
      prompt: '远程处理 {{input}}',
      agentProfileId: null,
      timeoutSeconds: 120,
      maxRetries: 1,
    });
    expect(payload[0].remoteAgentId).toBeNull();
  });

  it('draftFromWorkflowStep keeps remoteAgentId for a2a steps', () => {
    const drafts = draftFromTemplateSteps([
      { name: '远程', type: 'a2a', agentProfileId: null, prompt: 'P {{input}}', remoteAgentId: 11 },
    ]);
    expect(drafts[0].remoteAgentId).toBe(11);
    expect(drafts[0].type).toBe('a2a');
  });
});
