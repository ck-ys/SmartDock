import { describe, expect, it } from 'vitest';
import {
  CONVERSATION_SORT_OPTIONS,
  conversationTimeBucket,
  groupConversationsByTime
} from './conversationTimeGroup';

// 北京时间 2026-06-14 是星期日 12:00（UTC 04:00）
const SUN_NOON = Date.parse('2026-06-14T12:00:00+08:00');
// 北京时间 2026-06-24 是星期三 12:00
const WED_NOON = Date.parse('2026-06-24T12:00:00+08:00');

describe('conversationTimeGroup · 时间分组到周/月（Q10-19）', () => {
  it('今天 / 昨天 / 2 天前 / 3 天前（北京自然日）', () => {
    expect(conversationTimeBucket('2026-06-14 09:00:00', SUN_NOON)).toBe('今天');
    expect(conversationTimeBucket('2026-06-14 00:05:00', SUN_NOON)).toBe('今天');
    expect(conversationTimeBucket('2026-06-13 23:59:00', SUN_NOON)).toBe('昨天');
    expect(conversationTimeBucket('2026-06-12 08:00:00', SUN_NOON)).toBe('2 天前');
    expect(conversationTimeBucket('2026-06-11 08:00:00', SUN_NOON)).toBe('3 天前');
  });

  it('本周（周一为周首）/ 上周 / 本月 / 上月 / 更早', () => {
    // 星期日：本周一 = 06-08；06-10 是本周三（diff 4 但仍在周内）
    expect(conversationTimeBucket('2026-06-10 08:00:00', SUN_NOON)).toBe('本周');
    expect(conversationTimeBucket('2026-06-08 00:01:00', SUN_NOON)).toBe('本周');
    expect(conversationTimeBucket('2026-06-07 23:59:00', SUN_NOON)).toBe('上周');
    expect(conversationTimeBucket('2026-06-01 00:00:00', SUN_NOON)).toBe('上周');
    expect(conversationTimeBucket('2026-05-31 23:59:00', SUN_NOON)).toBe('上月');
    expect(conversationTimeBucket('2026-05-01 09:00:00', SUN_NOON)).toBe('上月');
    expect(conversationTimeBucket('2026-04-30 09:00:00', SUN_NOON)).toBe('更早');
  });

  it('同月内早于上周归本月；未来时间/非法时间兜底', () => {
    // 06-24（周三）：本周一 06-22，上周 06-15~06-21，06-10 早于上周但同月
    expect(conversationTimeBucket('2026-06-10 08:00:00', WED_NOON)).toBe('本月');
    expect(conversationTimeBucket('2026-05-20 08:00:00', WED_NOON)).toBe('上月');
    expect(conversationTimeBucket('2026-06-25 08:00:00', WED_NOON)).toBe('今天');
    expect(conversationTimeBucket('', SUN_NOON)).toBe('更早');
    expect(conversationTimeBucket('not-a-date', SUN_NOON)).toBe('更早');
  });

  it('按固定分组顺序输出，空分组不出现；组内保持传入顺序', () => {
    const rows = [
      { id: 1, lastMessageTime: '2026-04-01 10:00:00' },
      { id: 2, lastMessageTime: '2026-06-14 09:00:00' },
      { id: 3, lastMessageTime: '2026-06-07 09:00:00' },
      { id: 4, lastMessageTime: '2026-06-13 09:00:00' },
      { id: 5, lastMessageTime: '2026-06-14 10:00:00' }
    ];
    const groups = groupConversationsByTime(rows, { now: SUN_NOON });
    expect(groups.map((g) => g.key)).toEqual(['今天', '昨天', '上周', '更早']);
    expect(groups[0].items.map((r) => r.id)).toEqual([2, 5]);
    expect(groups[1].items.map((r) => r.id)).toEqual([4]);
    expect(groups[2].items.map((r) => r.id)).toEqual([3]);
    expect(groups[3].items.map((r) => r.id)).toEqual([1]);
  });

  it('排序选项：更新时间/创建时间 × 新在前/旧在前（枚举与后端 sort 对齐）', () => {
    expect(CONVERSATION_SORT_OPTIONS.map((o) => o.key)).toEqual([
      'lastMsgDesc',
      'lastMsgAsc',
      'createDesc',
      'createAsc'
    ]);
    expect(CONVERSATION_SORT_OPTIONS.every((o) => o.label.length > 0)).toBe(true);
  });

  it('按创建时间排序时用 createTime 分桶（缺省回退 lastMessageTime）；升序分组顺序反过来', () => {
    const rows = [
      { id: 1, lastMessageTime: '2026-06-14 09:00:00', createTime: '2026-05-20 09:00:00' },
      { id: 2, lastMessageTime: '2026-05-20 09:00:00', createTime: '2026-06-14 09:00:00' }
    ];
    const desc = groupConversationsByTime(rows, { now: SUN_NOON, sort: 'createDesc' });
    expect(desc.map((g) => g.key)).toEqual(['今天', '上月']);
    expect(desc[0].items.map((r) => r.id)).toEqual([2]);
    const asc = groupConversationsByTime(rows, { now: SUN_NOON, sort: 'createAsc' });
    expect(asc.map((g) => g.key)).toEqual(['上月', '今天']);
    // 缺少 createTime 时回退最后消息时间分桶
    const fallback = groupConversationsByTime([{ id: 3, lastMessageTime: '2026-06-14 08:00:00' }], {
      now: SUN_NOON,
      sort: 'createDesc'
    });
    expect(fallback.map((g) => g.key)).toEqual(['今天']);
  });
});
