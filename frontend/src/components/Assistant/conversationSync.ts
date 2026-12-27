/**
 * Q10-16 / Q10-17 会话置顶与未读的服务端字段口径（纯函数，可单测）。
 * 置顶：服务端返回 isPinned='1'/'0'（兼容布尔）；未读：服务端按 lastReadAt + 最新 run 派生 unread=true/false。
 * 前端不拿本地时间猜未读，也不把置顶只放 localStorage——列表刷新以服务端为准。
 */
import type { AssistantConversation } from '@/api/smartdock/assistant';

export function rowIsPinned(c: Pick<AssistantConversation, 'isPinned'> | null | undefined): boolean {
  const v = c?.isPinned;
  return v === true || v === '1';
}

/** 服务端列表行 → 置顶 id 序列（去重、保持服务端顺序、跳过临时行） */
export function pinnedIdsFromRows(
  rows: readonly Pick<AssistantConversation, 'id' | 'isPinned'>[] | null | undefined
): string[] {
  const out: string[] = [];
  for (const c of rows ?? []) {
    if (!c || String(c.id) === 'tmp' || !rowIsPinned(c)) {
      continue;
    }
    const id = String(c.id);
    if (id && !out.includes(id)) {
      out.push(id);
    }
  }
  return out;
}

/** 未读只认服务端 unread===true（刷新后由列表/by-thread 回填） */
export function rowIsUnread(c: Pick<AssistantConversation, 'unread'> | null | undefined): boolean {
  return c?.unread === true;
}

export function filterUnreadConversations<T extends Pick<AssistantConversation, 'unread'>>(
  rows: readonly T[] | null | undefined
): T[] {
  return (rows ?? []).filter((c) => rowIsUnread(c));
}

export function unreadCount(rows: readonly Pick<AssistantConversation, 'unread'>[] | null | undefined): number {
  return (rows ?? []).filter((c) => rowIsUnread(c)).length;
}
