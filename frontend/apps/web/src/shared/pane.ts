export const LEFT_PANE_WIDTH_KEY = 'plugento.workbench.leftPaneWidth';
export const RIGHT_PANE_WIDTH_KEY = 'plugento.workbench.rightPaneWidth';
export const LEFT_PANE_DEFAULT = 264;
export const RIGHT_PANE_DEFAULT = 292;
export const LEFT_PANE_MIN = 200;
export const LEFT_PANE_MAX = 480;
export const RIGHT_PANE_MIN = 200;
export const RIGHT_PANE_MAX = 560;
const CENTER_PANE_MIN = 360;
const ARTIFACT_PANE_HIDDEN_BELOW = 960;

export function clampPaneWidth(value: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, Math.round(value)));
}

export function readPaneWidth(key: string, fallback: number, min: number, max: number): number {
  try {
    const raw = window.localStorage.getItem(key);
    const parsed = raw ? Number(raw) : NaN;
    return Number.isFinite(parsed) ? clampPaneWidth(parsed, min, max) : fallback;
  } catch {
    return fallback;
  }
}

export function maxPaneWidthFor(
  side: 'left' | 'right',
  viewport: number,
  leftWidth: number,
  rightWidth: number,
): number {
  const centerMin = Math.min(CENTER_PANE_MIN, Math.max(0, Math.floor(viewport * 0.5)));
  const rightOccupied = viewport <= ARTIFACT_PANE_HIDDEN_BELOW ? 0 : rightWidth;
  const other = side === 'left' ? rightOccupied : leftWidth;
  const min = side === 'left' ? LEFT_PANE_MIN : RIGHT_PANE_MIN;
  const max = side === 'left' ? LEFT_PANE_MAX : RIGHT_PANE_MAX;
  return Math.max(min, Math.min(max, viewport - other - centerMin));
}

export function fitPanePair(leftWidth: number, rightWidth: number, viewport: number): { left: number; right: number } {
  const centerMin = Math.min(CENTER_PANE_MIN, Math.max(0, Math.floor(viewport * 0.5)));
  if (viewport <= ARTIFACT_PANE_HIDDEN_BELOW) {
    const left = clampPaneWidth(
      leftWidth,
      LEFT_PANE_MIN,
      Math.max(LEFT_PANE_MIN, Math.min(LEFT_PANE_MAX, viewport - centerMin)),
    );
    return { left, right: rightWidth };
  }
  let left = clampPaneWidth(leftWidth, LEFT_PANE_MIN, LEFT_PANE_MAX);
  let right = clampPaneWidth(rightWidth, RIGHT_PANE_MIN, RIGHT_PANE_MAX);
  const available = Math.max(0, viewport - centerMin);
  if (left + right > available) {
    let excess = left + right - available;
    const takeRight = Math.min(excess, Math.max(0, right - RIGHT_PANE_MIN));
    right -= takeRight;
    excess -= takeRight;
    if (excess > 0) left = Math.max(0, left - excess);
  }
  return { left, right };
}
