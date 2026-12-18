import { describe, expect, it } from 'vitest';
import { formatFinalMultiplier } from './modelRate';

describe('formatFinalMultiplier', () => {
  it('正常倍率两位小数 + x', () => {
    expect(formatFinalMultiplier({ free: false, costKnown: true, finalMultiplier: 1.12 })).toBe('1.12x');
    expect(formatFinalMultiplier({ free: false, costKnown: true, finalMultiplier: '0.93' })).toBe('0.93x');
    expect(formatFinalMultiplier({ free: false, costKnown: true, finalMultiplier: 0 })).toBe('0.00x');
  });

  it('免费档固定 0.00x，即使厂商倍率不是 1', () => {
    expect(formatFinalMultiplier({ free: true, costKnown: true, finalMultiplier: 0 })).toBe('0.00x');
    expect(formatFinalMultiplier({ free: true, costKnown: true, finalMultiplier: 5 })).toBe('0.00x');
  });

  it('缺价显示 —，绝不编 0', () => {
    expect(formatFinalMultiplier({ free: false, costKnown: false, finalMultiplier: null })).toBe('—');
    expect(formatFinalMultiplier({ free: false, costKnown: true, finalMultiplier: null })).toBe('—');
    expect(formatFinalMultiplier({ free: false, costKnown: false, finalMultiplier: 0 })).toBe('—');
    expect(formatFinalMultiplier(null)).toBe('—');
  });

  it('坏值显示 —', () => {
    expect(formatFinalMultiplier({ free: false, costKnown: true, finalMultiplier: 'abc' })).toBe('—');
    expect(formatFinalMultiplier({ free: false, costKnown: true, finalMultiplier: '   ' })).toBe('—');
    expect(formatFinalMultiplier({ free: false, costKnown: true, finalMultiplier: -0.2 })).toBe('—');
  });

  it('正成本舍入成 0.00 显示 <0.01x，不冒充免费 0.00x', () => {
    expect(formatFinalMultiplier({ free: false, costKnown: true, finalMultiplier: 0, rateUnderflow: true })).toBe('<0.01x');
    expect(formatFinalMultiplier({ free: false, costKnown: true, finalMultiplier: '0.00', rateUnderflow: true })).toBe('<0.01x');
    // 免费优先：即使下发了 underflow 标记也仍是 0.00x
    expect(formatFinalMultiplier({ free: true, costKnown: true, finalMultiplier: 0, rateUnderflow: true })).toBe('0.00x');
    // 缺价优先显示 —
    expect(formatFinalMultiplier({ free: false, costKnown: false, finalMultiplier: null, rateUnderflow: true })).toBe('—');
  });
});
