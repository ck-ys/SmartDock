import { describe, expect, it } from 'vitest';
import {
  buildInlineDiff,
  execOutputOf,
  formatTurnTime,
  mcpActionLabel,
  readVote,
  stepStatusWord,
  toggleVote,
  voteStorageKey,
  writeVote
} from './trace';
import { argPairs } from './toolJson';
import { buildTimeline, kidVerbOf, singleSummaryText, thinkLatestLine, type TlItem } from './turnTimeline';
import { buildTurnStats, formatTurnStats } from './turnStats';
import type { AssistantStep, TextSeg, ThinkSeg } from './useAssistant';

/**
 * Q9 过程行重构纯函数验收（2026-12-27 拍板 Q9 ★ 方案 1）。
 * 覆盖：思考+工具并组、失败计入统计与「其中失败 M」、单行保留目标、
 * 子步骤状态感知动词、执行输出解析、编辑/写入行内 diff、MCP 中文动作名、
 * 历史时间自然日分档、赞踩本地持久化、完整参数不截断。
 */
function step(over: Partial<AssistantStep> & Pick<AssistantStep, 'id' | 'name'>): AssistantStep {
  return {
    verb: over.name,
    argsText: '',
    brief: '',
    resultFull: '',
    status: 'ok',
    startedAt: 0,
    durMs: 0,
    ...over
  };
}

function think(id: string, seq: number, text = '想'): ThinkSeg {
  return { id, text, done: true, startedAt: 0, durMs: 1000, seq };
}

function textSeg(id: string, seq: number): TextSeg {
  return { id, text: '正文', seq, done: true };
}

const never = () => false;

function memStorage() {
  const m = new Map<string, string>();
  return {
    getItem: (k: string) => m.get(k) ?? null,
    setItem: (k: string, v: string) => {
      m.set(k, v);
    },
    removeItem: (k: string) => {
      m.delete(k);
    }
  };
}

describe('Q9-04 思考 + 工具合并成一组', () => {
  it('连续思考与普通工具 ≥2 并成一组，组内保持原先后顺序；单独思考仍是 think、单独工具仍是 single', () => {
    const items = buildTimeline({
      thinkSegs: [think('t1', 1), think('t2', 4)],
      steps: [
        step({ id: 'a', name: 'read_file', seq: 2 }),
        step({ id: 'b', name: 'execute', seq: 3 }),
        step({ id: 'c', name: 'read_file', seq: 5 })
      ],
      isSpecial: never
    });
    expect(items.map((i) => i.kind)).toEqual(['group']);
    const g1 = items[0] as Extract<TlItem, { kind: 'group' }>;
    expect(g1.items).toEqual([
      { kind: 'think', seg: expect.objectContaining({ id: 't1' }) },
      { kind: 'step', step: expect.objectContaining({ id: 'a' }) },
      { kind: 'step', step: expect.objectContaining({ id: 'b' }) },
      { kind: 'think', seg: expect.objectContaining({ id: 't2' }) },
      { kind: 'step', step: expect.objectContaining({ id: 'c' }) }
    ]);
    expect(g1.steps.map((s) => s.id)).toEqual(['a', 'b', 'c']);
    expect(g1.gid).toBe('g:a');

    const loneThink = buildTimeline({ thinkSegs: [think('t9', 1)], steps: [], isSpecial: never });
    expect(loneThink.map((i) => i.kind)).toEqual(['think']);
    const loneTool = buildTimeline({ steps: [step({ id: 's1', name: 'read_file', seq: 1 })], isSpecial: never });
    expect(loneTool.map((i) => i.kind)).toEqual(['single']);
  });

  it('正文 / 待办 / 子智能体 / 特殊工具断开组；特殊工具不进组', () => {
    const items = buildTimeline({
      thinkSegs: [think('t1', 1)],
      steps: [
        step({ id: 'a', name: 'read_file', seq: 2 }),
        step({ id: 'todo', name: 'todo_write', seq: 3 }),
        step({ id: 'b', name: 'execute', seq: 4 }),
        step({ id: 'mcp', name: 'search_files', seq: 5 }),
        step({ id: 'c', name: 'execute', seq: 6 }),
        step({ id: 'd', name: 'dispatch_subagent', seq: 7 }),
        step({ id: 'e', name: 'execute', seq: 8 })
      ],
      textSegs: [textSeg('tx', 9)],
      isSpecial: (s) => s.name === 'search_files',
      subagentMode: false
    });
    expect(items.map((i) => i.kind)).toEqual(['group', 'todo', 'single', 'single', 'single', 'subagent', 'single', 'text']);
    expect((items[0] as Extract<TlItem, { kind: 'group' }>).items.map((e) => e.kind)).toEqual(['think', 'step']);
  });

  it('思考最新摘要取最后一行非空文本', () => {
    expect(thinkLatestLine('第一行\n第二行\n\n')).toBe('第二行');
    expect(thinkLatestLine('单行')).toBe('单行');
    expect(thinkLatestLine('')).toBe('');
  });
});

