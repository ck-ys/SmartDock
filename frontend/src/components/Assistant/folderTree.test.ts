/**
 * 项目工作区 F1（契约 §5.3 / 计划 F3）：左栏项目树的纯函数整理。
 * 守：项目分组在前、普通任务在后；置顶优先；归档单独一组；搜索只到项目名 / 任务标题；
 * 每个项目默认 5 条、每次「显示更多」+5。
 */
import { describe, expect, it } from 'vitest';
import type { AssistantFolderVo } from '@/api/smartdock/assistant/folder';
import {
  FOLDER_TASK_DEFAULT_LIMIT,
  FOLDER_TASK_LIMIT_STEP,
  buildFolderTree,
  folderTaskLimit,
  isLooseTask,
  nextFolderTaskLimit,
  sliceFolderTasks,
  type FolderTreeTask
} from './folderTree';

function folder(partial: Partial<AssistantFolderVo> & { id: number | string; name: string }): AssistantFolderVo {
  return {
    icon: null,
    pinned: false,
    archived: false,
    taskCount: 0,
    updatedAt: '2026-12-19 10:00:00',
    ...partial
  };
}

function task(threadId: string, title: string, partial: Partial<FolderTreeTask> = {}): FolderTreeTask {
  return {
    id: `id-${threadId}`,
    threadId,
    title,
    archived: false,
    folderId: null,
    ...partial
  };
}

describe('folderTree：分组顺序与归档', () => {
  const A = folder({ id: 1, name: '周会材料', pinned: true });
  const B = folder({ id: 2, name: '销售报表' });
  const C = folder({ id: 3, name: '旧项目', archived: true });
  const D = folder({ id: 4, name: '归档置顶', archived: true, pinned: true });

  it('未归档项目在前且置顶优先，归档项目单独一组，普通任务在最后', () => {
    const model = buildFolderTree({
      folders: [B, D, C, A],
      tasksByFolder: { '1': [task('t-a', 'A 任务', { folderId: 1 })], '2': [task('t-b', 'B 任务', { folderId: 2 })] },
      looseTasks: [task('t-loose', '普通任务')]
    });
    expect(model.projects.map((g) => g.folder.id)).toEqual([1, 2]);
    expect(model.archived.map((g) => g.folder.id)).toEqual([4, 3]);
    expect(model.loose.map((t) => t.threadId)).toEqual(['t-loose']);
    expect(model.projects[0].tasks.map((t) => t.threadId)).toEqual(['t-a']);
    expect(model.projects[1].tasks.map((t) => t.threadId)).toEqual(['t-b']);
  });

  it('普通任务只收未归项目的（folderId 为空且 folderTask 不是 1）', () => {
    const model = buildFolderTree({
      folders: [],
      looseTasks: [
        task('plain', '普通任务'),
        task('in-folder', '项目任务', { folderId: 9 }),
        task('legacy-folder', '旧文件夹任务', { folderTask: '1' })
      ]
    });
    expect(model.loose.map((t) => t.threadId)).toEqual(['plain']);
  });

  it('isLooseTask：folderId 非空或 folderTask=1 都不算普通任务', () => {
    expect(isLooseTask(task('a', '普通'))).toBe(true);
    expect(isLooseTask(task('b', '项目', { folderId: 1 }))).toBe(false);
    expect(isLooseTask(task('c', '旧项目', { folderTask: '1' }))).toBe(false);
    expect(isLooseTask({ threadId: 'd', folderTask: '0' })).toBe(true);
  });
});

describe('folderTree：默认 5 条 + 显示更多每次 +5', () => {
  const F = folder({ id: 10, name: '大项目' });
  const tasks = Array.from({ length: 13 }, (_, i) => task(`t-${i}`, `任务 ${i}`, { folderId: 10 }));

  it('默认只露 5 条，隐藏数与总数对得上', () => {
    expect(FOLDER_TASK_DEFAULT_LIMIT).toBe(5);
    expect(FOLDER_TASK_LIMIT_STEP).toBe(5);
    const model = buildFolderTree({ folders: [F], tasksByFolder: { '10': tasks } });
    const g = model.projects[0];
    expect(g.tasks).toHaveLength(5);
    expect(g.totalTasks).toBe(13);
    expect(g.hiddenCount).toBe(8);
    expect(g.visibleLimit).toBe(5);
    expect(g.tasks.map((t) => t.threadId)).toEqual(['t-0', 't-1', 't-2', 't-3', 't-4']);
  });

  it('展开过一次（visibleLimits 传 10）就露 10 条，再展开到 13 条封顶', () => {
    const g10 = buildFolderTree({ folders: [F], tasksByFolder: { '10': tasks }, visibleLimits: { '10': 10 } }).projects[0];
    expect(g10.tasks).toHaveLength(10);
    expect(g10.hiddenCount).toBe(3);
    expect(g10.visibleLimit).toBe(10);

    const g13 = buildFolderTree({ folders: [F], tasksByFolder: { '10': tasks }, visibleLimits: { '10': 13 } }).projects[0];
    expect(g13.tasks).toHaveLength(13);
    expect(g13.hiddenCount).toBe(0);
  });

  it('nextFolderTaskLimit 每次 +5、不超过总数；folderTaskLimit / sliceFolderTasks 按 limit 切片', () => {
    expect(nextFolderTaskLimit(5, 13)).toBe(10);
    expect(nextFolderTaskLimit(10, 13)).toBe(13);
    expect(nextFolderTaskLimit(13, 13)).toBe(13);
    expect(nextFolderTaskLimit(5, 3)).toBe(3);
    expect(folderTaskLimit(0)).toBe(5);
    expect(folderTaskLimit(1)).toBe(10);
    expect(folderTaskLimit(2)).toBe(15);
    expect(sliceFolderTasks(tasks, 5).map((t) => t.threadId)).toEqual(['t-0', 't-1', 't-2', 't-3', 't-4']);
    expect(sliceFolderTasks(tasks, 0)).toEqual([]);
    expect(sliceFolderTasks(tasks, 100)).toHaveLength(13);
  });
});

