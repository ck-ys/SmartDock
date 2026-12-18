import { describe, expect, it } from 'vitest';
import {
  BLOCKED_STATS_DAYS,
  normalizeBlockedCapabilityStats
} from './blockedCapabilityStats';

describe('被挡记录统计归一', () => {
  it('默认窗口 7 天；空值按零值与空列表处理', () => {
    expect(BLOCKED_STATS_DAYS).toBe(7);
    expect(normalizeBlockedCapabilityStats(null)).toEqual({
      todayCount: 0,
      tenantTodayCount: 0,
      total: 0,
      byDay: [],
      byTenant: []
    });
  });

  it('保留今日 / 本租户今日 / 窗口总数 / 按天 / 按租户，租户名缺失回退 tenantId', () => {
    expect(
      normalizeBlockedCapabilityStats({
        todayCount: 2,
        tenantTodayCount: 1,
        total: '6',
        byDay: [{ day: '2026-12-18', count: 2 }],
        byTenant: [
          { tenantId: '000000', tenantName: '默认企业', count: 6 },
          { tenantId: 't-2', tenantName: '  ', count: '1' }
        ]
      })
    ).toEqual({
      todayCount: 2,
      tenantTodayCount: 1,
      total: 6,
      byDay: [{ day: '2026-12-18', count: 2 }],
      byTenant: [
        { tenantId: '000000', tenantName: '默认企业', count: 6 },
        { tenantId: 't-2', tenantName: 't-2', count: 1 }
      ]
    });
  });

  it('过滤畸形行与负数，未知结构不崩', () => {
    expect(
      normalizeBlockedCapabilityStats({
        todayCount: -3,
        tenantTodayCount: 'x',
        total: NaN,
        byDay: [{ day: '', count: 3 }, { day: '2026-12-17', count: -1 }, null],
        byTenant: [{ tenantId: '', count: 2 }, { tenantId: 't-3', count: 0 }]
      })
    ).toEqual({
      todayCount: 0,
      tenantTodayCount: 0,
      total: 0,
      byDay: [{ day: '2026-12-17', count: 0 }],
      byTenant: [{ tenantId: 't-3', tenantName: 't-3', count: 0 }]
    });
  });
});
