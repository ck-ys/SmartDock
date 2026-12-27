import { describe, expect, it } from 'vitest';
import type { AssistantConversation } from '@/api/smartdock/assistant';
import {
  filterUnreadConversations,
  pinnedIdsFromRows,
  rowIsPinned,
  rowIsUnread,
  unreadCount
} from './conversationSync';

const row = (over: Partial<AssistantConversation> & { id: number | string }): AssistantConversation => ({
  id: over.id,
  threadId: `t-${over.id}`,
  title: `会话 ${over.id}`,
  lastMessageTime: '2026-12-20 10:00:00',
  status: 'ACTIVE',
  ...over
});

describe('conversationSync · 置顶/未读服务端字段口径（Q10-16 / Q10-17）', () => {
  it('置顶字段兼容服务端字符串 1/0 与布尔；其它值按未置顶', () => {
    expect(rowIsPinned(row({ id: 1, isPinned: '1' }))).toBe(true);
    expect(rowIsPinned(row({ id: 2, isPinned: true }))).toBe(true);
    expect(rowIsPinned(row({ id: 3, isPinned: '0' }))).toBe(false);
    expect(rowIsPinned(row({ id: 4, isPinned: false }))).toBe(false);
    expect(rowIsPinned(row({ id: 5 }))).toBe(false);
  });

  it('从服务端列表行同步置顶 id：去重、保持服务端顺序、跳过临时行', () => {
    const rows = [
      row({ id: 9, isPinned: '1' }),
      row({ id: 3, isPinned: '0' }),
      row({ id: 'tmp' }),
      row({ id: 7, isPinned: true }),
      row({ id: 9, isPinned: '1' })
    ];
    expect(pinnedIdsFromRows(rows)).toEqual(['9', '7']);
    expect(pinnedIdsFromRows([])).toEqual([]);
    expect(pinnedIdsFromRows([row({ id: 1, isPinned: '0' })])).toEqual([]);
  });

  it('未读只认服务端 unread===true（不拿本地时间猜）；未读筛选只留未读行', () => {
    const rows = [
      row({ id: 1, unread: true }),
      row({ id: 2, unread: false }),
      row({ id: 3 }),
      row({ id: 4, unread: true, status: 'ARCHIVED' })
    ];
    expect(rows.map(rowIsUnread)).toEqual([true, false, false, true]);
    expect(filterUnreadConversations(rows).map((r) => r.id)).toEqual([1, 4]);
    expect(unreadCount(rows)).toBe(2);
    expect(unreadCount([])).toBe(0);
  });
});
