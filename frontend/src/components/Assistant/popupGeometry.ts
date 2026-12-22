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

/** 弹层与触发按钮的间距（px） */
export const POPUP_GAP = 8;

/**
 * 专家选择弹层用（2026-12-22，390 真机顶部被裁后加）：按「弹层实际要多高」和「上下各有多少不被裁掉的空间」定朝向与限高。
 * 与 choosePopupSide 的区别：那边只看固定 160 门槛、按视口算；这边要的是弹层自然高度，空间按会裁掉溢出内容的最近祖先量。
 * 规则：默认朝上；朝上放得下 → 朝上；否则下方放得下 → 朝下；两边都放不下 → 取大的一边并限高（不低于 minRoom）。
 * maxHeight = 不被裁切的前提下允许的最大高度；放得下时等于弹层自然高度。
 */
export function fitPopupVertical(
  spaceAbove: number,
  spaceBelow: number,
  wantedHeight: number,
  minRoom = 160
): { below: boolean; maxHeight: number } {
  const above = Math.max(0, Number.isFinite(spaceAbove) ? spaceAbove : 0);
  const below = Math.max(0, Number.isFinite(spaceBelow) ? spaceBelow : 0);
  const wanted = Math.max(0, Number.isFinite(wantedHeight) ? wantedHeight : 0);
  if (wanted + POPUP_GAP <= above) {
    return { below: false, maxHeight: wanted };
  }
  if (wanted + POPUP_GAP <= below) {
    return { below: true, maxHeight: wanted };
  }
  return { below: below > above, maxHeight: Math.max(minRoom, Math.max(above, below) - POPUP_GAP) };
}
