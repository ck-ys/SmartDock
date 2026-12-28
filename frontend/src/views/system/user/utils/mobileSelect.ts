/**
 * Q7 手机档用户管理：角色标签 / 选择模式 / 批量删除的纯函数判定。
 * 纯函数不碰浏览器对象，node 环境可直接单测。
 */

export interface MobileUserLike {
  userId?: string | number | null;
}

export interface MobileRoleLike {
  roleId?: string | number | null;
  roleName?: string | null;
}

export interface MobileRoleTag {
  roleId: string | number;
  roleName: string;
}

export type ProtectedPredicate<T extends MobileUserLike> = (row: T) => boolean;

/** 手机卡片姓名旁的角色标签：无角色 / 空角色名不渲染；roleId 缺失时用下标兜底 key */
export function mobileRoleTags(row: { roles?: MobileRoleLike[] | null } | null | undefined): MobileRoleTag[] {
  if (!row || !Array.isArray(row.roles)) return [];
  const tags: MobileRoleTag[] = [];
  row.roles.forEach((role, index) => {
    const roleName = String(role?.roleName ?? '').trim();
    if (!roleName) return;
    tags.push({ roleId: role?.roleId ?? index, roleName });
  });
  return tags;
}

/** 当前页可勾选用户（受保护账号不可勾） */
export function selectableMobileRows<T extends MobileUserLike>(
  rows: T[] | null | undefined,
  isProtected: ProtectedPredicate<T>
): T[] {
  if (!Array.isArray(rows)) return [];
  return rows.filter((row) => row != null && row.userId != null && !isProtected(row));
}

/** 当前页可勾选用户 id（全选目标；只取当前页，不跨页） */
export function selectableMobileUserIds<T extends MobileUserLike>(
  rows: T[] | null | undefined,
  isProtected: ProtectedPredicate<T>
): Array<string | number> {
  return selectableMobileRows(rows, isProtected).map((row) => row.userId as string | number);
}

/** 单个用户是否已勾选（按字符串比较，防雪花 ID number/string 混型） */
export function isMobileUserSelected(selectedIds: Array<string | number> | null | undefined, row: MobileUserLike | null | undefined): boolean {
  if (!row || row.userId == null || !Array.isArray(selectedIds)) return false;
  const key = String(row.userId);
  return selectedIds.some((id) => String(id) === key);
}

/** 勾选 / 取消单个用户：受保护账号忽略；checked 省略时按当前状态取反 */
export function toggleMobileUserSelection<T extends MobileUserLike>(
  selectedIds: Array<string | number>,
  row: T,
  isProtected: ProtectedPredicate<T>,
  checked?: boolean
): Array<string | number> {
  if (!row || row.userId == null || isProtected(row)) return [...selectedIds];
  const exists = isMobileUserSelected(selectedIds, row);
  const nextChecked = checked ?? !exists;
  if (nextChecked) {
    return exists ? [...selectedIds] : [...selectedIds, row.userId];
  }
  const key = String(row.userId);
  return selectedIds.filter((id) => String(id) !== key);
}

/** 已选 id 对应当前页仍存在且可勾的行（跨页 / 刷新后的旧 ids 自动丢弃） */
export function selectedMobileRows<T extends MobileUserLike>(
  rows: T[] | null | undefined,
  selectedIds: Array<string | number> | null | undefined,
  isProtected: ProtectedPredicate<T>
): T[] {
  if (!Array.isArray(rows) || !Array.isArray(selectedIds) || !selectedIds.length) return [];
  const wanted = new Set(selectedIds.map((id) => String(id)));
  return rows.filter((row) => row != null && row.userId != null && wanted.has(String(row.userId)) && !isProtected(row));
}

/** 底部「已选 N 人」的 N：只数当前页仍存在且可勾的已选行 */
export function countMobileSelection<T extends MobileUserLike>(
  rows: T[] | null | undefined,
  selectedIds: Array<string | number> | null | undefined,
  isProtected: ProtectedPredicate<T>
): number {
  return selectedMobileRows(rows, selectedIds, isProtected).length;
}

/** 是否已全选当前页可勾选用户（当前页没有可勾选用户时不算全选，全选按钮置灰） */
export function isAllMobileSelectableSelected<T extends MobileUserLike>(
  rows: T[] | null | undefined,
  selectedIds: Array<string | number> | null | undefined,
  isProtected: ProtectedPredicate<T>
): boolean {
  const selectableIds = selectableMobileUserIds(rows, isProtected);
  if (!selectableIds.length) return false;
  const selected = new Set((selectedIds ?? []).map((id) => String(id)));
  return selectableIds.every((id) => selected.has(String(id)));
}

/** 批量删除入参：把当前页选中行整理成 ids + selectedRows（供无参 handleDelete 使用） */
export function buildMobileBatchDeletePayload<T extends MobileUserLike>(
  rows: T[] | null | undefined,
  selectedIds: Array<string | number> | null | undefined,
  isProtected: ProtectedPredicate<T>
): { ids: Array<string | number>; rows: T[] } {
  const targets = selectedMobileRows(rows, selectedIds, isProtected);
  return { ids: targets.map((row) => row.userId as string | number), rows: targets };
}
