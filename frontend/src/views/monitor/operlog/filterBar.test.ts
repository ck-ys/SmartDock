import { describe, expect, it } from 'vitest';
import { countOperLogMoreFilters } from './filterBar';

describe('操作日志 · 更多筛选生效数量', () => {
  it('空条件 / 全空白 → 0', () => {
    expect(countOperLogMoreFilters({})).toBe(0);
    expect(countOperLogMoreFilters({ operIp: '', title: '  ', businessType: '', status: '' })).toBe(0);
    expect(countOperLogMoreFilters({ operIp: null, title: undefined, businessType: null, status: undefined })).toBe(0);
  });

  it('收起项各自生效并累加；枚举值 0 / 0 也算已选', () => {
    expect(countOperLogMoreFilters({ operIp: '127.0.0.1' })).toBe(1);
    expect(countOperLogMoreFilters({ title: '用户管理' })).toBe(1);
    expect(countOperLogMoreFilters({ businessType: '2' })).toBe(1);
    expect(countOperLogMoreFilters({ businessType: 0 })).toBe(1);
    expect(countOperLogMoreFilters({ status: '0' })).toBe(1);
    expect(countOperLogMoreFilters({ status: 0 })).toBe(1);
    expect(
      countOperLogMoreFilters({ operIp: '127.0.0.1', title: '用户管理', businessType: '2', status: '1' })
    ).toBe(4);
  });
});
