/**
 * 状态浮层横向位置的接线守卫（平台转向 STEP 3 手机档回修，2026-12-14）。
 *
 * 修前真机（390）：浮层 x=-130、宽 300，左半截探出屏幕被裁掉。
 * 纯函数算出「右移多少」不等于页面用了它——读源码钉住两处：方向同步时一并算位移、浮层节点挂上位移。
 */
import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

const composer = readFileSync(resolve(__dirname, 'Composer.vue'), 'utf8');

describe('状态浮层横向位移的接线', () => {
  it('浮层宽度常量与样式同值（320px）', () => {
    expect(composer).toMatch(/\.ctxpop \{[\s\S]{0,260}width: 320px;/);
  });
  it('同步弹层方向时一并算右移量（手机档传视口宽，贴屏右 12px）', () => {
    expect(composer).toContain('ctxPopShiftX.value = ctxPopShift(r.right, window.innerWidth)');
  });
  it('浮层节点挂上位移', () => {
    expect(composer).toContain(
      `:style="ctxPopShiftX ? { transform: 'translateX(' + ctxPopShiftX + 'px)' } : undefined"`
    );
  });
  it('点击后的边缘补偿也走 ctxPopShiftX，不再直接写 el.style.transform（两处写同一内联属性会互相覆盖）', () => {
    expect(composer).not.toMatch(/el\.style\.transform\s*=/);
    expect(composer).toContain('ctxPopShiftX.value = Math.round(ctxPopShiftX.value + dx)');
  });
});
