/**
 * 被挡记录管理台统计纯函数（2026-12-18，OCR P1 回修）。
 *
 * 后端 GET /assistant/admin/blocked-capability/stats 的字段：
 * todayCount / tenantTodayCount / total / byDay[{day,count}] / byTenant[{tenantId,tenantName,count}]。
 * 这里只做显示前归一：缺字段按 0 / 空列表，畸形行过滤，租户名缺失回退 tenantId；
 * 统计卡只展示计数，不接触 needText 原文。
 */
export const BLOCKED_STATS_DAYS = 7;

export interface BlockedCapabilityDayCount {
  day: string;
  count: number;
}

export interface BlockedCapabilityTenantCount {
  tenantId: string;
  tenantName: string;
  count: number;
}

export interface BlockedCapabilityStatsView {
  todayCount: number;
  tenantTodayCount: number;
  total: number;
  byDay: BlockedCapabilityDayCount[];
  byTenant: BlockedCapabilityTenantCount[];
}

function countOf(value: unknown): number {
  const n = typeof value === 'number' ? value : typeof value === 'string' && value.trim() ? Number(value) : 0;
  return Number.isFinite(n) && n > 0 ? Math.floor(n) : 0;
}

function textOf(value: unknown): string {
  return typeof value === 'string' ? value.trim() : '';
}

export function normalizeBlockedCapabilityStats(raw: unknown): BlockedCapabilityStatsView {
  const src = raw && typeof raw === 'object' ? (raw as Record<string, unknown>) : {};
  const byDay = Array.isArray(src.byDay)
    ? src.byDay
        .map((row) => {
          const item = row && typeof row === 'object' ? (row as Record<string, unknown>) : {};
          const day = textOf(item.day);
          return day ? { day, count: countOf(item.count) } : null;
        })
        .filter((row): row is BlockedCapabilityDayCount => row !== null)
    : [];
  const byTenant = Array.isArray(src.byTenant)
    ? src.byTenant
        .map((row) => {
          const item = row && typeof row === 'object' ? (row as Record<string, unknown>) : {};
          const tenantId = textOf(item.tenantId);
          const tenantName = textOf(item.tenantName) || tenantId;
          return tenantId ? { tenantId, tenantName, count: countOf(item.count) } : null;
        })
        .filter((row): row is BlockedCapabilityTenantCount => row !== null)
    : [];
  return {
    todayCount: countOf(src.todayCount),
    tenantTodayCount: countOf(src.tenantTodayCount),
    total: countOf(src.total),
    byDay,
    byTenant
  };
}
