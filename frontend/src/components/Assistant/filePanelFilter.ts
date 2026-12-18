/**
 * 文件页签工具栏纯函数（答案区板 Q5-1，2026-12-17）。
 *
 * 搜索：按路径 / 文件名匹配，忽略大小写与首尾空白；
 * 「仅看变更」口径：非上传原件的助手产出 / 改过的文件（上传原件 original=true 只读、助手不改它）。
 * 本仓没有 Git 基线，口径文案在界面上写明「不是 Git diff」，避免误解。
 */
import { shouldClip, type FileTreeNode } from './fileTree';

export interface FilterableWorkspaceFile {
  path: string;
  name?: string;
  original?: boolean;
}

export const CHANGED_FILES_NOTE =
  '仅看变更：非上传原件的助手产出/改过的文件（不是 Git diff）；「审查」页签里可逐行看改动。';

/** 仅看变更：上传原件（original=true）不算；缺字段（旧后端）按非原件处理 */
export function isChangedWorkspaceFile(file: { original?: boolean }): boolean {
  return file.original !== true;
}

export function filterWorkspaceFiles<T extends FilterableWorkspaceFile>(
  files: T[] | null | undefined,
  opts: { query?: string; changedOnly?: boolean } = {}
): T[] {
  const list = files ?? [];
  const q = (opts.query ?? '').trim().toLowerCase();
  if (!q && !opts.changedOnly) {
    return list.slice();
  }
  return list.filter((f) => {
    if (opts.changedOnly && !isChangedWorkspaceFile(f)) {
      return false;
    }
    if (!q) {
      return true;
    }
    const path = (f.path ?? '').toLowerCase();
    const name = (f.name ?? '').toLowerCase();
    return path.includes(q) || name.includes(q);
  });
}

/** 搜索 / 仅看变更激活时，文件清单拍平成文件行（不显示目录行，避免空目录干扰） */
export function buildFilteredFlatRows(files: Array<{ path: string; name?: string }> | null | undefined): FileTreeNode[] {
  return (files ?? []).map((f) => {
    const label = f.name || f.path.split('/').pop() || f.path;
    return {
      kind: 'file' as const,
      path: f.path,
      label,
      depth: 0,
      fileCount: 0,
      createdByAssistant: false,
      justCreated: false,
      empty: false,
      clipped: shouldClip(label),
      children: []
    };
  });
}