describe('Q9-01 / Q9-15 单行保留目标 + 子步骤状态感知动词', () => {
  it('单条工具完成保留目标：执行带命令、查阅带关键词、文件行只给动词', () => {
    expect(singleSummaryText(step({ id: '1', name: 'execute', argsText: '{"command":"node gate.cjs --all"}' }))).toBe(
      '已执行 node gate.cjs --all'
    );
    expect(singleSummaryText(step({ id: '2', name: 'web_search', argsText: '{"query":"长图"}' }))).toBe('已搜索 长图');
    expect(singleSummaryText(step({ id: '3', name: 'query_my_todos' }))).toBe('已查阅');
    expect(singleSummaryText(step({ id: '4', name: 'write_file' }))).toBe('已写入');
    expect(singleSummaryText(step({ id: '5', name: 'read_file' }))).toBe('已读取');
  });

  it('子步骤动词跟状态走：运行中 / 失败 / 已停止 / 已拒绝不写「已执行 / 已读取」', () => {
    expect(kidVerbOf(step({ id: '1', name: 'read_file', status: 'run' }))).toBe('读取');
    expect(kidVerbOf(step({ id: '2', name: 'execute', status: 'run' }))).toBe('执行');
    expect(kidVerbOf(step({ id: '3', name: 'execute', status: 'err' }))).toBe('执行');
    expect(kidVerbOf(step({ id: '4', name: 'read_file', status: 'err' }))).toBe('读取');
    expect(kidVerbOf(step({ id: '5', name: 'edit_file', status: 'stopped' }))).toBe('修改');
    expect(kidVerbOf(step({ id: '6', name: 'write_file', status: 'denied' }))).toBe('写入');
    expect(kidVerbOf(step({ id: '7', name: 'read_file', status: 'ok' }))).toBe('已读取');
    expect(stepStatusWord('err')).toBe('失败');
    expect(stepStatusWord('stopped')).toBe('已停止');
    expect(stepStatusWord('denied')).toBe('已拒绝');
    expect(stepStatusWord('ok')).toBe('');
  });
});

describe('Q9-05 失败调用计入统计并在「其中失败」单列', () => {
  it('一成一败执行 → 已执行 2 命令，其中失败 1', () => {
    const stats = buildTurnStats([
      { name: 'execute', status: 'ok' },
      { name: 'execute', status: 'err' }
    ]);
    expect(stats).toMatchObject({ read: 0, exec: 2, edit: 0, fail: 1, hasData: true });
    expect(formatTurnStats(stats)).toBe('已执行 2 命令，其中失败 1');
    expect(formatTurnStats(stats, { running: true })).toBe('执行 2 命令，其中失败 1');
  });

  it('读取 + 失败同样计入；失败写入不增加修改文件数但计入其中失败', () => {
    const stats = buildTurnStats([
      { name: 'read_file', status: 'err', argsText: '{"path":"a.md"}' },
      { name: 'edit_file', status: 'err', argsText: '{"path":"b.md"}' }
    ]);
    expect(stats).toMatchObject({ read: 1, exec: 0, edit: 0, fail: 2, hasData: true });
    expect(formatTurnStats(stats)).toBe('已查阅 1 项，其中失败 2');
  });

  it('无失败时不追加「其中失败」', () => {
    const s = buildTurnStats([{ name: 'execute', status: 'ok' }]);
    expect(formatTurnStats(s)).toBe('已执行 1 命令');
  });
});

describe('Q9-09 赞踩本地持久化', () => {
  it('同向再点撤销、异向切换', () => {
    expect(toggleVote('', 'UP')).toBe('UP');
    expect(toggleVote('UP', 'UP')).toBe('');
    expect(toggleVote('UP', 'DOWN')).toBe('DOWN');
    expect(toggleVote('DOWN', 'DOWN')).toBe('');
  });

  it('按会话 + 问题 + 回答生成稳定键，写入/读出/清空', () => {
    const a = voteStorageKey('t1', '问题', '回答');
    const b = voteStorageKey('t1', '问题', '回答');
    const c = voteStorageKey('t0', '问题', '回答');
    expect(a).toBe(b);
    expect(a).not.toBe(c);
    const st = memStorage();
    expect(readVote(st, a)).toBe('');
    writeVote(st, a, 'DOWN');
    expect(readVote(st, a)).toBe('DOWN');
    writeVote(st, a, '');
    expect(readVote(st, a)).toBe('');
  });
});

