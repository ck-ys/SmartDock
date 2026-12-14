/**
 * 状态浮层（Composer 里的 .ctxpop）的横向位置（平台转向 STEP 3 手机档回修，2026-12-14）。
 *
 * 浮层宽 300px、右缘锚在圆环按钮上。桌面档圆环在输入框右缘，怎么放都在屏内；
 * 手机档圆环贴近屏幕左缘，浮层左半截会探出屏幕被裁掉（390 真机实测 x=-130，
 * 「上下文 / 计费」两行行名整段看不见）。这里只算「整体右移多少」，不发请求、不碰 DOM。
 */

/** 浮层宽度——与 Composer.vue 里 .ctxpop { width: 300px } 同值，改样式要同步改这里 */
export const CTX_POP_WIDTH = 300;

/** 浮层离屏幕左缘至少留的空隙 */
export const CTX_POP_MARGIN = 12;

/** 圆环按钮右缘的视口 x 坐标 → 浮层需要右移的像素数（本来就放得下就是 0） */
export function ctxPopShift(buttonRight: number): number {
  const left = buttonRight - CTX_POP_WIDTH;
  return left < CTX_POP_MARGIN ? Math.round(CTX_POP_MARGIN - left) : 0;
}
