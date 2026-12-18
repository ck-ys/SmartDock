import type { UserInviteStatus } from '@/api/system/user/types';

/** 邀请记录状态 → 文字徽章（状态用文字标识，不只靠颜色） */
const INVITE_STATUS_META: Record<UserInviteStatus, { label: string; tagType: ElTagType }> = {
  PENDING: { label: '待使用', tagType: 'warning' },
  USED: { label: '已使用', tagType: 'success' },
  EXPIRED: { label: '已过期', tagType: 'info' },
  REVOKED: { label: '已撤销', tagType: 'danger' }
};

export function inviteStatusMeta(status: string): { label: string; tagType: ElTagType } {
  return INVITE_STATUS_META[status as UserInviteStatus] ?? { label: status || '未知', tagType: 'info' };
}

/** 只有待使用的邀请可以撤销；已使用/已过期/已撤销都不再给操作 */
export function isInviteRevocable(status: string): boolean {
  return status === 'PENDING';
}

/**
 * 用当前站点 origin + 后端返回的 invitePath 拼完整邀请链接；
 * 后端未给 invitePath 时用 token 拼 /register?invite= 兜底。
 */
export function buildInviteLink(origin: string, invite: { token?: string | null; invitePath?: string | null }): string {
  const base = String(origin ?? '').replace(/\/+$/, '');
  const path = String(invite?.invitePath ?? '').trim();
  if (path) {
    if (/^https?:\/\//i.test(path)) return path;
    return `${base}${path.startsWith('/') ? '' : '/'}${path}`;
  }
  const token = String(invite?.token ?? '').trim();
  if (!token) return '';
  return `${base}/register?invite=${encodeURIComponent(token)}`;
}

export interface TransferDeploymentLike {
  /** 当前登录者是不是 owner */
  owner?: boolean | null;
  ownerUserId?: string | number | null;
  version?: number | null;
}

export interface TransferUserLike {
  userId?: string | number | null;
  userName?: string;
  nickName?: string;
  status?: string;
}

/**
 * owner 行「转交负责人」入口条件：必须是当前部署 owner（owner=true），
 * ownerUserId / version 数据齐全，且该行就是 owner 本人。数据不全时不显示，避免带错版本或误转交。
 */
export function canShowTransferOwner(
  row: { userId?: string | number | null } | null | undefined,
  deployment: TransferDeploymentLike | null | undefined,
  currentUserId?: string | number | null
): boolean {
  if (!deployment || !row) return false;
  if (deployment.owner !== true) return false;
  if (deployment.ownerUserId == null || deployment.version == null) return false;
  if (row.userId == null) return false;
  if (String(row.userId) !== String(deployment.ownerUserId)) return false;
  if (currentUserId != null && String(currentUserId) !== '' && String(currentUserId) !== String(deployment.ownerUserId)) {
    return false;
  }
  return true;
}

/**
 * 转交候选过滤：仅当前列表里已启用（status='0'）、非本人、非当前 owner 的成员。
 * 候选来自当前租户的用户列表接口（避免跨租户），调用方负责说明分页上限。
 */
export function filterTransferCandidates<T extends TransferUserLike>(
  users: readonly T[],
  ownerUserId: string | number | null | undefined,
  currentUserId?: string | number | null
): T[] {
  const excluded = new Set<string>();
  if (ownerUserId != null) excluded.add(String(ownerUserId));
  if (currentUserId != null && String(currentUserId) !== '') excluded.add(String(currentUserId));
  return users.filter((user) => {
    if (!user || user.userId == null) return false;
    if (user.status !== '0') return false;
    return !excluded.has(String(user.userId));
  });
}

/** 二次确认：输入的目标登录账号必须与所选成员账号一致 */
export function isTransferConfirmed(input: string, targetUserName: string | null | undefined): boolean {
  const value = String(input ?? '').trim();
  const expected = String(targetUserName ?? '').trim();
  return value.length > 0 && value === expected;
}
