import { describe, expect, it } from 'vitest';
import { countUserMoreFilters } from './filterBar';

describe('用户管理 · 更多筛选生效数量', () => {
  it('空条件 / 全空白 / 空日期区间 → 0', () => {
    expect(countUserMoreFilters({})).toBe(0);
    expect(countUserMoreFilters({ nickName: '', phonenumber: '   ', dateRange: ['', ''] })).toBe(0);
    expect(countUserMoreFilters({ dateRange: null })).toBe(0);
    expect(countUserMoreFilters({ nickName: null, phonenumber: undefined })).toBe(0);
  });

  it('收起项各自生效并累加；日期区间整条只算 1 个条件', () => {
    expect(countUserMoreFilters({ nickName: '张三' })).toBe(1);
    expect(countUserMoreFilters({ phonenumber: '13800000000' })).toBe(1);
    expect(countUserMoreFilters({ dateRange: ['2026-12-01', '2026-12-26'] })).toBe(1);
    expect(countUserMoreFilters({ dateRange: ['2026-12-01', ''] })).toBe(1);
    expect(countUserMoreFilters({ nickName: '张三', phonenumber: '13800000000', dateRange: ['2026-12-01', '2026-12-26'] })).toBe(3);
  });
});
