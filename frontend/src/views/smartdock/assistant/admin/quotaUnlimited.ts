/**
 * Q21「无限」指定成员入口的纯逻辑（2026-12-16）。
 *
 * 口径：个人 / 团队·公司不设按人上限；「无限」是显式例外——仅 owner 或平台管理员可开启，
 * 只免按人每日回合 / 积分上限，照常记账扣费，不绕租户周池、加油包、钱包、日预算、
 * 钱包冻结与安全刹车；默认关闭，开启二次确认 + 审计留痕，可随时撤销。
 *
 * 这里的角色判断只决定页面是否显示按钮，不作为权限边界：真正拦截在后端
 * `POST /assistant/quota/unlimited`（非平台管理员一律 403，并回人话原因）。
 */

export const QUOTA_UNLIMITED_EDIT_PERM = 'smartdock:assistant:quota:edit';
export const QUOTA_UNLIMITED_SUPER_PERM = '*:*:*';
export const QUOTA_UNLIMITED_PLATFORM_PERM = 'smartdock:usage:platform';

export interface QuotaUnlimitedActor {
  userId?: string | number | null;
  roles?: readonly string[] | null;
  permissions?: readonly string[] | null;
}

export interface QuotaUnlimitedRowLike {
  unlimited?: boolean | null;
  unlimitedBy?: number | string | null;
  unlimitedAt?: string | null;
}

/**
 * 是否显示「开启无限 / 撤销无限」按钮（仅 UI 线索）：
 * - 必须带配额编辑权限（通配或 quota:edit）；
 * - 再要求平台管理员线索（超管账号 1 / superadmin 角色 / 通配权限 / 平台用量权限）。
 * 普通租户管理员即使有 quota:edit 也不会看到按钮；若权限缓存与后端不一致，后端 403 原话兜底。
 */
export function canOperateQuotaUnlimited(actor: QuotaUnlimitedActor | null | undefined): boolean {
  const roles = actor?.roles ?? [];
  const permissions = actor?.permissions ?? [];
  const allPermission = permissions.includes(QUOTA_UNLIMITED_SUPER_PERM);
  const canEdit = allPermission || permissions.includes(QUOTA_UNLIMITED_EDIT_PERM);
  const platformHint =
    String(actor?.userId ?? '') === '1' ||
    roles.includes('superadmin') ||
    allPermission ||
    permissions.includes(QUOTA_UNLIMITED_PLATFORM_PERM);
  return canEdit && platformHint;
}

export const QUOTA_UNLIMITED_CONFIRM_TITLE = '开启「无限」额度';

/** 开启前的二次确认人话文案：只免按人上限，仍照常记账并受租户钱闸 / 冻结 / 安全刹车约束，留痕可撤销 */
export function unlimitedConfirmText(name: string): string {
  return (
    `给「${name}」开启「无限」额度？只免按人每日回合/积分上限，仍照常记账扣费，` +
    '并受租户周池、加油包、钱包、日预算、钱包冻结与安全刹车约束；' +
    '开启与撤销会记入审计，可随时在本行撤销。'
  );
}

export function unlimitedStateText(row: QuotaUnlimitedRowLike): string {
  return row.unlimited ? '已设无限' : '未开启';
}

function fmtUnlimitedAt(value: unknown): string {
  const raw = String(value ?? '').trim();
  if (!raw) return '时间未记录';
  const m = /^(\d{4}-\d{2}-\d{2})[T ](\d{2}:\d{2})/.exec(raw);
  return m ? `${m[1]} ${m[2]}` : raw;
}

/** 已设无限时的留痕文案（操作人 / 时间 / 已记审计）；未开启返回空串 */
export function unlimitedTraceText(row: QuotaUnlimitedRowLike): string {
  if (!row.unlimited) return '';
  const byRaw = row.unlimitedBy;
  const hasBy = byRaw !== null && byRaw !== undefined && String(byRaw).trim() !== '';
  const who = hasBy ? `操作人 #${String(byRaw).trim()}` : '操作人未记录';
  return `已设无限 · ${who} · ${fmtUnlimitedAt(row.unlimitedAt)}（已记审计）`;
}

/** 失败提示：优先后端 msg / HTTP 响应 msg（如 403 原话），网络类英文错误回落人话兜底 */
export function quotaUnlimitedErrorMessage(error: unknown, fallback: string): string {
  const e = error as
    | {
        msg?: unknown;
        message?: unknown;
        response?: { data?: { msg?: unknown } };
      }
    | null
    | undefined;
  const candidates = [e?.msg, e?.response?.data?.msg];
  for (const candidate of candidates) {
    if (typeof candidate === 'string' && candidate.trim()) return candidate.trim();
  }
  const message = typeof e?.message === 'string' ? e.message.trim() : '';
  if (message && /[\u4e00-\u9fa5]/.test(message)) return message;
  return fallback;
}
