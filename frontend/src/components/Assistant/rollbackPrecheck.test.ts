import { describe, expect, it } from 'vitest';
import { buildRollbackPrecheck, rollbackPrecheckNeedsVersions } from './rollbackPrecheck';
import type { TurnFileEntry } from './turnFiles';

/**
 * 回滚预检纯函数（三张板并行 Q4 案 1 / 契约 §1.6）：
 * 只读分类三组（可安全撤销 / 不能安全撤销 / 已忽略），不发请求、不碰 Vue。
 * 口径：新建文件 = 已忽略（不随回滚删除）；版本未知归不能安全撤销，不藏进已忽略。
 */
function entry(path: string, firstVersion: number | undefined, lastVersion: number | undefined, writes = 1): TurnFileEntry {
  const created = firstVersion === undefined ? null : firstVersion === 1 ? true : false;
  return {
    path,
    first: { path, version: firstVersion },
    last: { path, version: lastVersion },
    writes,
    created
  };
}

describe('rollbackPrecheck：三组分类', () => {
  it('全安全：旧文件最新版等于本轮最后版本、基线仍在 → 可安全撤销；新建文件 → 已忽略', () => {
    const result = buildRollbackPrecheck({
      entries: [entry('notes/weekly-report.md', 2, 3, 2), entry('notes/plan.md', 2, 2, 1), entry('notes/meeting.md', 1, 1, 1)],
      versionsByPath: {
        'notes/weekly-report.md': [{ version: 1 }, { version: 2 }, { version: 3 }],
        'notes/plan.md': [{ version: 1 }, { version: 2 }]
      }
    });
    expect(result.safe.map((i) => i.path)).toEqual(['notes/weekly-report.md', 'notes/plan.md']);
    expect(result.safe[0]).toMatchObject({ baseVersion: 1, lastVersion: 3, writes: 2, laterVersions: null });
    expect(result.unsafe).toEqual([]);
    expect(result.ignored.map((i) => i.path)).toEqual(['notes/meeting.md']);
    expect(result.ignored[0].reason).toContain('不随回滚删除');
    expect(result.hasUnsafe).toBe(false);
    expect(result.canConfirm).toBe(true);
  });

  it('本轮之后又被改过：不能安全撤销，显示又改了几版 + 本轮写入次数；整批不可确认', () => {
    const result = buildRollbackPrecheck({
      entries: [entry('notes/weekly-report.md', 2, 3, 2), entry('notes/plan.md', 2, 2, 1)],
      versionsByPath: {
        'notes/weekly-report.md': [{ version: 1 }, { version: 2 }, { version: 3 }],
        'notes/plan.md': [{ version: 1 }, { version: 2 }, { version: 3 }, { version: 4 }]
      }
    });
    expect(result.safe.map((i) => i.path)).toEqual(['notes/weekly-report.md']);
    expect(result.unsafe).toHaveLength(1);
    expect(result.unsafe[0]).toMatchObject({
      path: 'notes/plan.md',
      writes: 1,
      laterVersions: 2,
      baseVersion: 1,
      lastVersion: 2
    });
    expect(result.unsafe[0].reason).toContain('本轮之后又改了 2 版');
    expect(result.hasUnsafe).toBe(true);
    expect(result.canConfirm).toBe(false);
  });

  it('被改名/移动/删除（blockedPaths）：不能安全撤销，原因原样显示，不查版本', () => {
    const renamed = entry('notes/a.md', 2, 3, 1);
    const blocked = { 'notes/a.md': '已改名为 归档/a.md，无法回滚' };
    expect(rollbackPrecheckNeedsVersions(renamed, blocked)).toBe(false);
    const result = buildRollbackPrecheck({
      entries: [renamed],
      versionsByPath: {},
      blockedPaths: blocked
    });
    expect(result.safe).toEqual([]);
    expect(result.unsafe).toHaveLength(1);
    expect(result.unsafe[0].reason).toBe('已改名为 归档/a.md，无法回滚');
    expect(result.hasUnsafe).toBe(true);
    expect(result.canConfirm).toBe(false);
  });

  it('基线版被清理（只保留最近 5 版）：不能安全撤销', () => {
    // 同一轮写了 5 次（第 11–15 版），当前最新 = 本轮最后版本 15，但基线第 10 版已被清理
    const result = buildRollbackPrecheck({
      entries: [entry('notes/old.md', 11, 15, 5)],
      versionsByPath: { 'notes/old.md': [{ version: 11 }, { version: 12 }, { version: 13 }, { version: 14 }, { version: 15 }] }
    });
    expect(result.unsafe).toHaveLength(1);
    expect(result.unsafe[0].reason).toContain('已被清理');
    expect(result.unsafe[0].reason).toContain('最近 5 版');
    expect(result.canConfirm).toBe(false);
  });

  it('本轮结果缺版本号 / 版本未知：归不能安全撤销（不藏进已忽略）', () => {
    const result = buildRollbackPrecheck({
      entries: [entry('notes/unknown.md', undefined, 3, 1)],
      versionsByPath: {}
    });
    expect(result.ignored).toEqual([]);
    expect(result.unsafe).toHaveLength(1);
    expect(result.unsafe[0].path).toBe('notes/unknown.md');
    expect(result.unsafe[0].reason).toContain('版本未知');
    expect(result.canConfirm).toBe(false);
  });

  it('查版本失败（null）：不能安全撤销，原因写查版本失败', () => {
    const result = buildRollbackPrecheck({
      entries: [entry('notes/fail.md', 2, 3, 1)],
      versionsByPath: { 'notes/fail.md': null }
    });
    expect(result.unsafe).toHaveLength(1);
    expect(result.unsafe[0].reason).toContain('查版本失败');
    expect(result.canConfirm).toBe(false);
  });

  it('版本记录为空 / 当前最新版低于本轮版本：不能安全撤销，不冒充安全', () => {
    const empty = buildRollbackPrecheck({
      entries: [entry('notes/empty.md', 2, 3, 1)],
      versionsByPath: { 'notes/empty.md': [] }
    });
    expect(empty.unsafe[0].reason).toContain('查不到版本记录');

    const lower = buildRollbackPrecheck({
      entries: [entry('notes/lower.md', 2, 3, 1)],
      versionsByPath: { 'notes/lower.md': [{ version: 1 }, { version: 2 }] }
    });
    expect(lower.unsafe[0].reason).toContain('不一致');
    expect(lower.canConfirm).toBe(false);
  });

  it('全部是新建文件：没有可安全撤销的项，确认不可用', () => {
    const result = buildRollbackPrecheck({
      entries: [entry('notes/new.md', 1, 1, 1)],
      versionsByPath: {}
    });
    expect(result.safe).toEqual([]);
    expect(result.unsafe).toEqual([]);
    expect(result.ignored).toHaveLength(1);
    expect(result.hasUnsafe).toBe(false);
    expect(result.canConfirm).toBe(false);
  });
});

describe('rollbackPrecheck：需要查版本的条目', () => {
  it('只有已有文件且版本号已知、未被 blocked 的条目需要查版本', () => {
    expect(rollbackPrecheckNeedsVersions(entry('a.md', 2, 3, 1))).toBe(true);
    expect(rollbackPrecheckNeedsVersions(entry('new.md', 1, 1, 1))).toBe(false);
    expect(rollbackPrecheckNeedsVersions(entry('unknown.md', undefined, undefined, 1))).toBe(false);
    expect(rollbackPrecheckNeedsVersions(entry('moved.md', 2, 3, 1), { 'moved.md': '已移动，无法回滚' })).toBe(false);
  });
});
