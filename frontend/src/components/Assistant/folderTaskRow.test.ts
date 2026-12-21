/**
 * 项目工作区 F3（FE-3，2026-12-20）：任务行纯逻辑（node 环境，不碰 DOM）。
 * - 未读判定：只认真实数据（消息时间晚于本机已读时间）；没有已读记录 / 没有时间都不画假点；
 * - 状态槽优先级：运行中 > 错误 > 未读；当前打开的任务不画未读；
 * - 已读时间存在 localStorage（按 threadId），打开会话时写；
 * - 相对时间按板上格式（刚刚 / N分 / N小时 / N天），空时间不显示；标题沿用 displayTitle 兜底。
 */
import { describe, expect, it } from 'vitest';
import {
  TASK_READ_AT_PREFIX,
  isTaskUnread,
  readTaskReadAt,
  rememberTaskReadAt,
  resolveTaskSlot,
  taskReadAtKey,
  taskRelTime,
  taskTitleOf
} from './FolderTaskRow.vue';

const T10 = '2026-12-20 10:00:00';
const T10_MS = Date.parse('2026-12-20T10:00:00+08:00');

function memoryStorage() {
  const data = new Map<string, string>();
  return {
    data,
    getItem: (k: string) => (data.has(k) ? data.get(k)! : null),
    setItem: (k: string, v: string) => {
      data.set(k, String(v));
    }
  };
}

describe('FolderTaskRow 未读判定（无数据不画假点）', () => {
  it('消息时间晚于本机已读时间 → 未读', () => {
    expect(isTaskUnread({ lastMessageTime: T10 }, T10_MS - 1)).toBe(true);
    expect(isTaskUnread({ lastMessageTime: T10 }, T10_MS - 60_000)).toBe(true);
  });

  it('消息时间等于或早于已读时间 → 已读', () => {
    expect(isTaskUnread({ lastMessageTime: T10 }, T10_MS)).toBe(false);
    expect(isTaskUnread({ lastMessageTime: T10 }, T10_MS + 1)).toBe(false);
  });

  it('没有已读记录（null）→ 不画假点，哪怕有消息时间', () => {
    expect(isTaskUnread({ lastMessageTime: T10 }, null)).toBe(false);
    expect(isTaskUnread({ lastMessageTime: T10 }, undefined as unknown as null)).toBe(false);
    expect(isTaskUnread({ lastMessageTime: T10 }, Number.NaN)).toBe(false);
  });

  it('没有消息时间 / 时间不可解析 → 不画假点', () => {
    expect(isTaskUnread({ lastMessageTime: '' }, T10_MS - 1)).toBe(false);
    expect(isTaskUnread({ lastMessageTime: null }, T10_MS - 1)).toBe(false);
    expect(isTaskUnread({}, T10_MS - 1)).toBe(false);
    expect(isTaskUnread(null, T10_MS - 1)).toBe(false);
    expect(isTaskUnread({ lastMessageTime: 'not-a-time' }, T10_MS - 1)).toBe(false);
  });
});

describe('FolderTaskRow 已读时间存储（localStorage 键按 threadId）', () => {
  it('键前缀与键名固定', () => {
    expect(TASK_READ_AT_PREFIX).toBe('smartdock:assistant:taskReadAt.');
    expect(taskReadAtKey('abc')).toBe(TASK_READ_AT_PREFIX + 'abc');
  });

  it('写入后可读回；没有记录返回 null；非法值返回 null', () => {
    const st = memoryStorage();
    rememberTaskReadAt('t-1', 1234567890, st);
    expect(readTaskReadAt('t-1', st)).toBe(1234567890);
    expect(readTaskReadAt('t-2', st)).toBeNull();
    st.setItem(taskReadAtKey('t-3'), 'garbage');
    expect(readTaskReadAt('t-3', st)).toBeNull();
    st.setItem(taskReadAtKey('t-4'), '');
    expect(readTaskReadAt('t-4', st)).toBeNull();
  });

  it('空 threadId / 非有限数不写入；没有 storage 时不崩', () => {
    const st = memoryStorage();
    rememberTaskReadAt('', 100, st);
    rememberTaskReadAt('t-9', Number.NaN, st);
    expect(st.data.size).toBe(0);
    expect(readTaskReadAt('t-1', null)).toBeNull();
    expect(() => rememberTaskReadAt('t-1', 100, null)).not.toThrow();
  });
});

