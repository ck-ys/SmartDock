/**
 * 操作日志页筛选条口径（2026-12-26 Q6-1）：
 * 主条保留操作人员 / 操作时间；收起的操作地址、系统模块、类型、状态用于「更多筛选」计数。
 */
export interface OperLogMoreFilterState {
  operIp?: string | null;
  title?: string | null;
  businessType?: string | number | null;
  status?: string | number | null;
}

const hasValue = (value?: string | number | null): boolean => value != null && String(value).trim() !== '';

export function countOperLogMoreFilters(state: OperLogMoreFilterState): number {
  let count = 0;
  if (hasValue(state.operIp)) count += 1;
  if (hasValue(state.title)) count += 1;
  if (hasValue(state.businessType)) count += 1;
  if (hasValue(state.status)) count += 1;
  return count;
}
