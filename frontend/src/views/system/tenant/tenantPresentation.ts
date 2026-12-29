/**
 * 租户管理页展示与同步判断（Q3.2 / Q8.5）。
 * - 同步套餐接口要求 packageId 必填：套餐库为空或租户未绑套餐时，点了必失败，按钮应置灰并说明原因；
 * - 社会信用代码为 0 / 空时，页面显示「未填写」。
 */
export interface TenantPackageRowLike {
  packageId?: string | number | null;
}

export const hasTenantPackageId = (row?: TenantPackageRowLike | null): boolean => {
  const raw = String(row?.packageId ?? '').trim();
  return !!raw && raw !== '0';
};

export const canSyncTenantPackage = (packageCount: number, row?: TenantPackageRowLike | null): boolean => {
  const count = Number(packageCount);
  return Number.isFinite(count) && count > 0 && hasTenantPackageId(row);
};

export const syncTenantPackageTooltip = (packageCount: number, row?: TenantPackageRowLike | null): string => {
  const count = Number(packageCount);
  if (!Number.isFinite(count) || count <= 0) return '当前没有套餐，请先创建套餐';
  if (!hasTenantPackageId(row)) return '该租户还没有绑定套餐';
  return '同步套餐';
};

export const licenseNumberText = (value?: string | number | null): string => {
  const raw = String(value ?? '').trim();
  if (!raw || raw === '0') return '未填写';
  return raw;
};
