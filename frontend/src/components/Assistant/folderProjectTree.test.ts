/**
 * 项目工作区 F3（FE-3，2026-12-20）：项目树纯逻辑（node 环境，不碰 DOM）。
 * 覆盖：展开集合 / 首次分页与「显示更多 +5」/ 分页去重合并 / 已归档任务过滤 /
 * 草稿行条件 / 项目未读判定（无数据不画假点）/ 状态槽 / 搜索过滤与已归档分组。
 */
import { describe, expect, it, vi } from 'vitest';

vi.mock('@/api/smartdock/assistant/folder', () => ({
  listFolders: vi.fn(async () => []),
  listFolderInfo: vi.fn(),
  getFolderInfo: vi.fn(async () => null),
  listFolderTasks: vi.fn(async () => []),
  renameFolder: vi.fn(async () => ({})),
  pinFolder: vi.fn(async () => undefined),
  archiveFolder: vi.fn(async () => undefined),
  updateFolderIcon: vi.fn(async () => ({}))
}));

import { buildFolderTree } from './folderTree';
import {
  activeFolderTasks,
  afterMoreVisibleLimit,
  draftRowVisible,
  hasUnreadInProject,
  initialTaskFetch,
  isExpandedId,
  mergeFolderTaskPage,
  nextTaskFetch,
  taskSlotFor,
  toggleExpandedId
} from './FolderProjectTree.vue';
import type { AssistantFolderTaskVo, AssistantFolderVo } from '@/api/smartdock/assistant/folder';

const T_OLD = '2026-12-20 09:00:00';
const T_NEW = '2026-12-20 11:00:00';
const T_OLD_MS = Date.parse('2026-12-20T09:00:00+08:00');
const T_NEW_MS = Date.parse('2026-12-20T11:00:00+08:00');

function folder(id: string, name: string, extra: Partial<AssistantFolderVo> = {}): AssistantFolderVo {
  return { id, name, icon: null, pinned: false, archived: false, taskCount: 0, updatedAt: T_NEW, ...extra };
}
function task(threadId: string, title: string, extra: Partial<AssistantFolderTaskVo> = {}): AssistantFolderTaskVo {
  return {
    id: threadId,
    threadId,
    title,
    lastMessageTime: T_NEW,
    running: false,
    lastRunStatus: null,
    archived: false,
    folderId: 'f1',
    ...extra
  };
}

describe('项目展开集合', () => {
  it('toggle 返回新数组（不改入参），再 toggle 折叠', () => {
    const base = ['f1'];
    const opened = toggleExpandedId(base, 'f2');
    expect(opened).toEqual(['f1', 'f2']);
    expect(base).toEqual(['f1']);
    expect(isExpandedId(opened, 'f2')).toBe(true);
    expect(isExpandedId(opened, 'f3')).toBe(false);
    expect(toggleExpandedId(opened, 'f2')).toEqual(['f1']);
    expect(toggleExpandedId(['1'], 1 as unknown as string)).toEqual([]);
  });
});

describe('懒加载分页：首次 5 条，显示更多每次 +5', () => {
  it('首次展开默认 limit=5 offset=0', () => {
    expect(initialTaskFetch()).toEqual({ limit: 5, offset: 0 });
  });

  it('显示更多按已加载条数取下一页 5 条', () => {
    expect(nextTaskFetch(5)).toEqual({ limit: 5, offset: 5 });
    expect(nextTaskFetch(10)).toEqual({ limit: 5, offset: 10 });
    expect(nextTaskFetch(0)).toEqual({ limit: 5, offset: 0 });
    expect(nextTaskFetch(-3)).toEqual({ limit: 5, offset: 0 });
  });

  it('可见上限每次 +5 且不超过已加载总数', () => {
    expect(afterMoreVisibleLimit(5, 12)).toBe(10);
    expect(afterMoreVisibleLimit(5, 7)).toBe(7);
    expect(afterMoreVisibleLimit(10, 12)).toBe(12);
    expect(afterMoreVisibleLimit(5, 3)).toBe(3);
  });

  it('分页追加去重（同 threadId 以新页为准，保留已加载顺序）', () => {
    const loaded = [task('t1', '一'), task('t2', '二')];
    const page = [task('t2', '二（新）'), task('t3', '三')];
    const merged = mergeFolderTaskPage(loaded, page);
    expect(merged.map((t) => t.threadId)).toEqual(['t1', 't2', 't3']);
    expect(merged[1].title).toBe('二（新）');
    expect(loaded[1].title).toBe('二');
    expect(mergeFolderTaskPage([], [])).toEqual([]);
  });

  it('已归档任务不进项目树', () => {
    const list = [task('t1', '活跃'), task('t2', '归档', { archived: true })];
    expect(activeFolderTasks(list).map((t) => t.threadId)).toEqual(['t1']);
    expect(activeFolderTasks(null)).toEqual([]);
    expect(activeFolderTasks(undefined)).toEqual([]);
  });
});

describe('草稿行条件', () => {
  it('草稿态 + 草稿归属匹配该项目 → 显示', () => {
    expect(draftRowVisible(true, 'f1', 'f1')).toBe(true);
    expect(draftRowVisible(true, 'f1', 1 as unknown as string)).toBe(false);
    expect(draftRowVisible(true, 1 as unknown as string, 1)).toBe(true);
  });

  it('非草稿态 / 草稿无项目 / 别的项目 / 空 folderId → 不显示', () => {
    expect(draftRowVisible(false, 'f1', 'f1')).toBe(false);
    expect(draftRowVisible(true, null, 'f1')).toBe(false);
    expect(draftRowVisible(true, 'f1', 'f2')).toBe(false);
    expect(draftRowVisible(true, 'f1', null)).toBe(false);
    expect(draftRowVisible(true, 'f1', undefined)).toBe(false);
  });
});

