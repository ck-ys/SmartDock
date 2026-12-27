/**
 * 用户管理页筛选条口径（2026-12-26 Q6-1）：
 * 主条保留登录账号 / 状态；收起的用户昵称、手机号码、创建时间用于「更多筛选」计数。
 */
export interface UserMoreFilterState {
  nickName?: string | null;
  phonenumber?: string | null;
  dateRange?: readonly (string | null | undefined)[] | null;
}

const hasText = (value?: string | null): boolean => value != null && String(value).trim() !== '';

const hasDateRange = (range?: readonly (string | null | undefined)[] | null): boolean =>
  Array.isArray(range) && range.some((value) => value != null && String(value).trim() !== '');

export function countUserMoreFilters(state: UserMoreFilterState): number {
  let count = 0;
  if (hasText(state.nickName)) count += 1;
  if (hasText(state.phonenumber)) count += 1;
  if (hasDateRange(state.dateRange)) count += 1;
  return count;
}
