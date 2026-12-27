/**
 * 用量与成本页明细筛选口径（2026-12-26 Q6-1）：
 * 主条保留调用方 / 状态；收起的场景、配置 ID、时间范围用于「更多筛选」计数。
 */
export interface UsageMoreFilterState {
  scene?: string | null;
  configId?: string | number | null;
  timeRange?: readonly (string | null | undefined)[] | null;
}

const hasValue = (value?: string | number | null): boolean => value != null && String(value).trim() !== '';

const hasTimeRange = (range?: readonly (string | null | undefined)[] | null): boolean =>
  Array.isArray(range) && range.some((value) => value != null && String(value).trim() !== '');

export function countUsageMoreFilters(state: UsageMoreFilterState): number {
  let count = 0;
  if (hasValue(state.scene)) count += 1;
  if (hasValue(state.configId)) count += 1;
  if (hasTimeRange(state.timeRange)) count += 1;
  return count;
}
