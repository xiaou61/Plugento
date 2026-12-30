import { describe, expect, it } from 'vitest';
import {
  buildCanvasEdges,
  CANVAS_END_KEY,
  canvasEdgePoints,
  canvasNodeKey,
  defaultCanvasPositions,
  resolveCanvasPositions,
  type CanvasLayoutStep,
} from './canvas';

function step(name: string, patch: Partial<CanvasLayoutStep> = {}): CanvasLayoutStep {
  return { name, type: 'agent', ...patch };
}

describe('buildCanvasEdges', () => {
  it('普通步骤连接下一步，最后一步连接结束节点', () => {
    const edges = buildCanvasEdges([step('A'), step('B')]);
    expect(edges).toHaveLength(2);
    expect(edges[0]).toMatchObject({ from: 'step-0', to: 'step-1', kind: 'next', label: '' });
    expect(edges[1]).toMatchObject({ from: 'step-1', to: CANVAS_END_KEY, kind: 'next' });
  });

  it('条件分支按 trueStep/falseStep 连线，缺省走下一步，越界视为结束', () => {
    const steps = [step('判断', { type: 'condition', trueStep: 2, falseStep: null }), step('跳过'), step('成立分支')];
    const edges = buildCanvasEdges(steps);
    const trueEdge = edges.find((edge) => edge.kind === 'true');
    const falseEdge = edges.find((edge) => edge.kind === 'false');
    expect(trueEdge).toMatchObject({ from: 'step-0', to: 'step-2', label: '成立' });
    expect(falseEdge).toMatchObject({ from: 'step-0', to: 'step-1', label: '不成立' });
    // 条件步骤本身不再产生 next 连线
    expect(edges.filter((edge) => edge.from === 'step-0')).toHaveLength(2);
    expect(edges.some((edge) => edge.from === 'step-2' && edge.to === CANVAS_END_KEY)).toBe(true);
  });

  it('条件步骤指向步骤数之外时连到结束节点', () => {
    const edges = buildCanvasEdges([step('判断', { type: 'condition', trueStep: 1, falseStep: 1 })]);
    expect(edges.filter((edge) => edge.to === CANVAS_END_KEY)).toHaveLength(2);
  });
});

describe('canvas positions', () => {
  it('默认位置按步骤顺序纵排并包含结束节点', () => {
    const positions = defaultCanvasPositions([step('A'), step('B'), step('C')]);
    expect(positions[canvasNodeKey(0)].y).toBeLessThan(positions[canvasNodeKey(1)].y);
    expect(positions[canvasNodeKey(1)].y).toBeLessThan(positions[canvasNodeKey(2)].y);
    expect(positions[CANVAS_END_KEY].y).toBeGreaterThan(positions[canvasNodeKey(2)].y);
  });

  it('已保存位置优先，补齐新节点并清理已删除节点', () => {
    const saved = {
      'step-0': { x: 500, y: 300 },
      'step-5': { x: 10, y: 10 },
      [CANVAS_END_KEY]: { x: 400, y: 800 },
    };
    const resolved = resolveCanvasPositions([step('A'), step('B')], saved);
    expect(resolved['step-0']).toEqual({ x: 500, y: 300 });
    expect(resolved['step-1']).toEqual({ x: 120, y: 136 });
    expect(resolved['step-5']).toBeUndefined();
    expect(resolved[CANVAS_END_KEY]).toEqual({ x: 400, y: 800 });
  });
});

describe('canvasEdgePoints', () => {
  it('目标在下方时从底边连到顶边并返回标签中点', () => {
    const points = canvasEdgePoints({ x: 120, y: 24 }, { x: 120, y: 136 });
    expect(points.path.startsWith('M 224 92')).toBe(true);
    expect(points.path).toContain('C');
    expect(points.labelY).toBeGreaterThan(92);
  });

  it('目标在上方时从侧面绕行', () => {
    const points = canvasEdgePoints({ x: 400, y: 300 }, { x: 100, y: 50 });
    expect(points.path.startsWith('M 400 334')).toBe(true);
    expect(points.labelY).toBeLessThan(300);
  });
});
