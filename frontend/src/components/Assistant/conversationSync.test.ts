import { describe, expect, it, vi } from 'vitest';
import type { AssistantConversation } from '@/api/smartdock/assistant';

const store = new Map<string, string>();
vi.stubGlobal('localStorage', {
  getItem: (k: string) => store.get(k) ?? null,
  setItem: (k: string, v: string) => store.set(k, String(v)),
  removeItem: (k: string) => store.delete(k)
});
import {
  filterUnreadConversations,
  loadLocalUnread,
  mergeLocalUnread,
  pinnedIdsFromRows,
  rowIsPinned,
  rowIsUnread,
  saveLocalUnread,
  unreadCount,
  unreadLocalKey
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

describe('conversationSync · D-06 本机未读标记（后端无未读反向接口）', () => {
  it('按 identity:scope 分格存取 localStorage 未读 id 集合；去重、损坏值按空集', () => {
    const k = unreadLocalKey('t1:u1', 'personal');
    expect(k).toContain('t1:u1');
    expect(k).toContain('personal');
    localStorage.removeItem(k);
    expect(loadLocalUnread('t1:u1', 'personal')).toEqual([]);
    saveLocalUnread('t1:u1', 'personal', ['7', '9', '7', '']);
    expect(loadLocalUnread('t1:u1', 'personal')).toEqual(['7', '9']);
    // 不同作用域互不影响
    expect(loadLocalUnread('t1:u1', 'company')).toEqual([]);
    localStorage.setItem(unreadLocalKey('t1:u1', 'personal'), '{bad');
    expect(loadLocalUnread('t1:u1', 'personal')).toEqual([]);
    localStorage.removeItem(k);
  });

  it('合并展示：本机标未读的行与服务端 unread 取并集，临时行不参与', () => {
    const rows = [row({ id: 1, unread: true }), row({ id: 2, unread: false }), row({ id: 3 }), row({ id: 'tmp' })];
    const merged = mergeLocalUnread(rows, ['2', 'tmp', '99']);
    expect(merged.map(rowIsUnread)).toEqual([true, true, false, false]);
    expect(merged.map((r) => r.id)).toEqual([1, 2, 3, 'tmp']);
    // 不改原行对象
    expect(rows[1].unread).toBe(false);
    expect(filterUnreadConversations(merged).map((r) => r.id)).toEqual([1, 2]);
  });
});
