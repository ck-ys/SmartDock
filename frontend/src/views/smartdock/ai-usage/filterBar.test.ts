import { describe, expect, it } from 'vitest';
import { countUsageMoreFilters } from './filterBar';

describe('用量与成本 · 更多筛选生效数量', () => {
  it('空条件 / 全空白 / 空日期区间 → 0', () => {
    expect(countUsageMoreFilters({})).toBe(0);
    expect(countUsageMoreFilters({ scene: '', configId: '  ', timeRange: ['', ''] })).toBe(0);
    expect(countUsageMoreFilters({ scene: null, configId: undefined, timeRange: null })).toBe(0);
  });

  it('收起项各自生效并累加；日期区间整条只算 1 个条件', () => {
    expect(countUsageMoreFilters({ scene: 'sidecar:title' })).toBe(1);
    expect(countUsageMoreFilters({ configId: '1901234567890123456' })).toBe(1);
    expect(countUsageMoreFilters({ configId: 0 })).toBe(1);
    expect(countUsageMoreFilters({ timeRange: ['2026-11-01', '2026-11-30'] })).toBe(1);
    expect(countUsageMoreFilters({ timeRange: ['', '2026-11-30'] })).toBe(1);
    expect(
      countUsageMoreFilters({
        scene: 'est',
        configId: '1901234567890123456',
        timeRange: ['2026-11-01', '2026-11-30']
      })
    ).toBe(3);
  });
});
