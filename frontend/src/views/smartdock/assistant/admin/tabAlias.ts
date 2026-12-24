/**
 * 管理页地址参数 → 页签（板 B4 并入文件页，2026-12-12）。
 *
 * 旧链接 ?tab=files 不停用：转到「运行与存储」，并滚到「会话文件」一节（section=storage）。
 * 认识的值原样返回；不认识 / 空值一律回落总览——和以前 `TAB_KEYS.includes(...) ? : 'overview'` 一致。
 */
export const ADMIN_TABS = ['overview', 'caps', 'rules', 'runtime', 'ops', 'agents'] as const;
export type AdminTab = (typeof ADMIN_TABS)[number];

export interface AdminTabTarget {
  tab: AdminTab;
  section?: 'storage';
}

export function resolveAdminTab(raw: unknown): AdminTabTarget {
  const s = String(raw ?? '').trim();
  if (s === 'files') return { tab: 'runtime', section: 'storage' };
  if ((ADMIN_TABS as readonly string[]).includes(s)) return { tab: s as AdminTab };
  return { tab: 'overview' };
}
