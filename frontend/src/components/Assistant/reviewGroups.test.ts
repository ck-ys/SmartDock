import { describe, expect, it } from 'vitest';
import {
  collectReviewRounds,
  currentReviewFileCount,
  reviewFileCount,
  reviewRoundsFor,
  reviewStatKey
} from './reviewGroups';
import type { ReviewStepLike, ReviewTurnLike } from './reviewGroups';

/**
 * 审查页·回合聚合纯函数（答案区板 Q2-1，2026-12-17）。
 * 只从现有回合 steps 收集（复用 collectTurnFiles），不另造后端；历史缺失如实标「记录不全」，不编数字。
 */
function step(name: string, result: unknown, status = 'ok', argsText = ''): ReviewStepLike {
  return {
    name,
    status,
    argsText,
    resultFull: typeof result === 'string' ? result : JSON.stringify(result),
    brief: ''
  };
}
function write(path: string, version?: number, lines = 10): Record<string, unknown> {
  return { ok: true, path, name: path.split('/').pop(), version, bytes: 100, lines };
}

function turn(id: string, steps: ReviewStepLike[]): ReviewTurnLike {
  return { id, question: 'q', startedAt: 0, steps };
}

describe('collectReviewRounds 回合聚合', () => {
  it('按回合号从旧到新编号，最后一轮标 current', () => {
    const rounds = collectReviewRounds([
      turn('t1', [step('write_file', write('notes/a.md', 3))]),
      turn('t2', [step('edit_file', write('notes/a.md', 4))]),
      turn('t3', [step('write_file', write('notes/b.md', 1, 3))])
    ]);
    expect(rounds.map((r) => [r.roundNo, r.current, r.key])).toEqual([
      [1, false, 't1'],
      [2, false, 't2'],
      [3, true, 't3']
    ]);
    expect(rounds[2].files[0]).toMatchObject({
      path: 'notes/b.md',
      name: 'b.md',
      created: true,
      firstVersion: 1,
      lastVersion: 1,
      writes: 1,
      lastLines: 3,
      versionMissing: false
    });
    expect(rounds[0].files[0]).toMatchObject({
      path: 'notes/a.md',
      created: false,
      firstVersion: 3,
      lastVersion: 3,
      versionMissing: false
    });
  });

  it('同一轮同一文件写多次仍是一条，首版 / 尾版 / 次数来自 collectTurnFiles', () => {
    const rounds = collectReviewRounds([
      turn('t1', [
        step('write_file', write('notes/weekly-report.md', 2, 10)),
        step('edit_file', write('notes/weekly-report.md', 3, 12))
      ])
    ]);
    const f = rounds[0].files[0];
    expect(rounds[0].files).toHaveLength(1);
    expect(f.firstVersion).toBe(2);
    expect(f.lastVersion).toBe(3);
    expect(f.writes).toBe(2);
    expect(f.created).toBe(false);
  });

  it('失败写入计入 failed，不算文件改动', () => {
    const rounds = collectReviewRounds([
      turn('t1', [step('write_file', '{"ok":false,"message":"磁盘满了"}', 'err'), step('write_file', write('a.md', 1, 2))])
    ]);
    expect(rounds[0].failed).toBe(1);
    expect(rounds[0].files.map((f) => f.path)).toEqual(['a.md']);
    expect(rounds[0].incomplete).toBe(false);
  });

  it('历史回合工具结果被截断（路径都没留下）：标 incomplete + 「工具结果只留前 120 字」', () => {
    const truncated = '{"ok":true,"path":"notes/meeting';
    const rounds = collectReviewRounds([turn('t1', [step('write_file', truncated)])]);
    expect(rounds[0].files).toEqual([]);
    expect(rounds[0].incomplete).toBe(true);
    expect(rounds[0].incompleteNote).toBe('工具结果只留前 120 字');
  });

  it('历史回合有路径缺版本：文件列出但标 versionMissing + incomplete', () => {
    const cut = '{"ok":true,"path":"notes/a.md","name":"a.md","version":';
    const rounds = collectReviewRounds([
      turn('t1', [step('write_file', cut)]),
      turn('t2', [step('write_file', write('b.md', 1, 2))])
    ]);
    const r1 = rounds[0];
    expect(r1.files).toHaveLength(1);
    expect(r1.files[0]).toMatchObject({ path: 'notes/a.md', firstVersion: null, lastVersion: null, versionMissing: true });
    expect(r1.incomplete).toBe(true);
    expect(r1.incompleteNote).toContain('版本');
  });

  it('当前轮没有文件写入：files 空、incomplete=false（界面可说「本轮没有改文件」）', () => {
    const rounds = collectReviewRounds([turn('t1', [step('read_file', write('a.md', 1))])]);
    expect(rounds[0].files).toEqual([]);
    expect(rounds[0].incomplete).toBe(false);
    expect(rounds[0].failed).toBe(0);
  });

  it('doc_toolbox 只读动作不算写文件（不误报记录不全）', () => {
    const rounds = collectReviewRounds([
      turn('t1', [step('doc_toolbox', { ok: true, path: 'a.docx' }, 'ok', '{"action":"inspect","source":"a.docx"}')])
    ]);
    expect(rounds[0].files).toEqual([]);
    expect(rounds[0].incomplete).toBe(false);
  });
});

describe('reviewRoundsFor 范围筛选与计数', () => {
  const rounds = collectReviewRounds([
    turn('t1', [step('write_file', '{"ok":true,"path":"lost.md')]),
    turn('t2', [step('write_file', write('notes/a.md', 2)), step('write_file', write('notes/b.md', 1, 2))]),
    turn('t3', [step('read_file', write('x.md', 1))]),
    turn('t4', [step('write_file', write('notes/c.md', 1, 3))])
  ]);

  it('current 只返回最后一轮（哪怕没有改文件）', () => {
    const cur = reviewRoundsFor(rounds, 'current');
    expect(cur).toHaveLength(1);
    expect(cur[0].current).toBe(true);
    expect(cur[0].files.map((f) => f.path)).toEqual(['notes/c.md']);
  });

  it('all 按新→旧列有文件 / 记录不全的回合，跳过纯问答回合', () => {
    const all = reviewRoundsFor(rounds, 'all');
    expect(all.map((r) => r.roundNo)).toEqual([4, 2, 1]);
    expect(all.map((r) => r.files.length)).toEqual([1, 2, 0]);
    expect(all[2].incomplete).toBe(true);
  });

  it('计数：全部回合条数 = 各回合文件行合计；本轮条数 = 最后一轮文件行数', () => {
    expect(reviewFileCount(rounds)).toBe(3);
    expect(currentReviewFileCount(rounds)).toBe(1);
    expect(reviewFileCount(rounds.filter((r) => r.current))).toBe(1);
  });

  it('没有回合 / null 都返回空数组，不抛错', () => {
    expect(collectReviewRounds(null)).toEqual([]);
    expect(collectReviewRounds(undefined)).toEqual([]);
    expect(reviewRoundsFor([], 'all')).toEqual([]);
    expect(reviewFileCount([])).toBe(0);
    expect(currentReviewFileCount([])).toBe(0);
  });

  it('统计缓存键含会话 / 回合 / 路径 / 版本，同一路径不同版本不串', () => {
    const r = rounds[1];
    const f = r.files[0];
    const k1 = reviewStatKey('t1', r, f);
    const k2 = reviewStatKey('t2', r, f);
    const k3 = reviewStatKey('t1', r, { ...f, lastVersion: 9 });
    expect(k1).not.toBe(k2);
    expect(k1).not.toBe(k3);
    expect(k1).toContain('notes/a.md');
  });
});
