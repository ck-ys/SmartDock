/**
 * Q10-19 任务列表时间分组（到周/月）与排序口径（纯函数）。
 *
 * 分组按北京自然日（与 relTime 同口径）：今天 / 昨天 / 2 天前 / 3 天前 / 本周 / 上周 / 本月 / 上月 / 更早；
 * 周一算一周开始。排序键与后端 listConversations 的 sort 参数逐字一致：
 * lastMsgDesc / lastMsgAsc（更新时间）与 createDesc / createAsc（创建时间）。
 */
import { cnEpoch } from './time';

export type ConversationSortKey = 'lastMsgDesc' | 'lastMsgAsc' | 'createDesc' | 'createAsc';

export const CONVERSATION_SORT_OPTIONS: Array<{ key: ConversationSortKey; label: string }> = [
  { key: 'lastMsgDesc', label: '更新：新在前' },
  { key: 'lastMsgAsc', label: '更新：旧在前' },
  { key: 'createDesc', label: '创建：新在前' },
  { key: 'createAsc', label: '创建：旧在前' }
];

export const CONVERSATION_BUCKETS = [
  '今天',
  '昨天',
  '2 天前',
  '3 天前',
  '本周',
  '上周',
  '本月',
  '上月',
  '更早'
] as const;

export type ConversationBucket = (typeof CONVERSATION_BUCKETS)[number];

const DAY_MS = 86_400_000;
const CN_OFFSET_MS = 8 * 3600_000;

/** 北京自然日序号（从 1970-01-01 起的天数） */
function cnDaySerial(ms: number): number {
  return Math.floor((ms + CN_OFFSET_MS) / DAY_MS);
}

function ymOf(serial: number): [number, number] {
  const d = new Date(serial * DAY_MS);
  return [d.getUTCFullYear(), d.getUTCMonth()];
}

/** 单个时间的分组名（无效时间归「更早」，未来时间按今天处理） */
export function conversationTimeBucket(t?: string | number | null, now: number = Date.now()): ConversationBucket {
  const ms = cnEpoch(t);
  if (ms === null) {
    return '更早';
  }
  const today = cnDaySerial(now);
  const day = cnDaySerial(ms);
  const diff = today - day;
  if (diff <= 0) {
    return '今天';
  }
  if (diff === 1) {
    return '昨天';
  }
  if (diff === 2) {
    return '2 天前';
  }
  if (diff === 3) {
    return '3 天前';
  }
  // 周一为一周开始：getUTCDay() 0=周日 → 距周一的天数 (dow+6)%7
  const mondayOffset = (new Date(today * DAY_MS).getUTCDay() + 6) % 7;
  const curMonday = today - mondayOffset;
  if (day >= curMonday) {
    return '本周';
  }
  if (day >= curMonday - 7) {
    return '上周';
  }
  const [ty, tm] = ymOf(today);
  const [dy, dm] = ymOf(day);
  if (ty === dy && tm === dm) {
    return '本月';
  }
  const prevYear = tm === 0 ? ty - 1 : ty;
  const prevMonth = tm === 0 ? 11 : tm - 1;
  if (dy === prevYear && dm === prevMonth) {
    return '上月';
  }
  return '更早';
}

export interface TimeGroupable {
  lastMessageTime?: string | null;
  createTime?: string | null;
}

/**
 * 按时间分桶输出（空桶不出现）；组内保持传入顺序。
 * sort 以 create 开头时按创建时间分桶（缺省回退最后消息时间），否则按最后消息时间。
 * 升序排序（*Asc）时桶顺序反过来（更早在前），与列表顺序一致。
 */
export function groupConversationsByTime<T extends TimeGroupable>(
  rows: readonly T[] | null | undefined,
  opts: { now?: number; sort?: ConversationSortKey } = {}
): Array<{ key: ConversationBucket; items: T[] }> {
  const now = opts.now ?? Date.now();
  const sort = opts.sort ?? 'lastMsgDesc';
  const byCreate = sort === 'createDesc' || sort === 'createAsc';
  const asc = sort === 'lastMsgAsc' || sort === 'createAsc';
  const buckets = new Map<ConversationBucket, T[]>();
  for (const row of rows ?? []) {
    const stamp = byCreate ? row.createTime || row.lastMessageTime : row.lastMessageTime;
    const key = conversationTimeBucket(stamp, now);
    const list = buckets.get(key);
    if (list) {
      list.push(row);
    } else {
      buckets.set(key, [row]);
    }
  }
  const order: readonly ConversationBucket[] = asc ? [...CONVERSATION_BUCKETS].reverse() : CONVERSATION_BUCKETS;
  return order.filter((key) => buckets.has(key)).map((key) => ({ key, items: buckets.get(key)! }));
}