describe('项目未读判定（折叠时蓝点，无数据不画假点）', () => {
  it('有任务消息晚于本机已读时间 → 有未读', () => {
    const tasks = [task('t1', '一', { lastMessageTime: T_NEW }), task('t2', '二', { lastMessageTime: T_OLD })];
    expect(hasUnreadInProject(tasks, (id) => (id === 't1' ? T_NEW_MS - 1 : T_NEW_MS))).toBe(true);
  });

  it('没有任何已读记录（null）→ 一律不算未读（不画假点）', () => {
    const tasks = [task('t1', '一', { lastMessageTime: T_NEW })];
    expect(hasUnreadInProject(tasks, () => null)).toBe(false);
  });

  it('都读过了 / 没有消息时间 / 空列表 → 无未读', () => {
    const tasks = [task('t1', '一', { lastMessageTime: T_OLD }), task('t2', '二', { lastMessageTime: '' })];
    expect(hasUnreadInProject(tasks, () => T_NEW_MS)).toBe(false);
    expect(hasUnreadInProject([], () => T_OLD_MS)).toBe(false);
  });
});

describe('任务行状态槽（委托 resolveTaskSlot）', () => {
  it('优先级：运行中 > 错误 > 未读；当前打开不算未读', () => {
    const running = task('t1', '一', { running: true, lastRunStatus: 'FAILED', lastMessageTime: T_NEW });
    expect(taskSlotFor(running, false, T_OLD_MS)).toBe('running');
    const failed = task('t2', '二', { lastRunStatus: 'FAILED', lastMessageTime: T_NEW });
    expect(taskSlotFor(failed, false, T_OLD_MS)).toBe('error');
    const unread = task('t3', '三', { lastMessageTime: T_NEW });
    expect(taskSlotFor(unread, false, T_OLD_MS)).toBe('unread');
    expect(taskSlotFor(unread, true, T_OLD_MS)).toBe('none');
    expect(taskSlotFor(unread, false, null)).toBe('none');
  });
});

describe('项目树分组 / 搜索过滤 / 已归档折叠分组（buildFolderTree 在项目树中的口径）', () => {
  const folders = [
    folder('f1', '周报项目'),
    folder('f2', '置顶项目', { pinned: true }),
    folder('f9', '归档项目', { archived: true })
  ];
  const tasksByFolder: Record<string, AssistantFolderTaskVo[]> = {
    f1: [task('t1', '季度复盘'), task('t2', '周报整理', { folderId: 'f1' })],
    f2: [],
    f9: [task('t9', '旧任务', { folderId: 'f9' })]
  };

  it('未归档项目在前（置顶优先），归档项目单独一组，任务按项目懒加载缓存挂载', () => {
    const tree = buildFolderTree({ folders, tasksByFolder });
    expect(tree.projects.map((g) => g.folder.id)).toEqual(['f2', 'f1']);
    expect(tree.archived.map((g) => g.folder.id)).toEqual(['f9']);
    expect(tree.projects[1].tasks.map((t) => t.threadId)).toEqual(['t1', 't2']);
  });

  it('搜索按项目名命中 → 展示该项目全部已加载任务', () => {
    const tree = buildFolderTree({ folders, tasksByFolder, search: '周报项目' });
    expect(tree.projects.map((g) => g.folder.id)).toEqual(['f1']);
    expect(tree.projects[0].tasks.map((t) => t.threadId)).toEqual(['t1', 't2']);
  });

  it('搜索按任务标题命中 → 只留命中任务；项目名与任务标题都不命中 → 项目隐藏', () => {
    const tree = buildFolderTree({ folders, tasksByFolder, search: '季度' });
    expect(tree.projects.map((g) => g.folder.id)).toEqual(['f1']);
    expect(tree.projects[0].tasks.map((t) => t.threadId)).toEqual(['t1']);
    const none = buildFolderTree({ folders, tasksByFolder, search: '不存在的关键字' });
    expect(none.projects).toEqual([]);
    expect(none.archived).toEqual([]);
  });

  it('默认露出 5 条：6 条任务时 hiddenCount=1，visibleLimits=10 时全露', () => {
    const many: Record<string, AssistantFolderTaskVo[]> = {
      f2: Array.from({ length: 6 }, (_, i) => task('x' + i, '任务' + i, { folderId: 'f2' }))
    };
    const t1 = buildFolderTree({ folders, tasksByFolder: many });
    const g1 = t1.projects.find((g) => g.folder.id === 'f2')!;
    expect(g1.tasks.length).toBe(5);
    expect(g1.hiddenCount).toBe(1);
    expect(g1.visibleLimit).toBe(5);
    const t2 = buildFolderTree({ folders, tasksByFolder: many, visibleLimits: { f2: 10 } });
    const g2 = t2.projects.find((g) => g.folder.id === 'f2')!;
    expect(g2.tasks.length).toBe(6);
    expect(g2.hiddenCount).toBe(0);
    expect(g2.visibleLimit).toBe(10);
  });
});
