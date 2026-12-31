import type { WorkflowStepType } from './types';

export const CANVAS_NODE_WIDTH = 208;
export const CANVAS_NODE_HEIGHT = 68;
export const CANVAS_END_KEY = '__end__';
export const CANVAS_STEP_GAP = 112;
export const CANVAS_PADDING_X = 120;
export const CANVAS_PADDING_Y = 24;

export type CanvasLayoutStep = {
  index?: number;
  name: string;
  type: WorkflowStepType;
  trueStep?: number | null;
  falseStep?: number | null;
  status?: string | null;
  subtitle?: string | null;
};

export type CanvasPosition = { x: number; y: number };

export type CanvasEdge = {
  id: string;
  from: string;
  to: string;
  label: string;
  kind: 'next' | 'true' | 'false';
};

export type CanvasEdgePoints = {
  path: string;
  labelX: number;
  labelY: number;
};

export function canvasNodeKey(index: number): string {
  return `step-${index}`;
}

/**
 * 构建画布连线：条件分支按 trueStep/falseStep 连接（缺省下一步，目标 >= 步骤数 连到结束节点），
 * 其余步骤连接到下一步；最后一步连接到结束节点。
 */
export function buildCanvasEdges(steps: CanvasLayoutStep[]): CanvasEdge[] {
  const total = steps.length;
  const targetKey = (target: number) => {
    if (target >= 0 && target < total) return canvasNodeKey(target);
    return CANVAS_END_KEY;
  };
  const edges: CanvasEdge[] = [];
  steps.forEach((step, index) => {
    const from = canvasNodeKey(index);
    if (step.type === 'condition') {
      const trueTarget = step.trueStep ?? index + 1;
      const falseTarget = step.falseStep ?? index + 1;
      edges.push({
        id: `${from}-true`,
        from,
        to: targetKey(trueTarget),
        label: '成立',
        kind: 'true',
      });
      edges.push({
        id: `${from}-false`,
        from,
        to: targetKey(falseTarget),
        label: '不成立',
        kind: 'false',
      });
      return;
    }
    edges.push({
      id: `${from}-next`,
      from,
      to: targetKey(index + 1),
      label: '',
      kind: 'next',
    });
  });
  return edges;
}

/** 默认布局：步骤自上而下排列，结束节点位于末尾。 */
export function defaultCanvasPositions(steps: CanvasLayoutStep[]): Record<string, CanvasPosition> {
  return resolveCanvasPositions(steps, {});
}

/** 以已保存（仅前端 localStorage）的位置为底，补齐新增节点默认位置并清理已删除节点。 */
export function resolveCanvasPositions(
  steps: CanvasLayoutStep[],
  saved: Record<string, CanvasPosition> | null | undefined,
): Record<string, CanvasPosition> {
  const positions: Record<string, CanvasPosition> = {};
  steps.forEach((_, index) => {
    const key = canvasNodeKey(index);
    const existing = saved?.[key];
    positions[key] = existing
      ? { x: existing.x, y: existing.y }
      : { x: CANVAS_PADDING_X, y: CANVAS_PADDING_Y + index * CANVAS_STEP_GAP };
  });
  const endKey = CANVAS_END_KEY;
  const savedEnd = saved?.[endKey];
  positions[endKey] = savedEnd
    ? { x: savedEnd.x, y: savedEnd.y }
    : { x: CANVAS_PADDING_X, y: CANVAS_PADDING_Y + steps.length * CANVAS_STEP_GAP };
  return positions;
}

/** 计算节点之间的连线路径（世界坐标），目标在下方时底边→顶边，否则右侧→左侧。 */
export function canvasEdgePoints(from: CanvasPosition, to: CanvasPosition): CanvasEdgePoints {
  const fromCenterX = from.x + CANVAS_NODE_WIDTH / 2;
  const fromCenterY = from.y + CANVAS_NODE_HEIGHT / 2;
  const toCenterX = to.x + CANVAS_NODE_WIDTH / 2;
  const toCenterY = to.y + CANVAS_NODE_HEIGHT / 2;
  if (to.y >= from.y + CANVAS_NODE_HEIGHT) {
    const sx = fromCenterX;
    const sy = from.y + CANVAS_NODE_HEIGHT;
    const tx = toCenterX;
    const ty = to.y;
    const mid = (sy + ty) / 2;
    return {
      path: `M ${sx} ${sy} C ${sx} ${mid}, ${tx} ${mid}, ${tx} ${ty}`,
      labelX: (sx + tx) / 2,
      labelY: (sy + ty) / 2,
    };
  }
  const goingRight = to.x >= from.x;
  const sx = goingRight ? from.x + CANVAS_NODE_WIDTH : from.x;
  const sy = fromCenterY;
  const tx = goingRight ? to.x : to.x + CANVAS_NODE_WIDTH;
  const ty = toCenterY;
  const dx = Math.max(40, Math.abs(tx - sx) / 2) * (goingRight ? 1 : -1);
  return {
    path: `M ${sx} ${sy} C ${sx + dx} ${sy}, ${tx - dx} ${ty}, ${tx} ${ty}`,
    labelX: (sx + tx) / 2,
    labelY: (sy + ty) / 2 - 6,
  };
}

export function canvasStorageKey(workflowId: number | string): string {
  return `plugento.workflow.canvas.v1.${workflowId}`;
}

export function loadCanvasPositions(storageKey: string): Record<string, CanvasPosition> {
  try {
    const raw = window.localStorage.getItem(storageKey);
    if (!raw) return {};
    const parsed: unknown = JSON.parse(raw);
    if (!parsed || typeof parsed !== 'object') return {};
    const out: Record<string, CanvasPosition> = {};
    for (const [key, value] of Object.entries(parsed as Record<string, unknown>)) {
      if (
        value &&
        typeof value === 'object' &&
        typeof (value as CanvasPosition).x === 'number' &&
        typeof (value as CanvasPosition).y === 'number'
      ) {
        out[key] = { x: (value as CanvasPosition).x, y: (value as CanvasPosition).y };
      }
    }
    return out;
  } catch {
    return {};
  }
}

export function saveCanvasPositions(storageKey: string, positions: Record<string, CanvasPosition>): void {
  try {
    window.localStorage.setItem(storageKey, JSON.stringify(positions));
  } catch {
    // 本地存储不可用时仅保留会话内布局
  }
}

export function stepTypeLabel(type: WorkflowStepType | 'end'): string {
  switch (type) {
    case 'agent':
      return 'Agent';
    case 'a2a':
      return 'A2A Agent';
    case 'approval':
      return '人工审批';
    case 'condition':
      return '条件分支';
    case 'parallel':
      return '并行';
    case 'subflow':
      return '子流程';
    default:
      return '结束';
  }
}

export function stepTypeColor(type: WorkflowStepType): string {
  switch (type) {
    case 'approval':
      return 'purple';
    case 'condition':
      return 'orange';
    case 'parallel':
      return 'cyan';
    case 'subflow':
      return 'geekblue';
    case 'a2a':
      return 'magenta';
    default:
      return 'blue';
  }
}
