/**
 * 状态浮层横向位移（平台转向 STEP 3 手机档回修，2026-12-14）。
 * 数字来源：修前真机 390 档圆环右缘 x≈170、浮层 x=-130；1440 档圆环右缘 x=971。
 */
import { describe, expect, it } from 'vitest';
import { CTX_POP_MARGIN, CTX_POP_WIDTH, ctxPopShift } from './ctxPopGeometry';

describe('ctxPopShift', () => {
  it('桌面档：圆环在输入框右缘，浮层本来就全在屏内，不位移', () => {
    expect(ctxPopShift(971)).toBe(0);
  });
  it('390 手机档（修前真机）：浮层左缘探出 150px，右移 162 回到离左缘 12px', () => {
    expect(ctxPopShift(170)).toBe(162);
  });
  it('圆环正好贴着左缘（x=0）：右移 = 宽度 + 空隙', () => {
    expect(ctxPopShift(0)).toBe(CTX_POP_WIDTH + CTX_POP_MARGIN);
  });
  it('边界：左缘正好落在空隙线上不位移；再多出 1px 就右移 1px', () => {
    expect(ctxPopShift(CTX_POP_WIDTH + CTX_POP_MARGIN)).toBe(0);
    expect(ctxPopShift(CTX_POP_WIDTH + CTX_POP_MARGIN - 1)).toBe(1);
  });
  it('亚像素右缘四舍五入成整数位移', () => {
    expect(ctxPopShift(170.4)).toBe(162);
    expect(ctxPopShift(169.5)).toBe(163);
  });
  it('390 手机档传入视口宽：浮层右缘贴屏右 12px（x=58..378），不再偏左', () => {
    expect(ctxPopShift(286, 390)).toBe(92);
  });
  it('桌面窄抽屉不传视口宽：仍按左缘 12px 夹紧，不跳到屏幕右侧', () => {
    expect(ctxPopShift(286)).toBe(46);
  });
});
