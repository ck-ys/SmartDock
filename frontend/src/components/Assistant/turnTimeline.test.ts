import { describe, expect, it } from 'vitest';
import {
  buildTimeline,
  groupFailCount,
  groupFilePaths,
  groupIconKind,
  isFileRowStep,
  isPureFileGroup,
  kidVerbOf,
  runningVerbOf,
  singleSummaryText,
  stepTargetText,
  type TlItem
} from './turnTimeline';
import type { AssistantStep, TextSeg, ThinkSeg } from './useAssistant';
import { toolCategory } from './trace';

/**
 * 过程行时间线（2026-12-20 拍板 Q1–Q4/Q7）：纯函数。
 * 判据：按 seq 交错；相邻普通工具 ≥2 并一行、1 步单独成行；正文/思考/待办/子智能体/特殊卡断开；
 * 纯改文件行给文件名（最多 3 +N）；失败计数与图标优先级（铅笔 > 终端 > 放大镜）；运行中写法不带「已」。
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

function textSeg(id: string, text: string, seq: number): TextSeg {
  return { id, text, seq, done: true };
}

function thinkSeg(id: string, seq: number): ThinkSeg {
  return { id, text: '想', done: true, startedAt: 0, durMs: 1000, seq };
}

const never = () => false;

describe('buildTimeline 时间线排布', () => {
  it('连续「思考 + 普通工具」并成一行；中间夹待办/正文断开；单步不合并', () => {
    const steps: AssistantStep[] = [
      step({ id: 'a', name: 'read_file', seq: 2, argsText: '{"path":"a.md"}' }),
      step({ id: 'b', name: 'read_file', seq: 3, argsText: '{"path":"b.md"}' }),
      step({ id: 'c', name: 'execute', seq: 5, argsText: '{"command":"ls"}' }),
      step({ id: 'd', name: 'todo_write', seq: 6 }),
      step({ id: 'e', name: 'execute', seq: 8 }),
      step({ id: 'f', name: 'query_my_todos', seq: 10 }),
      step({ id: 'g', name: 'execute', seq: 11 })
    ];
    const items = buildTimeline({
      textSegs: [textSeg('tx1', '中间说一句', 7)],
      thinkSegs: [thinkSeg('th1', 1)],
      steps,
      isSpecial: (s) => s.name === 'todo_write'
    });
    expect(items.map((i) => i.kind)).toEqual(['group', 'todo', 'text', 'group']);
    const g1 = items[0] as Extract<TlItem, { kind: 'group' }>;
    expect(g1.steps.map((s) => s.id)).toEqual(['a', 'b', 'c']);
    expect(g1.items.map((e) => e.kind)).toEqual(['think', 'step', 'step', 'step']);
    const g2 = items[3] as Extract<TlItem, { kind: 'group' }>;
    expect(g2.steps.map((s) => s.id)).toEqual(['e', 'f', 'g']);
  });

  it('特殊工具单独成行且断开两边：不并进普通组', () => {
    const steps: AssistantStep[] = [
      step({ id: 'a', name: 'read_file', seq: 1 }),
      step({ id: 'mcp', name: 'search_files', seq: 2 }),
      step({ id: 'b', name: 'read_file', seq: 3 }),
      step({ id: 'c', name: 'read_file', seq: 4 })
    ];
    const items = buildTimeline({ steps, isSpecial: (s) => s.name === 'search_files' });
    expect(items.map((i) => i.kind)).toEqual(['single', 'single', 'group']);
    expect((items[1] as Extract<TlItem, { kind: 'single' }>).step.id).toBe('mcp');
  });

  it('Q9-08：派发子智能体一律单独成行（不再只在 agent 工作台生效），两边工具不合并', () => {
    const steps: AssistantStep[] = [
      step({ id: 'a', name: 'read_file', seq: 1 }),
      step({ id: 'd1', name: 'dispatch_subagent', seq: 2 }),
      step({ id: 'b', name: 'read_file', seq: 3 })
    ];
    const sub = buildTimeline({ steps, subagentMode: true, isSpecial: (s) => s.name === 'dispatch_subagent' });
    expect(sub.map((i) => i.kind)).toEqual(['single', 'subagent', 'single']);
    const plain = buildTimeline({ steps, subagentMode: false, isSpecial: never });
    expect(plain.map((i) => i.kind)).toEqual(['single', 'subagent', 'single']);
  });

  it('无 seq 的旧行排在最后（稳定保序）；老数据正文兜底段（seq=MAX）排末尾', () => {
    const steps: AssistantStep[] = [
      step({ id: 'no1', name: 'read_file' }),
      step({ id: 's1', name: 'read_file', seq: 1 })
    ];
    const items = buildTimeline({ steps, isSpecial: never });
    // 两步都是无特殊且相邻（中间无断点）→ 合并成一组，组内顺序按原序
    expect(items).toHaveLength(1);
    expect((items[0] as Extract<TlItem, { kind: 'group' }>).steps.map((s) => s.id)).toEqual(['s1', 'no1']);

    const withLegacyText = buildTimeline({
      steps: [step({ id: 's1', name: 'execute', seq: 2 })],
      textSegs: [textSeg('legacy-text', '旧正文', Number.MAX_SAFE_INTEGER)],
      isSpecial: never
    });
    expect(withLegacyText.map((i) => i.kind)).toEqual(['single', 'text']);
  });

  it('Q9-04：思考段按 seq 与工具并进同组（不再切开工具组）', () => {
    const items = buildTimeline({
      thinkSegs: [thinkSeg('th1', 1), thinkSeg('th2', 4)],
      steps: [
        step({ id: 'a', name: 'read_file', seq: 2 }),
        step({ id: 'b', name: 'read_file', seq: 3 }),
        step({ id: 'c', name: 'read_file', seq: 5 })
      ],
      isSpecial: never
    });
    expect(items.map((i) => i.kind)).toEqual(['group']);
    expect((items[0] as Extract<TlItem, { kind: 'group' }>).items.map((e) => e.kind)).toEqual([
      'think',
      'step',
      'step',
      'think',
      'step'
    ]);
  });

  it('组键 gid 只按首个步骤 id，不随排序下标漂移（前面插入正文/思考后不变）', () => {
    const steps: AssistantStep[] = [
      step({ id: 'a', name: 'read_file', seq: 5 }),
      step({ id: 'b', name: 'read_file', seq: 6 })
    ];
    const before = buildTimeline({ steps, isSpecial: never });
    const after = buildTimeline({
      steps,
      textSegs: [textSeg('tx0', '更早的正文', 1)],
      thinkSegs: [thinkSeg('th0', 2)],
      isSpecial: never
    });
    const gBefore = before.find((i) => i.kind === 'group') as Extract<TlItem, { kind: 'group' }>;
    const gAfter = after.find((i) => i.kind === 'group') as Extract<TlItem, { kind: 'group' }>;
    expect(gBefore.gid).toBe('g:a');
    expect(gAfter.gid).toBe(gBefore.gid);
  });
});

describe('过程行文案与分组判定', () => {
  it('图标优先级：有改文件 → pencil，否则有执行 → terminal，再否则 search（无 layers）', () => {
    expect(groupIconKind([step({ id: '1', name: 'read_file' }), step({ id: '2', name: 'execute' })])).toBe('terminal');
    expect(
      groupIconKind([step({ id: '1', name: 'read_file' }), step({ id: '2', name: 'execute' }), step({ id: '3', name: 'edit_file' })])
    ).toBe('pencil');
    expect(groupIconKind([step({ id: '1', name: 'read_file' }), step({ id: '2', name: 'query_my_todos' })])).toBe('search');
    // 失败步不算数：只有失败的写文件不画铅笔
    expect(
      groupIconKind([step({ id: '1', name: 'read_file' }), step({ id: '2', name: 'write_file', status: 'err' })])
    ).toBe('search');
  });

  it('失败步不计数；组失败数单独算', () => {
    expect(groupFailCount([step({ id: '1', name: 'read_file', status: 'err' }), step({ id: '2', name: 'read_file' })])).toBe(1);
  });

  it('纯改文件组：全是文件写（含失败的写文件）才算；混进查阅/执行就不算；成功文件去重最多 3 个 +N', () => {
    const pure: AssistantStep[] = [
      step({ id: '1', name: 'write_file', argsText: '{"path":"a.md"}', resultFull: '{"ok":true,"path":"a.md","version":2}' }),
      step({ id: '2', name: 'edit_file', argsText: '{"path":"b.md"}', resultFull: '{"ok":true,"path":"b.md","version":2}' }),
      step({ id: '3', name: 'edit_file', argsText: '{"path":"a.md"}', resultFull: '{"ok":true,"path":"a.md","version":3}' }),
      step({ id: '4', name: 'write_file', argsText: '{"path":"c.md"}', resultFull: '{"ok":true,"path":"c.md","version":1}' }),
      step({ id: '5', name: 'write_file', argsText: '{"path":"d.md"}', status: 'err' })
    ];
    expect(isPureFileGroup(pure)).toBe(true);
    // 失败写文件（d.md）没有成功结果，不进文件名；成功去重 a/b/c 正好 3 个，无 +N
    expect(groupFilePaths(pure)).toEqual({ shown: ['a.md', 'b.md', 'c.md'], rest: 0 });
    // 再加一个成功文件 → 只列前 3 个，其余折 +N
    const four = [...pure, step({ id: '6', name: 'write_file', argsText: '{"path":"e.md"}', resultFull: '{"ok":true,"path":"e.md","version":1}' })];
    expect(groupFilePaths(four)).toEqual({ shown: ['a.md', 'b.md', 'c.md'], rest: 1 });

    const mixed = [...pure, step({ id: '6', name: 'query_audit_log', status: 'err' })];
    expect(isPureFileGroup(mixed)).toBe(false);
    expect(groupFilePaths(mixed)).toEqual({ shown: [], rest: 0 });

    const readOnly = [step({ id: '1', name: 'read_file', argsText: '{"path":"a.md"}' })];
    expect(isPureFileGroup(readOnly)).toBe(false);
  });

  it('文件行识别与动词：已读取 / 已写入 / 已编辑；运行中去掉「已」', () => {
    expect(isFileRowStep(step({ id: '1', name: 'read_file' }))).toBe(true);
    expect(isFileRowStep(step({ id: '1', name: 'execute' }))).toBe(false);
    expect(kidVerbOf(step({ id: '1', name: 'read_file' }))).toBe('已读取');
    expect(kidVerbOf(step({ id: '1', name: 'write_file' }))).toBe('已写入');
    expect(kidVerbOf(step({ id: '1', name: 'edit_file' }))).toBe('已编辑');
    expect(kidVerbOf(step({ id: '1', name: 'execute' }))).toBe('已执行');
    expect(kidVerbOf(step({ id: '1', name: 'query_my_todos' }))).toBe('已查阅');
    expect(kidVerbOf(step({ id: '1', name: 'web_search' }))).toBe('已搜索');
    expect(runningVerbOf(step({ id: '1', name: 'edit_file' }))).toBe('修改');
    expect(runningVerbOf(step({ id: '1', name: 'write_file' }))).toBe('写入');
    expect(runningVerbOf(step({ id: '1', name: 'read_file' }))).toBe('读取');
    expect(runningVerbOf(step({ id: '1', name: 'execute' }))).toBe('执行');
    expect(runningVerbOf(step({ id: '1', name: 'query_my_todos' }))).toBe('查阅');
  });

  it('单步行字样（Q9-01）：保留目标（已执行 命令 / 已搜索 关键词），文件行只写动词；目标文本取命令或参数', () => {
    expect(singleSummaryText(step({ id: '1', name: 'execute' }))).toBe('已执行');
    expect(singleSummaryText(step({ id: '1', name: 'query_my_todos' }))).toBe('已查阅');
    expect(singleSummaryText(step({ id: '1', name: 'execute', argsText: '{"command":"node gate.cjs --vw 1440"}' }))).toBe(
      '已执行 node gate.cjs --vw 1440'
    );
    expect(singleSummaryText(step({ id: '1', name: 'web_search', argsText: '{"query":"长图"}' }))).toBe('已搜索 长图');
    expect(singleSummaryText(step({ id: '1', name: 'write_file' }))).toBe('已写入');
    expect(singleSummaryText(step({ id: '1', name: 'read_file' }))).toBe('已读取');
    expect(stepTargetText(step({ id: '1', name: 'execute', argsText: '{"command":"node gate.cjs --vw 1440"}' }))).toBe(
      'node gate.cjs --vw 1440'
    );
    expect(stepTargetText(step({ id: '1', name: 'web_search', argsText: '{"query":"长图"}' }))).toBe('长图');
    expect(stepTargetText(step({ id: '1', name: 'knowledge_search', argsText: '{"query":"年假"}' }))).toBe('年假');
    expect(stepTargetText(step({ id: '1', name: 'query_audit_log', verb: '查询审计' }))).toBe('查询审计');
  });

  it('DSFlash D-02：grep/glob/memory/技能读取类工具按查阅归类，目标取搜索关键词（pattern/glob）而不是目录', () => {
    expect(toolCategory('grep_files')).toBe('read');
    expect(toolCategory('glob_files')).toBe('read');
    expect(toolCategory('memory_read')).toBe('read');
    expect(toolCategory('load_skill_through_path')).toBe('read');
    expect(toolCategory('view_skill')).toBe('read');
    const grep = step({ id: '1', name: 'grep_files', argsText: '{"pattern":"纪要","path":"notes"}' });
    expect(stepTargetText(grep)).toBe('纪要');
    expect(singleSummaryText(grep)).toBe('已查阅 纪要');
    expect(kidVerbOf(grep)).toBe('已查阅');
    const glob = step({ id: '1', name: 'glob_files', argsText: '{"pattern":"**/*.md","path":"docs"}' });
    expect(stepTargetText(glob)).toBe('**/*.md');
    expect(stepTargetText(step({ id: '1', name: 'glob_files', argsText: '{"glob":"*.ts","path":"src"}' }))).toBe('*.ts');
    // 只有 path 时退回 path；都没有时退回动词，不把工具名当目标
    expect(stepTargetText(step({ id: '1', name: 'grep_files', argsText: '{"path":"notes"}' }))).toBe('notes');
    expect(stepTargetText(step({ id: '1', name: 'grep_files', argsText: '{}' }))).toBe('grep_files');
  });

  it('知识库检索工具显示「查询知识库」与命中条数，不暴露库 id / 连接地址', () => {
    expect(kidVerbOf(step({ id: '1', name: 'knowledge_search' }))).toBe('已查询知识库');
    expect(runningVerbOf(step({ id: '1', name: 'knowledge_search' }))).toBe('查询知识库');
    const ok = step({
      id: '1',
      name: 'knowledge_search',
      resultFull: JSON.stringify({
        tool: 'knowledge_search',
        status: 'OK',
        kbId: 'kb-secret',
        connectionUrl: 'http://127.0.0.1:18080',
        references: [{ index: 1, fileName: '员工手册.pdf', snippet: '年假 5 天' }]
      })
    });
    const summary = singleSummaryText(ok);
    expect(summary).toBe('查询知识库 · 找到 1 条资料');
    expect(summary).not.toContain('kb-secret');
    expect(summary).not.toContain('127.0.0.1');
    expect(singleSummaryText(step({ id: '2', name: 'knowledge_search' }))).toBe('查询知识库');
    expect(singleSummaryText(step({ id: '3', name: 'knowledge_search', resultFull: JSON.stringify({ tool: 'knowledge_search', status: 'EMPTY', references: [] }) }))).toBe(
      '查询知识库 · 找到 0 条资料'
    );
  });
});
