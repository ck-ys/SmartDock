/**
 * 状态浮层（Composer 里的 .ctxpop）的横向位置（平台转向 STEP 3 手机档回修，2026-12-14）。
 *
 * 浮层宽 320px、右缘锚在圆环按钮上。桌面档圆环在输入框右缘，怎么放都在屏内；
 * 手机档圆环贴近屏幕左缘，浮层左半截会探出屏幕被裁掉（390 真机实测 x=-130，
 * 「上下文 / 计费」两行行名整段看不见）。这里只算「整体右移多少」，不发请求、不碰 DOM。
 */

/** 浮层宽度——与 Composer.vue 里 .ctxpop { width: 320px } 同值，改样式要同步改这里 */
export const CTX_POP_WIDTH = 320;

/** 浮层离屏幕左缘至少留的空隙 */
export const CTX_POP_MARGIN = 12;

/**
 * 圆环按钮右缘的视口 x 坐标 → 浮层需要右移的像素数（本来就放得下就是 0）。
 * 传 viewportWidth 且是手机档（≤560）时，优先把浮层右缘贴到屏右 12px——ZCode 手机档
 * 面板就是贴右弹出的；只贴左 12px 会留下「左 12 / 右 58」的偏置。
 */
export function ctxPopShift(buttonRight: number, viewportWidth = 0): number {
  const left = buttonRight - CTX_POP_WIDTH;
  if (left >= CTX_POP_MARGIN) {
    return 0;
  }
  const minShift = CTX_POP_MARGIN - left;
  if (viewportWidth > 0 && viewportWidth <= 560) {
    const maxShift = viewportWidth - CTX_POP_MARGIN - buttonRight;
    if (maxShift > minShift) {
      return Math.round(maxShift);
    }
  }
  return Math.round(minShift);
}
