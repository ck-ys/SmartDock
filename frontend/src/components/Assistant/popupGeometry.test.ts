import { describe, expect, it } from 'vitest';
import { POPUP_GAP, choosePopupSide, clampOpenWidth, fitPopupVertical, popupMaxHeight } from './popupGeometry';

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

describe('专家选择弹层：按实际高度与裁切边界定上下（2026-12-22，390 真机被裁后加）', () => {
  // 下面四组的数都是真机量到的：按钮顶到裁切容器顶 / 底的距离、弹层自然高度
  it('1440：上方放得下 → 朝上、不限高', () => {
    expect(fitPopupVertical(399, 451, 260)).toEqual({ below: false, maxHeight: 260 });
  });

  it('390 顶上有「默认密码」横幅：上方 286 放不下 310 → 朝下', () => {
    expect(fitPopupVertical(286, 490, 310)).toEqual({ below: true, maxHeight: 310 });
  });

  it('390 没有横幅、3 位专家：上方 322 刚好放下 310 + 间距 → 仍朝上', () => {
    expect(fitPopupVertical(322, 490, 310)).toEqual({ below: false, maxHeight: 310 });
  });

  it('390 没有横幅、17 位专家（弹层顶到 360 上限）：上方放不下 → 朝下', () => {
    expect(fitPopupVertical(322, 490, 360)).toEqual({ below: true, maxHeight: 360 });
  });

  it('两边都放不下：取大的一边，并把弹层限到那边放得下的高度', () => {
    expect(fitPopupVertical(200, 150, 360)).toEqual({ below: false, maxHeight: 200 - POPUP_GAP });
    expect(fitPopupVertical(150, 200, 360)).toEqual({ below: true, maxHeight: 200 - POPUP_GAP });
  });

  it('两边都很矮：限高不低于 160（再矮就只剩搜索框），且仍取大的一边', () => {
    expect(fitPopupVertical(80, 60, 360)).toEqual({ below: false, maxHeight: 160 });
    expect(fitPopupVertical(60, 80, 360)).toEqual({ below: true, maxHeight: 160 });
  });

  it('量不到的数（NaN / 负数）一律当 0，不产出 NaN 限高；两边都是 0 时保持默认朝上', () => {
    expect(fitPopupVertical(Number.NaN, -5, 300)).toEqual({ below: false, maxHeight: 160 });
    expect(fitPopupVertical(400, 400, Number.NaN)).toEqual({ below: false, maxHeight: 0 });
  });

  it('两边一样大且都放不下：平局取默认朝上', () => {
    expect(fitPopupVertical(200, 200, 360)).toEqual({ below: false, maxHeight: 200 - POPUP_GAP });
  });

  it('旧规则解释了为什么会裁：只看固定 160 门槛，322 / 490 会选朝上', () => {
    expect(choosePopupSide(322, 490)).toBe('above');
  });
});

describe('专家选择弹层 · 边界值（刚好放不下 / 容器比弹层矮 / 20 行）', () => {
  it('刚好放下：上方 = 自然高 + 间距时仍朝上，少 1px 就翻朝下；下方刚好放下同样成立', () => {
    expect(fitPopupVertical(318, 490, 310)).toEqual({ below: false, maxHeight: 310 });
    expect(fitPopupVertical(317, 490, 310)).toEqual({ below: true, maxHeight: 310 });
    expect(fitPopupVertical(100, 318, 310)).toEqual({ below: true, maxHeight: 310 });
  });

  it('容器比弹层矮：上下都不够且都小于自然高，取大边并限高到空间 - 间距', () => {
    expect(fitPopupVertical(300, 250, 600)).toEqual({ below: false, maxHeight: 292 });
    expect(fitPopupVertical(250, 300, 600)).toEqual({ below: true, maxHeight: 292 });
  });

  it('20 行列表自然高约 680 先被选择器限到 360：上方 322 放不下 360 + 间距 → 朝下', () => {
    const natural = 20 * 34;
    expect(natural).toBeGreaterThan(360);
    expect(fitPopupVertical(322, 490, Math.min(360, natural))).toEqual({ below: true, maxHeight: 360 });
  });
});
