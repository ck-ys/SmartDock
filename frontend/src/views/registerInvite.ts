import type { InviteInfoVO } from '@/api/types';

export interface RegisterInviteView {
  tenantName: string;
  roleName: string;
  expireAt: string | null;
}

/** 读取 ?invite= 中的邀请码：数组取第一个、去首尾空格、缺失为空串 */
export function normalizeInviteCode(raw: unknown): string {
  const value = Array.isArray(raw) ? raw[0] : raw;
  if (value == null) return '';
  return String(value).trim();
}

/**
 * 邀请链接是否可用：必须同时有邀请码且后端返回 valid=true。
 * 无效/过期/缺失统一返回 null，由页面展示「联系管理员重新邀请」引导，不显示注册表单。
 */
export function evaluateInviteInfo(code: string, payload: InviteInfoVO | null | undefined): RegisterInviteView | null {
  if (!normalizeInviteCode(code)) return null;
  if (!payload || payload.valid !== true) return null;
  const tenantName = String(payload.tenantName ?? '').trim();
  const roleName = String(payload.roleName ?? '').trim();
  return {
    tenantName: tenantName || '—',
    roleName: roleName || '—',
    expireAt: payload.expireAt ?? null
  };
}
