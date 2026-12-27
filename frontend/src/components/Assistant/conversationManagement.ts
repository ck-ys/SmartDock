/**
 * 会话管理（Q6，2026-12-27）：归档管理页与会话删除的纯逻辑。
 * 只放筛选 / 排序 / 选中 / 确认文案；请求与弹框在页面与工作台里做。
 * 契约（子计划 §5）：归档时间取 updated `archivedAt`，缺省回退 lastMessageTime。
 */
import type { AssistantConversation } from '@/api/smartdock/assistant';
import { cnEpoch } from './time';

export type ArchiveSort = 'archivedDesc' | 'archivedAsc';

/** 项目筛选值：全部 / 未归项目 / 指定项目（folder:<id>，与 el-select 的字符串 v-model 对齐） */
export const ARCHIVE_FILTER_ALL = '__all__';
export const ARCHIVE_FILTER_NONE = '__none__';
const ARCHIVE_FILTER_FOLDER_PREFIX = 'folder:';

export function archiveFolderFilterValue(folderId: string | number): string {
  return `${ARCHIVE_FILTER_FOLDER_PREFIX}${String(folderId)}`;
}

export function archiveFilterFolderId(value: string): string | null {
  if (!value.startsWith(ARCHIVE_FILTER_FOLDER_PREFIX)) {
    return null;
  }
  const id = value.slice(ARCHIVE_FILTER_FOLDER_PREFIX.length).trim();
  return id || null;
}

export function folderIdOf(c: Pick<AssistantConversation, 'folderId'>): string | null {
  const raw = c.folderId;
  if (raw === null || raw === undefined) {
    return null;
  }
  const id = String(raw).trim();
  return id || null;
}

/** 未归项目：没有 folderId，也不是 folderTask 标记的项目任务（与 folderTree.isLooseTask 同口径） */
export function isArchiveUnassigned(c: Pick<AssistantConversation, 'folderId' | 'folderTask'>): boolean {
  return folderIdOf(c) === null && c.folderTask !== '1';
}

/** 契约 P2-4：归档页 / 分享管理依赖的接口全部要求 smartdock:assistant:use；超管 *:*:* 放行。
 *  只持工作台入口权限（agentws:workspace:use）的自定义角色不放行，避免页面打开后所有请求 403。 */
export function canUseConversationManage(perms: readonly string[] | null | undefined): boolean {
  const list = perms || [];
  return list.includes('*:*:*') || list.includes('smartdock:assistant:use');
}

/** 行副标题里的项目名：项目名 / 未归项目 / 未命名项目（项目列表还没读到时兜底） */
export function archiveProjectLabel(c: Pick<AssistantConversation, 'folderId' | 'folderTask'>, folderNames: Readonly<Record<string, string>>): string {
  const id = folderIdOf(c);
  if (id) {
    return folderNames[id] || '未命名项目';
  }
  return c.folderTask === '1' ? '项目' : '未归项目';
}

/** 行副标题：项目 · 归档于 MM-DD（归档时间优先 archivedAt，缺省回退 lastMessageTime） */
export function archiveMetaText(c: AssistantConversation, folderNames: Readonly<Record<string, string>>): string {
  const project = archiveProjectLabel(c, folderNames);
  const stamp = String(c.archivedAt || c.lastMessageTime || '').slice(5, 10);
  return stamp ? `${project} · 归档于 ${stamp}` : project;
}

export function filterArchiveRows(rows: readonly AssistantConversation[], filterValue: string): AssistantConversation[] {
  if (!filterValue || filterValue === ARCHIVE_FILTER_ALL) {
    return rows.slice();
  }
  const folderId = archiveFilterFolderId(filterValue);
  if (folderId) {
    return rows.filter((c) => folderIdOf(c) === folderId);
  }
  if (filterValue === ARCHIVE_FILTER_NONE) {
    return rows.filter(isArchiveUnassigned);
  }
  return rows.slice();
}

/** 按归档时间排序（最近归档在前 / 最早归档在前）；不改原数组 */
export function sortArchiveRows(rows: readonly AssistantConversation[], sort: ArchiveSort): AssistantConversation[] {
  const ms = (c: AssistantConversation) => cnEpoch(c.archivedAt || c.lastMessageTime) ?? 0;
  return rows.slice().sort((a, b) => (sort === 'archivedAsc' ? ms(a) - ms(b) : ms(b) - ms(a)));
}

export function toggleArchiveSelection(selected: readonly string[], id: string | number): string[] {
  const key = String(id);
  return selected.includes(key) ? selected.filter((x) => x !== key) : [...selected, key];
}

export function pruneArchiveSelection(selected: readonly string[], rows: readonly Pick<AssistantConversation, 'id'>[]): string[] {
  const visible = new Set(rows.map((r) => String(r.id)));
  return selected.filter((id) => visible.has(id));
}

export interface ArchiveConfirmCopy {
  title: string;
  message: string;
  confirmButtonText: string;
  cancelButtonText: string;
}

/** 单条删除确认：写清删的是哪一条标题；归档（可恢复）与删除（不可恢复）分开说清 */
export function deleteConversationConfirm(title: string): ArchiveConfirmCopy {
  const name = (title || '').trim() || '未命名会话';
  return {
    title: '删除会话',
    message: `删除会话「${name}」？删除后不可恢复；会话会从列表和归档里移除。归档只是收进「已归档」，可随时恢复，不等于删除。`,
    confirmButtonText: '删除',
    cancelButtonText: '取消'
  };
}

/** 批量删除确认：写清删除多少条 */
export function batchDeleteConfirm(count: number): ArchiveConfirmCopy {
  const n = Math.max(0, Math.floor(count));
  return {
    title: '批量删除',
    message: `删除选中的 ${n} 个会话？删除后不可恢复；归档只是收进「已归档」，可随时恢复，不等于删除。`,
    confirmButtonText: '删除',
    cancelButtonText: '取消'
  };
}

/** 删除全部已归档确认：写清多少条，明确只影响归档区 */
export function deleteAllArchivedConfirm(count: number): ArchiveConfirmCopy {
  const n = Math.max(0, Math.floor(count));
  return {
    title: '删除全部已归档',
    message: `删除全部已归档的 ${n} 个会话？删除后不可恢复；只删归档区里的会话，正在进行的会话不受影响。`,
    confirmButtonText: '删除全部',
    cancelButtonText: '取消'
  };
}

export function archiveEmptyText(keyword: string, filterValue: string): string {
  const q = keyword.trim();
  if (q) {
    return `没有匹配「${q}」的已归档会话`;
  }
  if (filterValue && filterValue !== ARCHIVE_FILTER_ALL) {
    return '这个筛选下没有已归档的会话';
  }
  return '还没有已归档的会话';
}
