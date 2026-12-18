import { describe, expect, it } from 'vitest';
import {
  formatDiffCounts,
  formatDiffSummary,
  formatDiffVersionPair,
  isBinaryWorkspacePath,
  looksBinaryText,
  previewLineDiff
} from './reviewDiff';
import type { DiffDisplayRow, DiffRow } from './reviewDiff';

/**
 * 审查页·行级 diff 纯函数（答案区板 Q3-1，2026-12-17）。
 * 覆盖：新增 / 删除 / 修改 / 空内容 / 截断 / 大文件 / 二进制 / 无法比较 / 缺版本 / 版本切换口径。
 */
function ok(input: Parameters<typeof previewLineDiff>[0]) {
  const res = previewLineDiff(input);
  expect(res.status, `期望可预览，实际：${res.status === 'na' ? res.reason : 'ok'}`).toBe('ok');
  return res as Extract<typeof res, { status: 'ok' }>;
}
function linesOf(rows: DiffDisplayRow[], kind: 'add' | 'del'): DiffRow[] {
  return rows.filter((r): r is DiffRow => r.kind === kind && 'oldNo' in r);
}

describe('previewLineDiff 逐行预览', () => {
  it('修改：红删绿增、行号对得上、删行排在增行前', () => {
    const res = ok({
      path: 'notes/weekly-report.md',
      oldText: 'a\nb\nc\n',
      newText: 'a\nB\nc\nd\n',
      oldVersion: 2,
      newVersion: 3
    });
    expect(res.added).toBe(2);
    expect(res.removed).toBe(1);
    expect(res.identical).toBe(false);
    const changes = res.rows.filter((r) => r.kind !== 'hunk' && r.kind !== 'skip');
    const del = changes.find((r) => r.kind === 'del');
    const adds = changes.filter((r) => r.kind === 'add');
    expect(del).toMatchObject({ kind: 'del', oldNo: 2, newNo: null, text: 'b' });
    expect(adds.map((r) => `${r.newNo}:${r.text}`)).toEqual(['2:B', '4:d']);
    expect(changes.findIndex((r) => r.kind === 'del')).toBeLessThan(changes.findIndex((r) => r.kind === 'add'));
    expect(res.rows.some((r) => r.kind === 'hunk' && /^@@ -\d+,\d+ \+\d+,\d+ @@$/.test(r.text))).toBe(true);
  });

  it('新增文件（created=true）：基线为空，全部按新增算；不要求旧版本号', () => {
    const res = ok({
      path: 'notes/meeting.md',
      oldText: '不该被用到的旧文本',
      newText: '# 会议纪要\n结论：继续推进\n',
      created: true,
      newVersion: 1
    });
    expect(res.added).toBe(2);
    expect(res.removed).toBe(0);
    expect(linesOf(res.rows, 'add').map((r) => `${r.newNo}:${r.text}`)).toEqual([
      '1:# 会议纪要',
      '2:结论：继续推进'
    ]);
    expect(res.rows.find((r) => r.kind === 'hunk')).toMatchObject({ text: '@@ -0,0 +1,2 @@' });
  });

  it('删除：从有到空，全部按删除算', () => {
    const res = ok({ path: 'notes/old.md', oldText: 'x\ny\n', newText: '', oldVersion: 2, newVersion: 3 });
    expect(res.added).toBe(0);
    expect(res.removed).toBe(2);
    expect(linesOf(res.rows, 'del').map((r) => `${r.oldNo}:${r.text}`)).toEqual(['1:x', '2:y']);
    expect(res.rows.find((r) => r.kind === 'hunk')).toMatchObject({ text: '@@ -1,2 +0,0 @@' });
  });

  it('空内容：两版都空算 ok、无行、identical；不算无法比较', () => {
    const res = ok({ path: 'empty.md', oldText: '', newText: '', oldVersion: 1, newVersion: 2 });
    expect(res.added).toBe(0);
    expect(res.removed).toBe(0);
    expect(res.rows).toEqual([]);
    expect(res.identical).toBe(true);
    expect(res.empty).toBe(true);
  });

  it('只有换行符 / 末尾换行差异算相同（与 turnFiles 同口径）', () => {
    const res = ok({ path: 'a.md', oldText: 'a\r\nb\r\n', newText: 'a\nb', oldVersion: 1, newVersion: 2 });
    expect(res.added).toBe(0);
    expect(res.removed).toBe(0);
    expect(res.identical).toBe(true);
  });

  it('中间改动：只显示改动附近上下文，远处未变行折叠成省略提示，并给出 hunk 头', () => {
    const oldLines = Array.from({ length: 30 }, (_, i) => `line ${i + 1}`);
    const newLines = oldLines.slice();
    newLines[14] = 'line 15 改过';
    const res = ok({ path: 'big.txt', oldText: oldLines.join('\n'), newText: newLines.join('\n'), oldVersion: 1, newVersion: 2 });
    expect(res.added).toBe(1);
    expect(res.removed).toBe(1);
    const skips = res.rows.filter((r) => r.kind === 'skip');
    expect(skips.length).toBeGreaterThanOrEqual(2);
    expect(skips[0]).toMatchObject({ kind: 'skip', count: 11 });
    expect(skips[0].text).toContain('省略 11 行');
    const hunks = res.rows.filter((r) => r.kind === 'hunk');
    expect(hunks).toHaveLength(1);
    expect(hunks[0]).toMatchObject({ text: '@@ -12,7 +12,7 @@' });
  });

  it('截断：任一侧 truncated 直接无法逐行预览', () => {
    const a = previewLineDiff({ path: 'a.md', oldText: 'a', newText: 'b', oldVersion: 1, newVersion: 2, newTruncated: true });
    expect(a.status).toBe('na');
    if (a.status === 'na') expect(a.reason).toContain('无法逐行预览');
    const b = previewLineDiff({ path: 'a.md', oldText: 'a', newText: 'b', oldVersion: 1, newVersion: 2, oldTruncated: true });
    expect(b.status).toBe('na');
    if (b.status === 'na') expect(b.reason).toContain('无法逐行预览');
  });

  it('大文件：行数超 3000 或字符总量超上限都拒绝硬算', () => {
    const many = Array.from({ length: 3001 }, (_, i) => `line ${i}`).join('\n');
    const lineCap = previewLineDiff({ path: 'a.txt', oldText: '', newText: many, created: true, newVersion: 1 });
    expect(lineCap.status).toBe('na');
    if (lineCap.status === 'na') expect(lineCap.reason).toContain('无法逐行预览');
    const charCap = previewLineDiff({
      path: 'a.txt',
      oldText: 'x'.repeat(800_000),
      newText: 'y'.repeat(800_000),
      oldVersion: 1,
      newVersion: 2
    });
    expect(charCap.status).toBe('na');
    if (charCap.status === 'na') expect(charCap.reason).toContain('无法逐行预览');
  });

  it('二进制：文档 / 图片 / 压缩包按路径拒；正文带 NUL 也拒', () => {
    expect(isBinaryWorkspacePath('报表.xlsx')).toBe(true);
    expect(isBinaryWorkspacePath('截图.png')).toBe(true);
    expect(isBinaryWorkspacePath('打包.zip')).toBe(true);
    expect(isBinaryWorkspacePath('notes.md')).toBe(false);
    expect(looksBinaryText('abc\u0000def')).toBe(true);
    expect(looksBinaryText('普通文本')).toBe(false);
    const p1 = previewLineDiff({ path: '打包.zip', oldText: '', newText: 'x', created: true, newVersion: 1 });
    expect(p1).toMatchObject({ status: 'na', reason: '二进制文件，无法逐行预览' });
    const p2 = previewLineDiff({ path: 'a.md', oldText: '', newText: 'a\u0000b', oldVersion: 1, newVersion: 2 });
    expect(p2).toMatchObject({ status: 'na', reason: '二进制文件，无法逐行预览' });
  });

  it('无法比较：改动范围太大（LCS 单元格超上限）给「无法逐行预览」而不是卡死', () => {
    const oldLines = Array.from({ length: 2500 }, (_, i) => `old-${i}`);
    const newLines = Array.from({ length: 2500 }, (_, i) => `new-${i}`);
    const res = previewLineDiff({
      path: 'both.txt',
      oldText: oldLines.join('\n'),
      newText: newLines.join('\n'),
      oldVersion: 1,
      newVersion: 2
    });
    expect(res.status).toBe('na');
    if (res.status === 'na') expect(res.reason).toContain('无法逐行预览');
  });

  it('缺版本：修改文件缺任一版本号 → 无法逐行预览；新建缺新版本号也拒', () => {
    const a = previewLineDiff({ path: 'a.md', oldText: 'a', newText: 'b', oldVersion: null, newVersion: 3 });
    expect(a.status).toBe('na');
    if (a.status === 'na') expect(a.reason).toContain('无法逐行预览');
    const b = previewLineDiff({ path: 'a.md', oldText: 'a', newText: 'b', oldVersion: 2, newVersion: undefined });
    expect(b.status).toBe('na');
    if (b.status === 'na') expect(b.reason).toContain('无法逐行预览');
    const c = previewLineDiff({ path: 'new.md', oldText: '', newText: 'a', created: true, newVersion: null });
    expect(c.status).toBe('na');
    if (c.status === 'na') expect(c.reason).toContain('无法逐行预览');
  });

  it('调用方传入 missingReason 时直接返回该原因（如上一版已被清理）', () => {
    const res = previewLineDiff({
      path: 'a.md',
      oldText: '',
      newText: 'b',
      oldVersion: 2,
      newVersion: 3,
      missingReason: '上一版内容已被清理，无法逐行预览'
    });
    expect(res).toEqual({ status: 'na', reason: '上一版内容已被清理，无法逐行预览' });
  });
});

describe('diff 文案口径', () => {
  it('版本对与行差：第 X 版 → 第 Y 版 · +A −B；新建文件单独说', () => {
    expect(formatDiffVersionPair(2, 3)).toBe('第 2 版 → 第 3 版');
    expect(formatDiffVersionPair(null, 1)).toBe('新建 · 第 1 版');
    expect(formatDiffVersionPair(undefined, undefined)).toBe('版本未知');
    expect(formatDiffCounts(3, 0)).toBe('+3 −0');
    expect(formatDiffSummary(2, 3, 3, 0)).toBe('第 2 版 → 第 3 版 · +3 −0');
    expect(formatDiffSummary(null, 1, 4, 0)).toBe('新建 · 第 1 版 · +4 −0');
    expect(formatDiffSummary(2, 3, null, null)).toBe('第 2 版 → 第 3 版 · 无法逐行预览');
    expect(formatDiffSummary(null, null, null, null)).toBe('版本未知 · 无法逐行预览');
  });
});
