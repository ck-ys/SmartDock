import type { DeployMode } from '@/api/smartdock/deployment';

/**
 * 按部署形态收放左栏「管理」组（工单 F2 §3.3，计划 §4.1）。
 * 只决定显隐，不改权限；后端权限点与模块闸照旧生效。
 */
export type ManageKey = 'models' | 'usage' | 'settings' | 'members' | 'tenants' | 'packages' | 'matrix' | 'audit';

export interface NavContext {
  isOwner: boolean;
  isSuperAdmin: boolean;
}

const BASE_MANAGE: ManageKey[] = ['models', 'usage', 'settings'];

/** 「管理」这一组要不要出现：非 owner 且非超管的人在任何形态下都没有 */
export function showAdminEntry(_mode: DeployMode, ctx: NavContext): boolean {
  return ctx.isOwner || ctx.isSuperAdmin;
}

/**
 * 有序的管理项：
 * - Solo：模型与钥匙 / 用量 / 系统设置
 * - Shared：再加成员（成员页只有 owner 看得到）
 * - Org：成员、租户、套餐、权限矩阵、审计、模型与钥匙、用量、系统设置
 */
export function visibleManage(mode: DeployMode, ctx: NavContext): ManageKey[] {
  if (!showAdminEntry(mode, ctx)) return [];
  if (mode === 'org') {
    return ['members', 'tenants', 'packages', 'matrix', 'audit', ...BASE_MANAGE];
  }
  if (mode === 'shared') {
    // 工单原文：Shared 只有 owner 看得到 members；平台超管按兜底规则仍有「管理」组
    return ctx.isOwner ? [...BASE_MANAGE, 'members'] : [...BASE_MANAGE];
  }
  return [...BASE_MANAGE];
}
