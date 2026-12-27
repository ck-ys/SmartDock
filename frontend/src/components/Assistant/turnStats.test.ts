import { describe, expect, it } from 'vitest';
import { buildTurnStats, formatTurnStats, stepFilePath } from './turnStats';

describe('Q6-B / Q7-1 过程统计文案', () => {
  it('空步骤不产生统计行', () => {
    const s = buildTurnStats([]);
    expect(s).toEqual({ read: 0, exec: 0, edit: 0, fail: 0, hasData: false, hasEdit: false });
    expect(formatTurnStats(s)).toBe('');
  });

  it('按类别计数：已查阅 N 项，已执行 N 命令，已修改 N 文件', () => {
    const s = buildTurnStats([
      { name: 'read_file', status: 'ok', argsText: '{"path":"docs/a.md"}', resultFull: '{"ok":true,"path":"docs/a.md","version":2}' },
      { name: 'query_my_todos', status: 'ok' },
      { name: 'execute', status: 'ok' },
      { name: 'write_file', status: 'ok', argsText: '{"path":"docs/a.md"}', resultFull: '{"ok":true,"path":"docs/a.md","version":3}' },
      { name: 'edit_file', status: 'ok', argsText: '{"path":"docs/b.html"}', resultFull: '{"ok":true,"path":"docs/b.html","version":2}' },
      { name: 'act_remind', status: 'ok' }
    ]);
    expect(s).toMatchObject({ read: 2, exec: 1, edit: 2, hasData: true, hasEdit: true });
    expect(formatTurnStats(s)).toBe('已查阅 2 项，已执行 1 命令，已修改 2 文件');
  });

  it('同一路径写多次只算 1 个文件；失败写入不算修改', () => {
    const s = buildTurnStats([
      { name: 'write_file', status: 'ok', argsText: '{"path":"a.md"}', resultFull: '{"ok":true,"path":"a.md","version":1}' },
      { name: 'edit_file', status: 'ok', argsText: '{"path":"a.md"}', resultFull: '{"ok":true,"path":"a.md","version":2}' },
      { name: 'edit_file', status: 'err', argsText: '{"path":"b.md"}', resultFull: '{"ok":false}' }
    ]);
    expect(s.edit).toBe(1);
    expect(s.hasEdit).toBe(true);
  });

  it('只有查阅/执行时左侧不用铅笔（hasEdit=false）', () => {
    const s = buildTurnStats([{ name: 'read_file', status: 'ok', argsText: '{"path":"a.md"}' }]);
    expect(s).toMatchObject({ read: 1, exec: 0, edit: 0, hasData: true, hasEdit: false });
    expect(formatTurnStats(s)).toBe('已查阅 1 项');
  });

  it('stepFilePath：读取文件工具入参 path，文件写工具结果 path 兜底，非文件工具不猜', () => {
    expect(stepFilePath({ name: 'read_file', argsText: '{"path":"docs/readme.md"}' })).toBe('docs/readme.md');
    expect(stepFilePath({ name: 'edit_file', resultFull: '{"ok":true,"path":"src/a.ts","version":2}' })).toBe('src/a.ts');
    expect(stepFilePath({ name: 'query_my_todos', argsText: '{"path":"x"}' })).toBe('');
  });

  it('doc_toolbox 只读动作算查阅不算修改；写入动作只算另存出的结果文件', () => {
    const s = buildTurnStats([
      { name: 'doc_toolbox', status: 'ok', argsText: '{"action":"inspect","path":"费用.xlsx"}', resultFull: '{"ok":true,"path":"费用.xlsx"}' },
      { name: 'doc_toolbox', status: 'ok', argsText: '{"action":"read_text","path":"费用.xlsx"}', resultFull: '{"ok":true,"path":"费用.xlsx"}' },
      {
        name: 'doc_toolbox',
        status: 'ok',
        argsText: '{"action":"set_column","path":"费用.xlsx"}',
        resultFull: '{"ok":true,"path":"费用-万元.xlsx","version":1}'
      }
    ]);
    expect(s).toMatchObject({ read: 2, edit: 1, hasEdit: true });
    expect(formatTurnStats(s)).toBe('已查阅 2 项，已修改 1 文件');
  });

  it('DSFlash D-02：grep/glob 等检索读取工具计入已查阅，不落入其它类别', () => {
    const s = buildTurnStats([
      { name: 'grep_files', status: 'ok', argsText: '{"pattern":"纪要","path":"notes"}' },
      { name: 'glob_files', status: 'ok', argsText: '{"pattern":"**/*.md"}' },
      { name: 'memory_read', status: 'ok' },
      { name: 'view_skill', status: 'ok' }
    ]);
    expect(s).toMatchObject({ read: 4, exec: 0, edit: 0, fail: 0, hasData: true });
    expect(formatTurnStats(s)).toBe('已查阅 4 项');
  });

  it('Q9-05：失败的查阅/执行也计入统计，并在「其中失败」单列', () => {
    const s = buildTurnStats([
      { name: 'read_file', status: 'err', argsText: '{"path":"a.md"}' },
      { name: 'execute', status: 'err' },
      { name: 'execute', status: 'ok' }
    ]);
    expect(s).toMatchObject({ read: 1, exec: 2, edit: 0, fail: 2 });
    expect(formatTurnStats(s)).toBe('已查阅 1 项，已执行 2 命令，其中失败 2');
  });

  it('已拒绝 / 已停止的写文件步骤不算修改、也不算失败（只认 ok）；运行中的写文件仍计入进度', () => {
    const s = buildTurnStats([
      { name: 'write_file', status: 'ok', argsText: '{"path":"a.md"}', resultFull: '{"ok":true,"path":"a.md","version":1}' },
      { name: 'edit_file', status: 'denied', argsText: '{"path":"b.md"}', resultFull: '{"ok":true,"path":"b.md","version":1}' },
      { name: 'write_file', status: 'stopped', argsText: '{"path":"c.md"}', resultFull: '{"ok":true,"path":"c.md","version":1}' }
    ]);
    expect(s).toMatchObject({ edit: 1, fail: 0, hasEdit: true });
    expect(formatTurnStats(s)).toBe('已修改 1 文件');
    const live = buildTurnStats([
      { name: 'execute', status: 'ok' },
      { name: 'execute', status: 'ok' },
      { name: 'edit_file', status: 'run', argsText: '{"path":"zh-CN.ts"}' }
    ]);
    expect(live).toMatchObject({ exec: 2, edit: 1, fail: 0 });
    expect(formatTurnStats(live, { running: true })).toBe('执行 2 命令，修改 1 文件');
  });

  it('Q6-1 进行中：去掉「已」字，失败同样单列', () => {
    const s = buildTurnStats([
      { name: 'read_file', status: 'ok', argsText: '{"path":"docs/a.md"}', resultFull: '{"ok":true,"path":"docs/a.md","version":2}' },
      { name: 'query_my_todos', status: 'ok' },
      { name: 'execute', status: 'ok' },
      { name: 'write_file', status: 'ok', argsText: '{"path":"docs/a.md"}', resultFull: '{"ok":true,"path":"docs/a.md","version":3}' },
      { name: 'edit_file', status: 'err', argsText: '{"path":"docs/b.html"}' }
    ]);
    expect(formatTurnStats(s, { running: true })).toBe('查阅 2 项，执行 1 命令，修改 1 文件，其中失败 1');
    expect(formatTurnStats(s)).toBe('已查阅 2 项，已执行 1 命令，已修改 1 文件，其中失败 1');
    expect(formatTurnStats(buildTurnStats([]), { running: true })).toBe('');
  });
});