describe('FolderTaskRow 状态槽优先级：运行中 > 错误 > 未读', () => {
  const readAtOld = T10_MS - 10_000;

  it('running=true 或 lastRunStatus=RUNNING → 运行中（压过错误与未读）', () => {
    expect(resolveTaskSlot({ threadId: 'a', running: true, lastRunStatus: 'FAILED', lastMessageTime: T10 }, { readAt: readAtOld })).toBe('running');
    expect(resolveTaskSlot({ threadId: 'a', lastRunStatus: 'RUNNING', lastMessageTime: T10 }, { readAt: readAtOld })).toBe('running');
  });

  it('lastRunStatus=FAILED → 错误（压过未读）', () => {
    expect(resolveTaskSlot({ threadId: 'a', lastRunStatus: 'FAILED', lastMessageTime: T10 }, { readAt: readAtOld })).toBe('error');
  });

  it('无运行/错误且当前打开的任务不画未读', () => {
    expect(resolveTaskSlot({ threadId: 'a', lastMessageTime: T10 }, { active: true, readAt: readAtOld })).toBe('none');
  });

  it('无运行/错误、未打开、消息晚于已读 → 未读；否则 none', () => {
    expect(resolveTaskSlot({ threadId: 'a', lastMessageTime: T10 }, { active: false, readAt: readAtOld })).toBe('unread');
    expect(resolveTaskSlot({ threadId: 'a', lastMessageTime: T10 }, { active: false, readAt: T10_MS })).toBe('none');
    expect(resolveTaskSlot({ threadId: 'a', lastMessageTime: T10 }, { active: false, readAt: null })).toBe('none');
    expect(resolveTaskSlot(null)).toBe('none');
  });
});

describe('FolderTaskRow 相对时间与标题兜底', () => {
  it('空时间 / 无效时间不显示', () => {
    expect(taskRelTime('', 1000)).toBe('');
    expect(taskRelTime(null, 1000)).toBe('');
    expect(taskRelTime(undefined, 1000)).toBe('');
    expect(taskRelTime('bad', 1000)).toBe('');
  });

  it('有效时间按板上格式：刚刚 / N分 / N小时 / N天（最宽「23小时」也放得进右侧 48px 一列）', () => {
    expect(taskRelTime(T10_MS, T10_MS + 30_000)).toBe('刚刚');
    expect(taskRelTime(T10_MS, T10_MS + 5 * 60_000)).toBe('5分');
    expect(taskRelTime(T10_MS, T10_MS + 59 * 60_000)).toBe('59分');
    expect(taskRelTime(T10_MS, T10_MS + 60 * 60_000)).toBe('1小时');
    expect(taskRelTime(T10_MS, T10_MS + 23 * 3_600_000)).toBe('23小时');
    expect(taskRelTime(T10_MS, T10_MS + 24 * 3_600_000)).toBe('1天');
    expect(taskRelTime(T10_MS, T10_MS + 3 * 86_400_000)).toBe('3天');
  });

  it('北京墙钟串与毫秒数同一口径；未来时间（时钟偏差）按「刚刚」', () => {
    expect(taskRelTime(T10, T10_MS + 90_000)).toBe('1分');
    expect(taskRelTime(T10_MS, T10_MS - 5_000)).toBe('刚刚');
  });

  it('正常标题原样；脏 JSON 残片走 displayTitle 兜底', () => {
    expect(taskTitleOf({ title: '  周报整理  ', lastMessageTime: T10 })).toBe('周报整理');
    expect(taskTitleOf({ title: '{"title":"半截', lastMessageTime: T10 })).toBe('（未命名会话·12-20）');
    expect(taskTitleOf({ title: '', lastMessageTime: '' })).toBe('（未命名会话）');
  });
});
