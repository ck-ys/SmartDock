export interface NavScrollMetrics {
  scrollLeft: number;
  scrollWidth: number;
  clientWidth: number;
}

export interface NavScrollState {
  /** 页签栏内容比可视区宽（需要左右箭头） */
  overflow: boolean;
  canLeft: boolean;
  canRight: boolean;
}

const EPS = 1;

/**
 * 管理页顶部页签横滑状态（工单5 M390-04）：390 下页签被截但没有左右箭头。
 * 溢出才显示箭头；滚到最左不能再左、滚到最右不能再右（0.5px 舍入抖动不算可滚）。
 */
export function navScrollState(metrics: NavScrollMetrics): NavScrollState {
  const scrollLeft = Number.isFinite(metrics.scrollLeft) ? metrics.scrollLeft : 0;
  const scrollWidth = Number.isFinite(metrics.scrollWidth) ? metrics.scrollWidth : 0;
  const clientWidth = Number.isFinite(metrics.clientWidth) ? metrics.clientWidth : 0;
  const max = Math.max(0, scrollWidth - clientWidth);
  const overflow = max > EPS;
  return {
    overflow,
    canLeft: overflow && scrollLeft > EPS,
    canRight: overflow && scrollLeft < max - EPS
  };
}

/** 点一次箭头滚多远：一屏的 80%，至少 120px，且不超过剩余可滚距离 */
export function navScrollStep(clientWidth: number, distance: number): number {
  const width = Number.isFinite(clientWidth) && clientWidth > 0 ? clientWidth : 0;
  const remain = Number.isFinite(distance) && distance > 0 ? distance : 0;
  if (remain <= 0) return 0;
  const step = Math.max(120, Math.round(width * 0.8));
  return Math.min(step, remain);
}
