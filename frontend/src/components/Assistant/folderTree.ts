/**
 * 左栏项目树的纯函数整理（项目工作区 F1，契约 §5.2 / 计划 F3）。
 *
 * 输入「项目列表 + 各项目任务 + 未归项目的普通任务」，输出左栏要的分组：
 * - 未归档项目在前（置顶优先，其余保留输入顺序）；归档项目单独一组；
 * - 未归项目的普通任务排在最后（folderId 为空且 folderTask 不是 '1'）；
 * - 搜索只匹配项目名 / 任务标题（不搜 threadId 等其它字段）；
 * - 每个项目默认露 5 条任务，visibleLimits 每 +5 多露 5 条；搜索时命中项全部露出不截断。
 * 不碰 DOM、不发请求。
 */
import type { AssistantFolderVo } from '@/api/smartdock/assistant/folder';

/** 每个项目默认露出的任务数 / 「显示更多」每次增加的数量 */
export const FOLDER_TASK_DEFAULT_LIMIT = 5;
export const FOLDER_TASK_LIMIT_STEP = 5;

/** 任务行最小字段集：兼容 AssistantFolderTaskVo 与 AssistantConversation */
export interface FolderTreeTask {
  id?: number | string;
  threadId: string;
  title?: string | null;
  lastMessageTime?: string | null;
  running?: boolean;
  lastRunStatus?: 'RUNNING' | 'SUCCESS' | 'FAILED' | null;
  archived?: boolean;
  folderId?: number | string | null;
  folderTask?: string;
}

export interface FolderTreeTaskGroup<T extends FolderTreeTask = FolderTreeTask> {
  folder: AssistantFolderVo;
  /** 当前可见的任务（已按 visibleLimit 切片） */
  tasks: T[];
  /** 当前搜索口径下该项目任务总数 */
  totalTasks: number;
  /** 还没露出来的任务数（显示更多时可判断是否还有更多） */
  hiddenCount: number;
  /** 当前切片上限 */
  visibleLimit: number;
}

export interface FolderTreeModel<T extends FolderTreeTask = FolderTreeTask> {
  /** 未归档项目（置顶优先） */
  projects: FolderTreeTaskGroup<T>[];
  /** 已归档项目（置顶优先） */
  archived: FolderTreeTaskGroup<T>[];
  /** 未归项目的普通任务（保留输入顺序） */
  loose: T[];
}

export interface BuildFolderTreeOptions<T extends FolderTreeTask = FolderTreeTask> {
  folders: AssistantFolderVo[];
  /** 按项目 id（字符串）索引的任务列表 */
  tasksByFolder?: Record<string, T[]>;
  /** 未归项目的普通任务（内部还会按 isLooseTask 兜底过滤） */
  looseTasks?: T[];
  /** 搜索词：只匹配项目名 / 任务标题 */
  search?: string;
  /** 各项目当前可见上限（字符串 id → 条数）；缺省 FOLDER_TASK_DEFAULT_LIMIT */
  visibleLimits?: Record<string, number>;
  defaultLimit?: number;
}

/** 是否未归项目的普通任务（项目任务：folderId 非空或 folderTask === '1'） */
export function isLooseTask(task: FolderTreeTask | null | undefined): boolean {
  if (!task) {
    return false;
  }
  const fid = task.folderId;
  if (fid != null && String(fid).trim() !== '') {
    return false;
  }
  if (task.folderTask === '1') {
    return false;
  }
  return true;
}

function matchesKeyword(value: unknown, q: string): boolean {
  return String(value ?? '')
    .toLowerCase()
    .includes(q);
}

function safeLimit(value: unknown, fallback: number): number {
  const n = Number(value);
  if (!Number.isFinite(n)) {
    return fallback;
  }
  return Math.max(0, Math.floor(n));
}

/** 展开 N 次后的可见上限（默认 5，每次 +5） */
export function folderTaskLimit(expandedTimes = 0): number {
  const times = Number.isFinite(expandedTimes) ? Math.max(0, Math.floor(expandedTimes)) : 0;
  return FOLDER_TASK_DEFAULT_LIMIT + times * FOLDER_TASK_LIMIT_STEP;
}

/** 「显示更多」的下一个上限：当前 +5，但不超过总数 */
export function nextFolderTaskLimit(currentLimit: number, total: number): number {
  const cur = safeLimit(currentLimit, FOLDER_TASK_DEFAULT_LIMIT);
  const sum = Math.max(0, Math.floor(Number(total) || 0));
  return Math.min(sum, cur + FOLDER_TASK_LIMIT_STEP);
}

/** 按上限切片（默认 5 条） */
export function sliceFolderTasks<T>(tasks: T[], limit: number = FOLDER_TASK_DEFAULT_LIMIT): T[] {
  return (tasks ?? []).slice(0, safeLimit(limit, FOLDER_TASK_DEFAULT_LIMIT));
}

function pinnedFirst<T extends FolderTreeTask>(groups: FolderTreeTaskGroup<T>[]): FolderTreeTaskGroup<T>[] {
  return [...groups.filter((g) => g.folder.pinned === true), ...groups.filter((g) => g.folder.pinned !== true)];
}

/** 把项目列表 + 各项目任务 + 普通任务整理成左栏分组结构 */
export function buildFolderTree<T extends FolderTreeTask = FolderTreeTask>(
  opts: BuildFolderTreeOptions<T>
): FolderTreeModel<T> {
  const q = String(opts.search ?? '')
    .trim()
    .toLowerCase();
  const fallbackLimit = safeLimit(opts.defaultLimit ?? FOLDER_TASK_DEFAULT_LIMIT, FOLDER_TASK_DEFAULT_LIMIT);
  const tasksMap = opts.tasksByFolder ?? {};
  const groups: FolderTreeTaskGroup<T>[] = [];

  for (const folder of opts.folders ?? []) {
    if (!folder) {
      continue;
    }
    const key = String(folder.id);
    const allTasks = tasksMap[key] ?? [];
    const nameMatch = !q || matchesKeyword(folder.name, q);
    const matchedTasks = q ? allTasks.filter((t) => matchesKeyword(t?.title, q)) : allTasks;
    if (q && !nameMatch && matchedTasks.length === 0) {
      continue;
    }
    const matched = nameMatch ? allTasks : matchedTasks;
    const limit = q ? matched.length : safeLimit(opts.visibleLimits?.[key], fallbackLimit);
    const visible = q ? matched : sliceFolderTasks(matched, limit);
    groups.push({
      folder,
      tasks: visible,
      totalTasks: matched.length,
      hiddenCount: Math.max(0, matched.length - visible.length),
      visibleLimit: q ? visible.length : limit
    });
  }

  const projects = pinnedFirst(groups.filter((g) => g.folder.archived !== true));
  const archived = pinnedFirst(groups.filter((g) => g.folder.archived === true));
  const loose = (opts.looseTasks ?? []).filter((t) => isLooseTask(t) && (!q || matchesKeyword(t.title, q)));

  return { projects, archived, loose };
}