describe('folderTree：搜索只到项目名 / 任务标题', () => {
  const A = folder({ id: 1, name: '周会材料' });
  const B = folder({ id: 2, name: '销售报表' });
  const C = folder({ id: 3, name: '旧周会归档', archived: true });

  const tasks: Record<string, FolderTreeTask[]> = {
    '1': [
      task('t-a1', '整理周会纪要', { folderId: 1 }),
      task('t-a2', '写周报', { folderId: 1 })
    ],
    '2': [
      task('t-b1', '整理周会纪要', { folderId: 2 }),
      task('t-b2', '季度汇总', { folderId: 2 })
    ],
    '3': [task('t-c1', '旧会议纪要', { folderId: 3 })]
  };

  it('命中项目名：项目保留，项目下任务全部显示（不受 5 条截断）；只命中标题的保留命中项', () => {
    const many = Array.from({ length: 8 }, (_, i) => task(`m-${i}`, `条目 ${i}`, { folderId: 1 }));
    const model = buildFolderTree({
      folders: [A, B],
      tasksByFolder: { ...tasks, '1': many },
      search: '周会'
    });
    expect(model.projects.map((g) => g.folder.id)).toEqual([1, 2]);
    expect(model.projects[0].tasks).toHaveLength(8);
    expect(model.projects[0].hiddenCount).toBe(0);
    expect(model.projects[1].tasks.map((t) => t.threadId)).toEqual(['t-b1']);
  });

  it('只命中任务标题：项目保留但只显示命中的任务，并包括归档项目', () => {
    const model = buildFolderTree({
      folders: [A, B, C],
      tasksByFolder: tasks,
      search: '纪要'
    });
    expect(model.projects.map((g) => g.folder.id)).toEqual([1, 2]);
    expect(model.projects[0].tasks.map((t) => t.threadId)).toEqual(['t-a1']);
    expect(model.projects[1].tasks.map((t) => t.threadId)).toEqual(['t-b1']);
    expect(model.archived.map((g) => g.folder.id)).toEqual([3]);
    expect(model.archived[0].tasks.map((t) => t.threadId)).toEqual(['t-c1']);
  });

  it('项目名命中显示在归档组；普通任务只按标题过滤', () => {
    const model = buildFolderTree({
      folders: [A, B, C],
      tasksByFolder: tasks,
      looseTasks: [task('l1', '周会记录'), task('l2', '别的事')],
      search: '周会'
    });
    expect(model.projects.map((g) => g.folder.id)).toEqual([1, 2]);
    expect(model.projects[1].tasks.map((t) => t.threadId)).toEqual(['t-b1']);
    expect(model.archived.map((g) => g.folder.id)).toEqual([3]);
    expect(model.archived[0].tasks.map((t) => t.threadId)).toEqual(['t-c1']);
    expect(model.loose.map((t) => t.threadId)).toEqual(['l1']);
  });

  it('搜索不匹配 threadId / 其它字段，只认项目名与任务标题；空搜索返回全部', () => {
    const byThread = buildFolderTree({ folders: [A, B], tasksByFolder: tasks, search: 't-a1' });
    expect(byThread.projects).toEqual([]);
    expect(byThread.loose).toEqual([]);

    const empty = buildFolderTree({ folders: [A, B], tasksByFolder: tasks, search: '   ' });
    expect(empty.projects.map((g) => g.folder.id)).toEqual([1, 2]);
    expect(empty.projects[0].tasks).toHaveLength(2);
    expect(empty.projects[1].tasks).toHaveLength(2);
  });

  it('没有任何匹配时项目 / 归档 / 普通任务都是空的', () => {
    const model = buildFolderTree({ folders: [A, B, C], tasksByFolder: tasks, looseTasks: [task('l1', '无关', {})], search: '不存在' });
    expect(model.projects).toEqual([]);
    expect(model.archived).toEqual([]);
    expect(model.loose).toEqual([]);
  });
});
