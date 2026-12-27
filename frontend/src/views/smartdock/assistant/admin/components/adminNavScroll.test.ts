import { describe, expect, it } from 'vitest';
import { navScrollState, navScrollStep } from './adminNavScroll';

describe('AdminNav 页签横滑纯函数（工单5 M390-04）', () => {
  it('navScrollState：不溢出时不需要箭头；溢出时按滚到的位置决定左右能否再滚', () => {
    expect(navScrollState({ scrollLeft: 0, scrollWidth: 320, clientWidth: 320 })).toEqual({
      overflow: false,
      canLeft: false,
      canRight: false
    });
    expect(navScrollState({ scrollLeft: 0, scrollWidth: 640, clientWidth: 320 })).toEqual({
      overflow: true,
      canLeft: false,
      canRight: true
    });
    expect(navScrollState({ scrollLeft: 160, scrollWidth: 640, clientWidth: 320 })).toEqual({
      overflow: true,
      canLeft: true,
      canRight: true
    });
    expect(navScrollState({ scrollLeft: 320, scrollWidth: 640, clientWidth: 320 })).toEqual({
      overflow: true,
      canLeft: true,
      canRight: false
    });
  });

  it('navScrollState：临界抖动（0.5px 舍入）不算可滚；非法值按 0 处理', () => {
    expect(navScrollState({ scrollLeft: 0.4, scrollWidth: 640, clientWidth: 320 }).canLeft).toBe(false);
    expect(navScrollState({ scrollLeft: 319.6, scrollWidth: 640, clientWidth: 320 }).canRight).toBe(false);
    expect(navScrollState({ scrollLeft: NaN, scrollWidth: NaN, clientWidth: NaN })).toEqual({
      overflow: false,
      canLeft: false,
      canRight: false
    });
  });

  it('navScrollStep：一次滚一屏的 80%，至少 120px，且不超过剩余距离', () => {
    expect(navScrollStep(320, 320)).toBe(256);
    expect(navScrollStep(200, 500)).toBe(160);
    expect(navScrollStep(100, 500)).toBe(120);
    expect(navScrollStep(320, 50)).toBe(50);
    expect(navScrollStep(320, 0)).toBe(0);
    expect(navScrollStep(0, 0)).toBe(0);
    expect(navScrollStep(NaN, 500)).toBe(120);
    expect(navScrollStep(NaN, 100)).toBe(100);
  });
});