describe('Q9-24 MCP 动作名接 ACT 中文映射', () => {
  it('D-22：平台词典命中用中文；未登记 MCP 工具名走中文动作映射或统一兜底，不直出英文', () => {
    expect(mcpActionLabel('read_file')).toBe('读归档');
    expect(mcpActionLabel('read_directory')).toBe('读目录');
    expect(mcpActionLabel('list_directory')).toBe('列目录');
    expect(mcpActionLabel('get_file_info')).toBe('获取文件信息');
    expect(mcpActionLabel('weird__tool-name')).toBe('调用外部工具');
    expect(mcpActionLabel('read_directory', 'read directory')).toBe('读目录');
    expect(mcpActionLabel('read_directory', '调用工具')).toBe('读目录');
    expect(mcpActionLabel('list_directory_with_sizes')).toBe('调用外部工具');
    expect(mcpActionLabel('')).toBe('调用外部工具');
  });
});

describe('Q9-02 参数不再只取前 8 个', () => {
  it('9 个以上参数全部展开', () => {
    const args = Object.fromEntries(Array.from({ length: 11 }, (_, i) => [`k${i}`, i]));
    const pairs = argPairs(JSON.stringify(args));
    expect(pairs).toHaveLength(11);
    expect(pairs[10]).toMatchObject({ raw: 'k10', v: '10' });
  });
});

describe('Q9-06 编辑 / 写入行内 diff', () => {
  it('edit_file 按 old_text/new_text 生成带行号的行内 diff', () => {
    const d = buildInlineDiff(
      step({
        id: 'e1',
        name: 'edit_file',
        argsText: JSON.stringify({ path: 'docs/a.md', old_text: '一\n二\n三', new_text: '一\n二改\n三\n四' })
      })
    );
    expect(d).not.toBeNull();
    expect(d!.path).toBe('docs/a.md');
    expect(d!.added).toBe(2);
    expect(d!.removed).toBe(1);
    expect(d!.rows.some((r) => r.type === 'del' && r.text === '二' && r.oldNo === 2)).toBe(true);
    expect(d!.rows.some((r) => r.type === 'add' && r.text === '二改' && r.newNo === 2)).toBe(true);
    expect(d!.rows.some((r) => r.type === 'same' && r.text === '三' && r.oldNo === 3 && r.newNo === 3)).toBe(true);
    expect(d!.rows.some((r) => r.type === 'add' && r.text === '四' && r.newNo === 4)).toBe(true);
  });

  it('write_file 全文按新增行展示；坏 JSON 返回 null', () => {
    const d = buildInlineDiff(step({ id: 'w1', name: 'write_file', argsText: JSON.stringify({ path: 'x.md', content: '甲\n乙' }) }));
    expect(d!.added).toBe(2);
    expect(d!.removed).toBe(0);
    expect(d!.rows).toEqual([
      { type: 'add', newNo: 1, text: '甲' },
      { type: 'add', newNo: 2, text: '乙' }
    ]);
    expect(buildInlineDiff(step({ id: 'bad', name: 'edit_file', argsText: 'not-json' }))).toBeNull();
  });
});

describe('Q9-06 执行输出解析', () => {
  it('JSON 结果取 stdout/stderr/exitCode；空输出标 noOutput', () => {
    expect(execOutputOf(JSON.stringify({ ok: true, exitCode: 0, stdout: 'hello\nworld', stderr: '' }))).toEqual({
      text: 'hello\nworld',
      exitCode: '0',
      noOutput: false
    });
    expect(execOutputOf(JSON.stringify({ ok: true, exitCode: 0, stdout: '', stderr: '' }))).toEqual({
      text: '',
      exitCode: '0',
      noOutput: true
    });
    expect(execOutputOf(JSON.stringify({ ok: false, exitCode: 2, stdout: '', stderr: 'boom' }))).toEqual({
      text: 'boom',
      exitCode: '2',
      noOutput: false
    });
    expect(execOutputOf('纯文本输出')).toEqual({ text: '纯文本输出', exitCode: null, noOutput: false });
    expect(execOutputOf('')).toEqual({ text: '', exitCode: null, noOutput: true });
  });
});

describe('Q9-19 历史时间按自然日分档', () => {
  it('当天只显时分、昨天「昨天 HH:mm」、当年更早「M月D日 HH:mm」、跨年「YYYY年M月D日 HH:mm」', () => {
    const now = new Date(2026, 11, 27, 15, 30, 0).getTime();
    const today = new Date(2026, 11, 27, 9, 5, 0).getTime();
    const yesterday = new Date(2026, 11, 26, 23, 59, 0).getTime();
    const earlier = new Date(2026, 10, 5, 8, 7, 0).getTime();
    const lastYear = new Date(2025, 11, 31, 22, 0, 0).getTime();
    expect(formatTurnTime(today, now)).toBe('09:05');
    expect(formatTurnTime(yesterday, now)).toBe('昨天 23:59');
    expect(formatTurnTime(earlier, now)).toBe('11月5日 08:07');
    expect(formatTurnTime(lastYear, now)).toBe('2025年12月31日 22:00');
    expect(formatTurnTime(0, now)).toBe('');
  });
});
