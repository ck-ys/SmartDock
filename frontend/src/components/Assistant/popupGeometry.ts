/**
 * Q10/Q11/Q12（2026-12-15 拍板）输入区弹层几何纯函数：
 * 触发钮宽度锁、+ 菜单视口限高与上下翻转判定。
 */
export const POPUP_MAX_HEIGHT = 384; // 24rem
export const POPUP_MIN_HEIGHT = 128; // 8rem
export const POPUP_FOOTER_RESERVE = 96; // 6rem

/** 打开前测量并锁宽：max(原宽, 8rem)，防切换文案导致输入条整体抖动 */
export function clampOpenWidth(measured: number, min = 128): number {
  const w = Number.isFinite(measured) && measured > 0 ? measured : 0;
  return Math.max(w, min);
}

/** 表单限高公式：min(24rem, max(8rem, available-height - 6rem)) */
export function popupMaxHeight(available: number): number {
  const avail = Number.isFinite(available) ? available : 0;
  return Math.min(POPUP_MAX_HEIGHT, Math.max(POPUP_MIN_HEIGHT, avail - POPUP_FOOTER_RESERVE));
}

/** 默认向上（side=top）；上方放不下且下方空间更大时翻转 */
export function choosePopupSide(spaceAbove: number, spaceBelow: number): 'above' | 'below' {
  const above = Number.isFinite(spaceAbove) ? spaceAbove : 0;
  const below = Number.isFinite(spaceBelow) ? spaceBelow : 0;
  if (above >= 160) {
    return 'above';
  }
  return below >= above ? 'below' : 'above';
}
