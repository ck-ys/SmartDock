import { describe, expect, it } from 'vitest';
import { choosePopupSide, clampOpenWidth, popupMaxHeight } from './popupGeometry';

describe('Q10/Q11/Q12 弹层几何纯函数', () => {
  it('宽度锁：打开前测量并锁到 max(原宽, 8rem)', () => {
    expect(clampOpenWidth(176)).toBe(176);
    expect(clampOpenWidth(64)).toBe(128);
    expect(clampOpenWidth(0)).toBe(128);
  });

  it('Q12 限高公式 min(24rem, max(8rem, available - 6rem))', () => {
    expect(popupMaxHeight(900)).toBe(384);
    expect(popupMaxHeight(500)).toBe(384);
    expect(popupMaxHeight(300)).toBe(204);
    expect(popupMaxHeight(160)).toBe(128);
    expect(popupMaxHeight(0)).toBe(128);
  });

  it('Q12 默认向上，空间不足且下方更大时翻转向下', () => {
    expect(choosePopupSide(300, 100)).toBe('above');
    expect(choosePopupSide(100, 400)).toBe('below');
    expect(choosePopupSide(120, 120)).toBe('below');
    expect(choosePopupSide(200, 500)).toBe('above');
    expect(choosePopupSide(80, 80)).toBe('below');
  });
});
