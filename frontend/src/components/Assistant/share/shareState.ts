/**
 * Q8 会话分享纯逻辑：权限 / 有效期选项、回合选择摘要、生成门禁与 payload、
 * 分享管理状态判定、公开只读页权限判定。不碰请求与 DOM。
 */
export type SharePermission = 'private' | 'view' | 'import';
export type ShareExpiryDays = 1 | 7 | 30 | 90 | null;

export const SHARE_PERMISSIONS: ReadonlyArray<{ value: SharePermission; label: string }> = [
  { value: 'private', label: '仅自己' },
  { value: 'view', label: '凭链接查看' },
  { value: 'import', label: '凭链接导入并继续' }
];

export const SHARE_EXPIRY_OPTIONS: ReadonlyArray<{ value: ShareExpiryDays; label: string }> = [
  { value: 1, label: '1 天' },
  { value: 7, label: '7 天' },
  { value: 30, label: '30 天' },
  { value: 90, label: '90 天' },
  { value: null, label: '永久' }
];

export const DEFAULT_SHARE_PERMISSION: SharePermission = 'import';
export const DEFAULT_SHARE_EXPIRY_DAYS: ShareExpiryDays = 7;

export interface ShareTurnOption {
  /** 服务端回合序号（0 基，按未 superseded 的活跃 user 回合编号；契约 turnIndexes 按此口径） */
  index: number;
  /** 对应界面回合 id（只用于「定位」滚动；服务端有、界面没加载到的回合为空串） */
  turnId: string;
  prompt: string;
  summary: string;
  /** 有非 partial 的 assistant 回复才可勾选 */
  completed: boolean;
}

export interface ServerShareTurn {
  index: number;
  messageId?: string | number | null;
  prompt: string;
  summary: string;
  completed: boolean;
}

/**
 * Q8-S 契约 P1（2026-12-27）：回合序号以服务端为准（与公开页/分享过滤同一口径）。
 * 界面 state.turns 会夹带 HITL 合成轮、发送失败轮，且历史可能只加载最近 N 条，
 * 拿界面数组下标当 turnIndexes 会错轮/漏轮；turnId 仅用于把服务端回合对回界面回合做定位。
 */
export function buildShareTurnsFromServer(
  serverTurns: ServerShareTurn[],
  uiTurns: Array<{ id: string; question: string; msgId?: string | number | null }>
): ShareTurnOption[] {
  const byMsgId = new Map<string, string>();
  const byPrompt = new Map<string, string>();
  for (const t of uiTurns ?? []) {
    if (t.msgId !== null && t.msgId !== undefined && t.msgId !== '') {
      byMsgId.set(String(t.msgId), t.id);
    }
    const key = String(t.question ?? '');
    if (key && !byPrompt.has(key)) {
      byPrompt.set(key, t.id);
    }
  }
  return (serverTurns ?? []).map((s) => {
    const msgKey = s.messageId === null || s.messageId === undefined ? '' : String(s.messageId);
    return {
      index: s.index,
      turnId: byMsgId.get(msgKey) ?? byPrompt.get(String(s.prompt ?? '')) ?? '',
      prompt: String(s.prompt ?? ''),
      summary: String(s.summary ?? ''),
      completed: !!s.completed
    };
  });
}

/** 默认选中全部已完成回合 */
export function defaultShareSelection(turns: ShareTurnOption[]): number[] {
  return turns.filter((t) => t.completed).map((t) => t.index);
}

export function completedTurnIndexes(turns: ShareTurnOption[]): number[] {
  return turns.filter((t) => t.completed).map((t) => t.index);
}

export function shareScopeLabel(selectedCount: number, completedCount: number): string {
  if (completedCount > 0 && selectedCount >= completedCount) {
    return `全部已完成内容 · ${completedCount} 轮`;
  }
  return `已选 ${selectedCount} 轮`;
}

