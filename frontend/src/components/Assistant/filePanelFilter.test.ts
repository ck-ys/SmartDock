import { describe, expect, it } from 'vitest';
import {
  buildFilteredFlatRows,
  CHANGED_FILES_NOTE,
  filterWorkspaceFiles,
  isChangedWorkspaceFile
} from './filePanelFilter';

/**
 * 文件页签工具栏纯函数（答案区板 Q5-1，2026-12-17）：
 * 搜索（路径 / 文件名，忽略大小写）＋「仅看变更」口径（非上传原件的助手产出/改过的文件，不是 Git diff）。
 */
const FILES = [
  { path: 'notes/weekly-report.md', name: 'weekly-report.md', original: false },
  { path: 'input/费用.xlsx', name: '费用.xlsx', original: true },
  { path: 'archive/plan.md', name: 'plan.md' }
];

describe('仅看变更口径', () => {
  it('original=true（上传原件）不算变更；其它（含旧后端缺字段）算变更', () => {
    expect(isChangedWorkspaceFile({ original: true })).toBe(false);
    expect(isChangedWorkspaceFile({ original: false })).toBe(true);
    expect(isChangedWorkspaceFile({})).toBe(true);
  });

  it('口径文案写明「非上传原件」且不是 Git diff', () => {
    expect(CHANGED_FILES_NOTE).toContain('非上传原件');
    expect(CHANGED_FILES_NOTE).toContain('不是 Git diff');
  });
});

describe('filterWorkspaceFiles 搜索与筛选', () => {
  it('搜索匹配路径与文件名，忽略大小写与首尾空白', () => {
    expect(filterWorkspaceFiles(FILES, { query: '  PLAN ' }).map((f) => f.path)).toEqual(['archive/plan.md']);
    expect(filterWorkspaceFiles(FILES, { query: 'weekly' }).map((f) => f.path)).toEqual(['notes/weekly-report.md']);
    expect(filterWorkspaceFiles(FILES, { query: '费用' }).map((f) => f.path)).toEqual(['input/费用.xlsx']);
    expect(filterWorkspaceFiles(FILES, { query: '' })).toHaveLength(3);
    expect(filterWorkspaceFiles(FILES, { query: '没有这个' })).toEqual([]);
  });

  it('仅看变更排除上传原件；与搜索可以叠加', () => {
    expect(filterWorkspaceFiles(FILES, { changedOnly: true }).map((f) => f.path)).toEqual([
      'notes/weekly-report.md',
      'archive/plan.md'
    ]);
    expect(filterWorkspaceFiles(FILES, { changedOnly: true, query: 'input' })).toEqual([]);
    expect(filterWorkspaceFiles(FILES, { changedOnly: true, query: 'notes' }).map((f) => f.path)).toEqual([
      'notes/weekly-report.md'
    ]);
  });

  it('不改入参、空清单返回空', () => {
    const snapshot = JSON.stringify(FILES);
    filterWorkspaceFiles(FILES, { changedOnly: true, query: 'x' });
    expect(JSON.stringify(FILES)).toBe(snapshot);
    expect(filterWorkspaceFiles([], { query: 'a', changedOnly: true })).toEqual([]);
  });
});

describe('buildFilteredFlatRows 扁平行（搜索/筛选时用）', () => {
  it('每份文件一行、depth=0、label 取文件名或路径末段，方便窄栏截断', () => {
    const rows = buildFilteredFlatRows(FILES);
    expect(rows.map((r) => [r.kind, r.depth, r.path, r.label])).toEqual([
      ['file', 0, 'notes/weekly-report.md', 'weekly-report.md'],
      ['file', 0, 'input/费用.xlsx', '费用.xlsx'],
      ['file', 0, 'archive/plan.md', 'plan.md']
    ]);
    expect(rows.every((r) => r.children.length === 0)).toBe(true);
  });

  it('没有 name 字段时从路径取末段；空清单返回空数组', () => {
    expect(buildFilteredFlatRows([{ path: 'a/b/c.txt' }])[0].label).toBe('c.txt');
    expect(buildFilteredFlatRows([])).toEqual([]);
  });
});
