import { useEffect, useMemo, useRef, useState, type PointerEvent as ReactPointerEvent } from 'react';
import { Button, Space, Typography } from '@plugento/ui';
import {
  buildCanvasEdges,
  CANVAS_END_KEY,
  CANVAS_NODE_HEIGHT,
  CANVAS_NODE_WIDTH,
  canvasEdgePoints,
  canvasNodeKey,
  stepTypeLabel,
  type CanvasLayoutStep,
  type CanvasPosition,
} from './canvas';
import './workflow.css';

type WorkflowCanvasProps = {
  steps: CanvasLayoutStep[];
  positions: Record<string, CanvasPosition>;
  onMove?: (id: string, position: CanvasPosition) => void;
  selectedId?: string | null;
  onSelect?: (id: string) => void;
  height?: number;
  hint?: string;
  endLabel?: string;
};

function clamp(value: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, value));
}

/**
 * 工作流画布（ADR-0084）：绝对定位节点 + SVG 连线，条件分支按 trueStep/falseStep 连线，
 * 其余按下一步；支持拖拽节点改位置、画布平移/滚轮与按钮缩放、点击节点选中。
 */
export function WorkflowCanvas({
  steps,
  positions,
  onMove,
  selectedId,
  onSelect,
  height = 460,
  hint = '拖拽节点调整位置 · 拖拽空白平移 · 滚轮缩放',
  endLabel = '结束',
}: WorkflowCanvasProps) {
  const containerRef = useRef<HTMLDivElement>(null);
  const [scale, setScale] = useState(1);
  const [pan, setPan] = useState({ x: 0, y: 0 });
  const [panning, setPanning] = useState(false);
  const scaleRef = useRef(scale);
  const panRef = useRef(pan);
  const onMoveRef = useRef(onMove);
  const positionsRef = useRef(positions);
  scaleRef.current = scale;
  panRef.current = pan;
  onMoveRef.current = onMove;
  positionsRef.current = positions;

  const dragRef = useRef<{
    id: string;
    startX: number;
    startY: number;
    origin: CanvasPosition;
  } | null>(null);
  const panDragRef = useRef<{ startX: number; startY: number; origin: { x: number; y: number } } | null>(null);

  const edges = useMemo(() => buildCanvasEdges(steps), [steps]);

  const worldSize = useMemo(() => {
    let maxX = 600;
    let maxY = 500;
    for (const pos of Object.values(positions)) {
      maxX = Math.max(maxX, pos.x + CANVAS_NODE_WIDTH + 320);
      maxY = Math.max(maxY, pos.y + CANVAS_NODE_HEIGHT + 320);
    }
    return { width: maxX, height: maxY };
  }, [positions]);

  useEffect(() => {
    const container = containerRef.current;
    if (!container) return;
    const handleWheel = (event: WheelEvent) => {
      event.preventDefault();
      setScale((current) => clamp(current - event.deltaY * 0.0012, 0.4, 2));
    };
    container.addEventListener('wheel', handleWheel, { passive: false });
    return () => container.removeEventListener('wheel', handleWheel);
  }, []);

  useEffect(() => {
    function handlePointerMove(event: PointerEvent) {
      const drag = dragRef.current;
      if (drag) {
        const next = {
          x: drag.origin.x + (event.clientX - drag.startX) / scaleRef.current,
          y: drag.origin.y + (event.clientY - drag.startY) / scaleRef.current,
        };
        onMoveRef.current?.(drag.id, {
          x: Math.round(next.x),
          y: Math.round(next.y),
        });
        return;
      }
      const panDrag = panDragRef.current;
      if (panDrag) {
        setPan({
          x: panDrag.origin.x + (event.clientX - panDrag.startX),
          y: panDrag.origin.y + (event.clientY - panDrag.startY),
        });
      }
    }
    function handlePointerUp() {
      dragRef.current = null;
      panDragRef.current = null;
      setPanning(false);
    }
    window.addEventListener('pointermove', handlePointerMove);
    window.addEventListener('pointerup', handlePointerUp);
    return () => {
      window.removeEventListener('pointermove', handlePointerMove);
      window.removeEventListener('pointerup', handlePointerUp);
    };
  }, []);

  function handleContainerPointerDown(event: ReactPointerEvent<HTMLDivElement>) {
    const target = event.target as HTMLElement;
    if (target.closest('.plugento-workflow-canvas-node') || target.closest('.plugento-workflow-canvas-toolbar')) {
      return;
    }
    panDragRef.current = { startX: event.clientX, startY: event.clientY, origin: pan };
    setPanning(true);
  }

  function handleNodePointerDown(event: ReactPointerEvent<HTMLDivElement>, id: string, draggable: boolean) {
    event.stopPropagation();
    onSelect?.(id);
    if (!draggable || !onMoveRef.current) return;
    const origin = positionsRef.current[id] ?? { x: 0, y: 0 };
    dragRef.current = { id, startX: event.clientX, startY: event.clientY, origin };
  }

  const nodes = [
    ...steps.map((step, index) => ({
      id: canvasNodeKey(index),
      step,
      index,
      type: step.type,
      draggable: true,
    })),
    ...(steps.length > 0
      ? [{ id: CANVAS_END_KEY, step: null, index: -1, type: 'end' as const, draggable: false }]
      : []),
  ];

  return (
    <div
      ref={containerRef}
      className={`plugento-workflow-canvas${panning ? ' is-panning' : ''}`}
      style={{ height }}
      onPointerDown={handleContainerPointerDown}
      role="application"
      aria-label="工作流画布"
    >
      <div className="plugento-workflow-canvas-toolbar">
        <Space size={4}>
          <Button size="small" onClick={() => setScale((current) => clamp(current + 0.15, 0.4, 2))}>
            放大
          </Button>
          <Button size="small" onClick={() => setScale((current) => clamp(current - 0.15, 0.4, 2))}>
            缩小
          </Button>
          <Button
            size="small"
            onClick={() => {
              setScale(1);
              setPan({ x: 0, y: 0 });
            }}
          >
            重置视图
          </Button>
          <Typography.Text type="secondary" style={{ fontSize: 'var(--pl-font-xs)', padding: '0 4px' }}>
            {Math.round(scale * 100)}%
          </Typography.Text>
        </Space>
      </div>
      <div
        className="plugento-workflow-canvas-world"
        style={{
          width: worldSize.width,
          height: worldSize.height,
          transform: `translate(${pan.x}px, ${pan.y}px) scale(${scale})`,
        }}
      >
        <svg className="plugento-workflow-canvas-edges" width={worldSize.width} height={worldSize.height}>
          {edges.map((edge) => {
            const from = positions[edge.from];
            const to = positions[edge.to];
            if (!from || !to) return null;
            const points = canvasEdgePoints(from, to);
            const labelOffset = edge.kind === 'true' ? -4 : edge.kind === 'false' ? 10 : 0;
            return (
              <g key={edge.id}>
                <path className={`plugento-workflow-canvas-edge kind-${edge.kind}`} d={points.path} />
                {edge.label && (
                  <text
                    className="plugento-workflow-canvas-edge-label"
                    x={points.labelX}
                    y={points.labelY + labelOffset}
                    textAnchor="middle"
                  >
                    {edge.label}
                  </text>
                )}
              </g>
            );
          })}
        </svg>
        {nodes.map((node) => {
          const pos = positions[node.id] ?? { x: 0, y: 0 };
          const step = node.step;
          const status = step?.status ?? null;
          const statusClass = status ? ` status-${status}` : '';
          const typeClass = `type-${node.type}`;
          const selected = selectedId === node.id;
          return (
            <div
              key={node.id}
              className={`plugento-workflow-canvas-node ${typeClass}${statusClass}${selected ? ' is-selected' : ''}`}
              style={{ left: pos.x, top: pos.y }}
              onPointerDown={(event) => handleNodePointerDown(event, node.id, node.draggable)}
              data-step-index={node.index}
              title={step ? `${node.index + 1}. ${step.name}` : endLabel}
            >
              {step ? (
                <>
                  <div className="plugento-workflow-canvas-node-title">
                    {node.index + 1}. {step.name}
                  </div>
                  <div className="plugento-workflow-canvas-node-meta">
                    <span>{stepTypeLabel(step.type)}</span>
                    <span>{step.status ?? step.subtitle ?? ''}</span>
                  </div>
                </>
              ) : (
                <div className="plugento-workflow-canvas-node-title">{endLabel}</div>
              )}
            </div>
          );
        })}
      </div>
      {hint && <div className="plugento-workflow-canvas-hint">{hint}</div>}
    </div>
  );
}