/** 未勾选敏感信息确认 / 未选任何轮次 / 提交中 → 不能生成 */
export function canCreateShare(input: { confirmed: boolean; selectedCount: number; submitting?: boolean }): boolean {
  return !!input.confirmed && input.selectedCount > 0 && !input.submitting;
}

/** 能生成链接的权限（「仅自己」不发请求，走撤销已有分享） */
export type ShareLinkPermission = 'view' | 'import';

function isShareLinkPermission(p: SharePermission): p is ShareLinkPermission {
  return p === 'view' || p === 'import';
}

export interface ShareCreatePayload {
  conversationId: string | number;
  title?: string;
  permission: ShareLinkPermission;
  expiresInDays?: 1 | 7 | 30 | 90;
  turnIndexes?: number[];
  confirmedNoSensitive: true;
}

/** 生成分享请求体；不满足门禁返回 null（调用方不发请求） */
export function buildShareCreatePayload(input: {
  conversationId: string | number;
  title?: string;
  permission: SharePermission;
  expiresInDays: ShareExpiryDays;
  selectedTurnIndexes: number[];
  allCompletedIndexes: number[];
  confirmed: boolean;
}): ShareCreatePayload | null {
  if (!canCreateShare({ confirmed: input.confirmed, selectedCount: input.selectedTurnIndexes.length })) {
    return null;
  }
  if (!isShareLinkPermission(input.permission)) {
    return null;
  }
  const selected = [...new Set(input.selectedTurnIndexes)].sort((a, b) => a - b);
  const all = [...new Set(input.allCompletedIndexes)].sort((a, b) => a - b);
  const isAll = all.length > 0 && selected.length === all.length && selected.every((v, i) => v === all[i]);
  const payload: ShareCreatePayload = {
    conversationId: input.conversationId,
    permission: input.permission,
    confirmedNoSensitive: true
  };
  const title = String(input.title ?? '').trim();
  if (title) {
    payload.title = title;
  }
  if (input.expiresInDays !== null) {
    payload.expiresInDays = input.expiresInDays;
  }
  if (!isAll) {
    payload.turnIndexes = selected;
  }
  return payload;
}

export function sharePermissionLabel(permission: unknown): string {
  const hit = SHARE_PERMISSIONS.find((p) => p.value === permission);
  if (hit) return hit.label;
  return permission === 'view' ? '凭链接查看' : '凭链接查看';
}

export type ShareStatusLabel = '有效' | '已撤销' | '已过期';

export function shareStatusLabel(item: { revoked?: boolean; expired?: boolean }): ShareStatusLabel {
  if (item.revoked) return '已撤销';
  if (item.expired) return '已过期';
  return '有效';
}

export function canRestoreShare(item: { revoked?: boolean; expired?: boolean }): boolean {
  return !!item.revoked && !item.expired;
}

export function shareActionAvailability(item: { revoked?: boolean; expired?: boolean }): {
  canRevoke: boolean;
  canRestore: boolean;
  canDelete: boolean;
} {
  const revoked = !!item.revoked;
  const expired = !!item.expired;
  return {
    canRevoke: !revoked && !expired,
    canRestore: revoked && !expired,
    canDelete: true
  };
}

/** 公开只读页：只有 permission=import 才显示「导入并继续」 */
export function publicShareCanImport(permission: unknown): boolean {
  return String(permission ?? '') === 'import';
}

/** 分享链接用哪个地址：后端给的 url 与当前站点同源就用它；
 *  不同源（后端按请求头拼出来的地址可能隔着代理、指向内网）就按本站地址 + /s/ + 令牌自己拼。 */
export function resolveShareLink(url: string | null | undefined, token: string, origin: string): string {
  const t = String(token ?? '').trim();
  const base = String(origin ?? '').trim().replace(/\/+$/, '');
  const own = t ? `${base}/s/${encodeURIComponent(t)}` : base;
  const raw = String(url ?? '').trim();
  if (!raw) {
    return own;
  }
  try {
    const u = new URL(raw);
    return u.origin === base ? u.toString() : own;
  } catch {
    return own;
  }
}
