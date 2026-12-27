export type FabDockEdge = '' | 'left' | 'right';

/** 手机档球径：CSS @media (max-width: 992px) 把 .dcs-fab 从 56 放大到 60（点击热区达标） */
export const FAB_PEEK_SIZE = 60;

export interface FabPeekInput {
  mobile: boolean;
  dragging: boolean;
  menuOpen: boolean;
  proactive: boolean;
  edge: FabDockEdge;
}

/**
 * 悬浮球贴边判定（2026-12-25 设计板顺手必修 7）：
 * pos.x 是球距右边缘的距离；贴右（x 小）或贴左（x ≈ 视口宽 - 球径）才算靠边，
 * 拖到中间不半收。容差 30px 覆盖 24px 贴边落点与少量抖动。
 * size 默认 60（手机档实际球径）；桌面 56 可由调用方传入。
 */
export function fabDockEdge(x: number, viewportWidth: number, tolerance = 30, size = FAB_PEEK_SIZE): FabDockEdge {
  if (!Number.isFinite(x) || viewportWidth <= 0) return '';
  if (x <= tolerance) return 'right';
  if (x >= viewportWidth - size - tolerance) return 'left';
  return '';
}

/** 手机（≤640）靠边且没有菜单/主动卡/拖动时，球向屏幕外半收，露出半颗给用户点。 */
export function isFabPeek(input: FabPeekInput): boolean {
  return input.mobile && !input.dragging && !input.menuOpen && !input.proactive && input.edge !== '';
}

/**
 * 半收位移（px，纯函数）：把球心推到屏幕边缘，只露半个球身（手机档球径 60，露出 30px）。
 * 右贴：向右移 半宽 + 右边距（pos.x）；左贴：按实际左边距向左移 半宽 + 左边距。
 * 不在贴边区/非法输入返回 0（由 isFabPeek 管是否应用）。
 */
export function fabPeekShift(x: number, viewportWidth: number, size = FAB_PEEK_SIZE): number {
  const edge = fabDockEdge(x, viewportWidth, 30, size);
  if (edge === 'right') return size / 2 + x;
  if (edge === 'left') {
    const left = Math.max(0, viewportWidth - x - size);
    return -(size / 2 + left);
  }
  return 0;
}
