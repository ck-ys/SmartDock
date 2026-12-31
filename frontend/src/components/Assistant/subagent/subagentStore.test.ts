import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import type { DirectoryVo, EventVo, RunVo } from './subagentTypes';

import {
  buildChildTimeline,
  canStopRun,
  dispatchRunIdsFromTurns,
  formatElapsed,
  groupDirectory,
  isActiveStatus,
  isTerminalStatus,
  mergeEvents,
  mergeRuns,
  nextPollDelay,
  parseDispatchArgs,
  parseDispatchBrief,
  parseDispatchResult,
  pruneDeadTabs,
  runEditedFiles,
  runElapsedMs,
  runSummaryText,
  runTodos,
  statusDotKind,
  statusLabel,
  subagentStore,
  subagentTone
} from './subagentStore';
import { buildSideTabs, nextActiveAfterClose, replaceActiveIfHidden, siderTabs } from './siderTabs';

function run(over: Partial<RunVo> = {}): RunVo {
  return {
    runId: 'r1',
    defId: 1,
    slug: 'general-purpose',
    name: '通用执行',
    color: 'blue',
    parentThreadId: 't1',
    parentRunId: 'p1',
    status: 'running',
    taskText: '读一下周报模板',
    latestAction: '正在读 uploads/周报模板.docx',
    resultSummary: null,
    errorMessage: null,
    todoItems: [],
    editedFiles: [],
    startedAt: 1_000,
    endedAt: null,
    elapsedMs: 0,
    updatedAt: 1_000,
    ...over
  } as RunVo;
}

function event(seq: number, type: string, payload: unknown): EventVo {
  return { seq, type, payload, createdAt: '2026-12-19T00:00:00Z' } as EventVo;
}

function directory(over: Partial<DirectoryVo> = {}): DirectoryVo {
  return {
    running: [],
    ended: [],
    endedTotal: 0,
    hasMoreEnded: false,
    page: 1,
    pageSize: 20,
    ...over
  } as DirectoryVo;
}

describe('子智能体 7 态映射', () => {
  it('7 态都有中文文案，终态/活跃态判定正确', () => {
    expect(statusLabel('running')).toBe('运行中');
    expect(statusLabel('waiting')).toBe('等待中');
    expect(statusLabel('blocked')).toBe('已阻塞');
    expect(statusLabel('completed')).toBe('已完成');
    expect(statusLabel('failed')).toBe('失败');
    expect(statusLabel('cancelled')).toBe('已取消');
    expect(statusLabel('lost')).toBe('已丢失');
    expect(statusLabel('nope')).toBe('未知');

    expect(['running', 'waiting', 'blocked'].every((s) => isActiveStatus(s))).toBe(true);
    expect(['completed', 'failed', 'cancelled', 'lost'].every((s) => isTerminalStatus(s))).toBe(true);
    expect(isTerminalStatus('running')).toBe(false);
    expect(canStopRun(run({ status: 'running' }))).toBe(true);
    expect(canStopRun(run({ status: 'blocked' }))).toBe(true);
    expect(canStopRun(run({ status: 'waiting' }))).toBe(true);
    expect(canStopRun(run({ status: 'completed' }))).toBe(false);
  });

  it('状态点档位：运行中/完成/失败/等待(含阻塞)/取消丢失 各自有档位', () => {
    expect(statusDotKind('running')).toBe('run');
    expect(statusDotKind('completed')).toBe('done');
    expect(statusDotKind('failed')).toBe('fail');
    expect(statusDotKind('waiting')).toBe('wait');
    expect(statusDotKind('blocked')).toBe('wait');
    expect(statusDotKind('cancelled')).toBe('off');
    expect(statusDotKind('lost')).toBe('off');
  });

  it('头像色 5 档映射稳定（中文名与色值都落到已知档）', () => {
    expect(subagentTone('蓝')).toBe('blue');
    expect(subagentTone('绿')).toBe('green');
    expect(subagentTone('橙')).toBe('orange');
    expect(subagentTone('紫')).toBe('purple');
    expect(subagentTone('青')).toBe('cyan');
    expect(['blue', 'green', 'orange', 'purple', 'cyan']).toContain(subagentTone('#2f5fd0'));
    expect(subagentTone('')).toBe('blue');
  });
});

describe('耗时与摘要', () => {
  it('formatElapsed 按秒/分/时给出人话', () => {
    expect(formatElapsed(-5)).toBe('0 秒');
    expect(formatElapsed(0)).toBe('0 秒');
    expect(formatElapsed(12_400)).toBe('12 秒');
    expect(formatElapsed(42_000)).toBe('42 秒');
    expect(formatElapsed(65_000)).toBe('1 分 5 秒');
    expect(formatElapsed(3_600_000 + 120_000)).toBe('1 小时 2 分');
  });

  it('runElapsedMs：运行中用 now - startedAt；终态用 elapsedMs 或 endedAt-startedAt', () => {
    const live = run({ status: 'running', startedAt: 1_000 });
    expect(runElapsedMs(live, 43_000)).toBe(42_000);
    const done = run({ status: 'completed', startedAt: 1_000, endedAt: 13_000, elapsedMs: 12_000 });
    expect(runElapsedMs(done, 99_000)).toBe(12_000);
    const doneNoMs = run({ status: 'completed', startedAt: 1_000, endedAt: 13_000, elapsedMs: 0 });
    expect(runElapsedMs(doneNoMs, 99_000)).toBe(12_000);
    // ISO 字符串时间也能算
    const iso = run({
      status: 'completed',
      startedAt: '2026-12-19T00:00:00Z' as never,
      endedAt: '2026-12-19T00:00:10Z' as never,
      elapsedMs: 0
    });
    expect(runElapsedMs(iso, 0)).toBe(10_000);
  });

  it('runElapsedMs：终态缺少 endedAt 时优先 elapsedMs（不随 now 增长），缺时间字段回 0；活跃态不读 elapsedMs', () => {
    const terminalNoEndedAt = run({
      status: 'completed',
      startedAt: 1_000,
      endedAt: null,
      elapsedMs: 5_000
    });
    expect(runElapsedMs(terminalNoEndedAt, 99_000)).toBe(5_000);

    const activeWithElapsed = run({ status: 'running', startedAt: 1_000, endedAt: 13_000, elapsedMs: 9_000 });
    expect(runElapsedMs(activeWithElapsed, 43_000)).toBe(42_000);

    expect(runElapsedMs(run({ status: 'completed', startedAt: 0, endedAt: null, elapsedMs: 0 }), 99_000)).toBe(0);
    expect(runElapsedMs(run({ status: 'running', startedAt: null, elapsedMs: 0 }), 99_000)).toBe(0);
  });

  it('runSummaryText 按状态选摘要并压成单行', () => {
    expect(runSummaryText(run({ status: 'running', latestAction: '正在\n读文件', taskText: '任务' }))).toBe('正在 读文件');
    expect(runSummaryText(run({ status: 'running', latestAction: '', taskText: '任务文本' }))).toBe('任务文本');
    expect(
      runSummaryText(run({ status: 'completed', latestAction: '正在收尾', resultSummary: '做完啦  ' }))
    ).toBe('做完啦');
    expect(
      runSummaryText(run({ status: 'failed', latestAction: '', resultSummary: '', errorMessage: '超时', taskText: '任务' }))
    ).toBe('超时');
    expect(runSummaryText(run({ status: 'cancelled', latestAction: '已停止', resultSummary: '结果', taskText: '任务' }))).toBe('已停止');
  });
});

describe('mergeRuns / groupDirectory / 事件增量 / 剪枝', () => {
  it('mergeRuns 按 runId 更新并追加，不丢已有顺序', () => {
    const a = run({ runId: 'a', status: 'running', updatedAt: 2 });
    const b = run({ runId: 'b', status: 'waiting' });
    const merged = mergeRuns([a, b], [run({ runId: 'a', status: 'completed' }), run({ runId: 'c', status: 'running' })]);
    expect(merged.map((r) => r.runId)).toEqual(['a', 'b', 'c']);
    expect(merged[0].status).toBe('completed');
    expect(merged[1].status).toBe('waiting');
  });

  it('groupDirectory 按状态分组：运行中按 startedAt 倒序、已结束按 endedAt 倒序，去重', () => {
    const runs = [
      run({ runId: 'e1', status: 'completed', startedAt: 10, endedAt: 100 }),
      run({ runId: 'r1', status: 'running', startedAt: 50 }),
      run({ runId: 'e2', status: 'failed', startedAt: 20, endedAt: 200 }),
      run({ runId: 'w1', status: 'waiting', startedAt: 60 }),
      run({ runId: 'b1', status: 'blocked', startedAt: 40 }),
      run({ runId: 'r1', status: 'running', startedAt: 50, latestAction: '新' })
    ];
    const g = groupDirectory(runs);
    expect(g.running.map((r) => r.runId)).toEqual(['w1', 'r1', 'b1']);
    expect(g.ended.map((r) => r.runId)).toEqual(['e2', 'e1']);
    expect(g.running.find((r) => r.runId === 'r1')?.latestAction).toBe('新');
  });

  it('mergeEvents 按 seq 去重升序，后到的同 seq 覆盖', () => {
    const prev = [event(1, 'text', { delta: 'a' }), event(3, 'text', { delta: 'c' })];
    const next = [event(2, 'text', { delta: 'b' }), event(3, 'text', { delta: 'C' })];
    const merged = mergeEvents(prev, next);
    expect(merged.map((e) => e.seq)).toEqual([1, 2, 3]);
    expect((merged[2].payload as { delta: string }).delta).toBe('C');
  });

  it('pruneDeadTabs 只保留仍存在/有效的子体页签并保序去重', () => {
    expect(pruneDeadTabs(['r1', 'r2', 'r3', 'r1'], ['r3', 'r1', 'rX'])).toEqual(['r1', 'r3']);
    expect(pruneDeadTabs([], ['r1'])).toEqual([]);
  });

  it('nextPollDelay：有活跃子体 1000ms，否则停止（null）', () => {
    expect(nextPollDelay([])).toBeNull();
    expect(nextPollDelay([run({ status: 'completed' })])).toBeNull();
    expect(nextPollDelay([run({ status: 'completed' }), run({ runId: 'r2', status: 'running' })])).toBe(1000);
    expect(nextPollDelay([run({ status: 'completed' }), run({ runId: 'r2', status: 'blocked' })])).toBe(1000);
  });
});

describe('事件投影：待办 / 改文件 / 时间线 / 派活参数', () => {
  it('runEditedFiles 从事件 file_edit 聚合（同路径累加行差、最新 diff），无事件回退 run.editedFiles', () => {
    const events = [
      event(1, 'file_edit', { path: 'notes/a.md', added: 5, removed: 1, diff: [{ type: 'add', text: '+a' }], version: 1 }),
      event(2, 'file_edit', { path: 'notes/b.md', added: 2, removed: 0, diff: [], version: 1 }),
      event(3, 'file_edit', { path: 'notes/a.md', added: 7, removed: 2, diff: [{ type: 'add', text: '+b' }], version: 2 })
    ];
    const edited = runEditedFiles(run({ editedFiles: [] }), events);
    expect(edited.map((f) => f.path)).toEqual(['notes/a.md', 'notes/b.md']);
    expect(edited[0]).toMatchObject({ added: 12, removed: 3, version: 2 });
    expect(edited[0].diff[0].text).toBe('+b');
    expect(edited[1]).toMatchObject({ added: 2, removed: 0 });

    const fallback = runEditedFiles(
      run({
        editedFiles: [{ path: 'x.md', added: 4, removed: 1, version: 3, diff: [{ type: 'same' as never, text: 'x' }] }]
      }),
      []
    );
    expect(fallback[0]).toMatchObject({ path: 'x.md', added: 4, removed: 1, version: 3 });
  });

  it('runTodos 优先最新 todo 事件，回退 run.todoItems，状态归一并过滤非法项', () => {
    const r = run({
      todoItems: [
        { content: '读模板', status: 'completed', priority: 'medium' },
        { content: '提取', status: 'in_progress', priority: 'high' },
        { content: '写回', status: 'pending', priority: 'low' }
      ] as never
    });
    expect(runTodos(r, []).map((t) => t.status)).toEqual(['completed', 'in_progress', 'pending']);
    const fromEvents = runTodos(r, [
      event(1, 'todo', {
        items: [
          { content: 'A', status: 'completed' },
          { content: 'B', status: 'weird' },
          { content: '', status: 'pending' }
        ]
      })
    ]);
    expect(fromEvents).toEqual([
      { content: 'A', status: 'completed', priority: 'medium' },
      { content: 'B', status: 'pending', priority: 'medium' }
    ]);
  });

  it('buildChildTimeline 配对 tool_call/tool_result，合并连续文本，带出 result/error', () => {
    const events = [
      event(1, 'started', {}),
      event(2, 'task', { text: '任务' }),
      event(3, 'text', { delta: '我先读' }),
      event(4, 'text', { delta: '模板。' }),
      event(5, 'tool_call', { tool: 'read_file', args: { path: 'uploads/周报模板.docx' }, callId: 'c1' }),
      event(6, 'tool_result', { tool: 'read_file', callId: 'c1', ok: true, durationMs: 400, summary: '读完' }),
      event(7, 'text', { delta: '然后检索。' }),
      event(8, 'tool_call', { tool: 'grep_files', args: '{"pattern":"留存口径"}', callId: 'c2' }),
      event(9, 'tool_result', { tool: 'grep_files', callId: 'c2', ok: false, durationMs: 200, summary: '失败' }),
      event(10, 'result', { summary: '最终结果' }),
      event(11, 'error', { message: '出错了' })
    ];
    const tl = buildChildTimeline(events);
    expect(tl.map((i) => i.kind)).toEqual(['text', 'tool', 'text', 'tool', 'result', 'error']);
    expect(tl[0]).toMatchObject({ kind: 'text', text: '我先读模板。' });
    expect(tl[1]).toMatchObject({
      kind: 'tool',
      tool: 'read_file',
      argsSummary: 'uploads/周报模板.docx',
      status: 'ok',
      durationMs: 400
    });
    expect(tl[3]).toMatchObject({ kind: 'tool', tool: 'grep_files', status: 'err', durationMs: 200 });
    expect(tl[3].kind === 'tool' && tl[3].argsSummary).toContain('留存口径');
    expect(tl[4]).toMatchObject({ kind: 'result', text: '最终结果' });
    expect(tl[5]).toMatchObject({ kind: 'error', text: '出错了' });
  });

  it('buildChildTimeline 合并同 callId 的重复 tool_call 并忽略 __fragment__ 流式片段，只留一条已配对工具行', () => {
    const events = [
      event(4, 'tool_call', { tool: 'list_files', args: {}, callId: 'c1' }),
      event(5, 'tool_call', { tool: '__fragment__', args: {}, callId: 'c1' }),
      event(6, 'tool_call', { tool: 'list_files', args: {}, callId: 'c1' }),
      event(7, 'tool_result', { tool: 'list_files', callId: 'c1', ok: true, durationMs: 25, summary: '空目录' })
    ];
    const tl = buildChildTimeline(events);
    expect(tl.filter((i) => i.kind === 'tool')).toEqual([
      expect.objectContaining({ kind: 'tool', tool: 'list_files', status: 'ok', durationMs: 25 })
    ]);
    expect(tl.some((i) => i.kind === 'tool' && i.tool === '__fragment__')).toBe(false);
  });

  it('parseDispatchResult / parseDispatchArgs 解析容错，坏 JSON 不抛错', () => {
    expect(parseDispatchResult(JSON.stringify({ status: 'STARTED', runId: 'r-9', name: '查数', message: '已派发' }))).toMatchObject({
      runId: 'r-9',
      status: 'STARTED',
      name: '查数'
    });
    expect(parseDispatchResult('not-json')).toBeNull();
    expect(parseDispatchResult('')).toBeNull();
    expect(parseDispatchResult(JSON.stringify({ status: 'REJECTED', message: '不可用' }))).toMatchObject({
      status: 'REJECTED',
      message: '不可用'
    });
    expect(parseDispatchArgs(JSON.stringify({ name: '查数', task: '查一下' }))).toEqual({ name: '查数', task: '查一下' });
    expect(parseDispatchArgs('坏参数')).toEqual({});
  });

  it('parseDispatchResult 兼容双层编码 JSON 字符串（AGUI 二次编码），非法/非对象 JSON 回退 null', () => {
    const payload = { status: 'STARTED', runId: 'r-9', name: '查数', message: '已派发', resultSummary: '已启动' };
    expect(parseDispatchResult(JSON.stringify(payload))).toEqual(payload);
    expect(parseDispatchResult(JSON.stringify(JSON.stringify(payload)))).toEqual(payload);
    expect(parseDispatchResult(JSON.stringify(`  ${JSON.stringify(payload)}  `))).toEqual(payload);
    // 直接传入对象也按原语义解析
    expect(parseDispatchResult(payload)).toEqual(payload);

    expect(parseDispatchResult(JSON.stringify('not-json'))).toBeNull();
    expect(parseDispatchResult(JSON.stringify(JSON.stringify('not-json')))).toBeNull();
    expect(parseDispatchResult('{"status":')).toBeNull();
    expect(parseDispatchResult(JSON.stringify([1, 2]))).toBeNull();
    expect(parseDispatchResult(JSON.stringify(null))).toBeNull();
    expect(parseDispatchResult('null')).toBeNull();
  });

  it('dispatchRunIdsFromTurns 只解析 dispatch_subagent 的 runId 并去重，坏结果/非派活步骤跳过', () => {
    const turns = [
      { steps: [{ name: 'read_file', resultFull: '{"runId":"other"}' }] },
      {
        steps: [
          { name: 'dispatch_subagent', resultFull: JSON.stringify({ status: 'STARTED', runId: 'r-1' }) },
          { name: 'dispatch_subagent', resultFull: JSON.stringify({ status: 'STARTED', runId: 'r-1' }) },
          { name: 'dispatch_subagent', resultFull: 'not-json' }
        ]
      },
      { steps: [{ name: 'dispatch_subagent', resultFull: JSON.stringify({ status: 'STARTED', runId: 'r-2' }) }] }
    ];
    expect(dispatchRunIdsFromTurns(turns)).toEqual(['r-1', 'r-2']);
    expect(dispatchRunIdsFromTurns([])).toEqual([]);
    expect(dispatchRunIdsFromTurns(null)).toEqual([]);
  });

  it('parseDispatchBrief 从历史回放截断的 brief（120 字、双层转义）提取 runId/name/status/message', () => {
    const brief =
      '"{\\"status\\":\\"STARTED\\",\\"runId\\":\\"608d09268cc34b00820b2f732ff56d19\\",\\"name\\":\\"只读探索\\",\\"message\\":\\"子智能体已在后台开始执行，可用 ';
    expect(parseDispatchBrief(brief)).toEqual({
      status: 'STARTED',
      runId: '608d09268cc34b00820b2f732ff56d19',
      name: '只读探索',
      message: '子智能体已在后台开始执行，可用'
    });
    expect(parseDispatchBrief('')).toBeNull();
    expect(parseDispatchBrief('not-json')).toBeNull();
    // 历史步骤 brief 也能唤醒轮询（resultFull 不落库）
    expect(
      dispatchRunIdsFromTurns([{ steps: [{ name: 'dispatch_subagent', resultFull: '', brief }] }])
    ).toEqual(['608d09268cc34b00820b2f732ff56d19']);
  });
});

describe('subagentStore：按 thread 管理、分页 20、事件增量、空态不造数', () => {
  beforeEach(() => {
    subagentStore.reset();
    siderTabs.reset();
  });
  afterEach(() => {
    subagentStore.reset();
    siderTabs.reset();
  });

  it('空态：没有 run 时数组为空、合计 0，不制造任何假 run', () => {
    subagentStore.setThread('t1');
    expect(subagentStore.state.running).toEqual([]);
    expect(subagentStore.state.ended).toEqual([]);
    expect(subagentStore.state.endedTotal).toBe(0);
    expect(subagentStore.allRuns()).toEqual([]);
    expect(subagentStore.findRun('x')).toBeUndefined();
  });

  it('切线程会清空上一条线程的 runs/事件/已开页签；同线程不清', () => {
    subagentStore.setThread('t1');
    subagentStore.applyDirectory(directory({ running: [run({ runId: 'a' })] }));
    subagentStore.openChildTab('a');
    subagentStore.openChildTab('b');
    subagentStore.setThread('t1');
    expect(subagentStore.state.running.map((r) => r.runId)).toEqual(['a']);
    subagentStore.setThread('t2');
    expect(subagentStore.state.running).toEqual([]);
    expect(subagentStore.state.openedRunIds).toEqual([]);
    expect(subagentStore.findRun('a')).toBeUndefined();
  });

  it('目录分页：首页 20 条 + hasMoreEnded，追加第二页合并更新、endedTotal 正确', () => {
    subagentStore.setThread('t1');
    const page1 = Array.from({ length: 20 }, (_, i) => run({ runId: `e${i}`, status: 'completed', endedAt: 1000 - i }));
    subagentStore.applyDirectory(directory({ ended: page1, endedTotal: 23, hasMoreEnded: true, page: 1, pageSize: 20 }));
    expect(subagentStore.state.ended).toHaveLength(20);
    expect(subagentStore.state.hasMoreEnded).toBe(true);
    expect(subagentStore.state.pageSize).toBe(20);

    const page2 = Array.from({ length: 3 }, (_, i) => run({ runId: `e${20 + i}`, status: 'failed', endedAt: 500 - i }));
    subagentStore.applyDirectory(directory({ ended: page2, endedTotal: 23, hasMoreEnded: false, page: 2, pageSize: 20 }), {
      appendEnded: true
    });
    expect(subagentStore.state.ended).toHaveLength(23);
    expect(subagentStore.state.hasMoreEnded).toBe(false);
    expect(subagentStore.state.endedTotal).toBe(23);
    expect(subagentStore.state.ended.map((r) => r.runId)).toContain('e22');
  });

  it('轮询更新：running 列表刷新时移除已结束项，已结束项进入 ended 并更新状态', () => {
    subagentStore.setThread('t1');
    subagentStore.applyDirectory(directory({ running: [run({ runId: 'a', status: 'running' })], ended: [], endedTotal: 0 }));
    expect(subagentStore.state.running.map((r) => r.runId)).toEqual(['a']);

    subagentStore.applyDirectory(
      directory({
        running: [],
        ended: [run({ runId: 'a', status: 'completed', resultSummary: '做完了', elapsedMs: 12_000 })],
        endedTotal: 1
      })
    );
    expect(subagentStore.state.running).toEqual([]);
    expect(subagentStore.state.ended[0]).toMatchObject({ runId: 'a', status: 'completed', resultSummary: '做完了' });
  });

  it('失效/已删除 run 的打开页签自动剪枝', () => {
    subagentStore.setThread('t1');
    subagentStore.applyDirectory(
      directory({
        running: [run({ runId: 'a' })],
        ended: [run({ runId: 'b', status: 'completed', endedAt: 2 })],
        endedTotal: 1
      })
    );
    subagentStore.openChildTab('a');
    subagentStore.openChildTab('b');
    siderTabs.showChild('b');
    expect(subagentStore.state.openedRunIds).toEqual(['a', 'b']);
    // 新目录里 b 不存在了（被删除/清理）：页签自动剪枝
    subagentStore.applyDirectory(directory({ running: [run({ runId: 'a' })], ended: [], endedTotal: 0 }));
    expect(subagentStore.state.openedRunIds).toEqual(['a']);
  });

  it('事件按 afterSeq 增量合并且记录游标/done；失败静默保留旧事件', () => {
    subagentStore.setThread('t1');
    subagentStore.applyEvents('a', {
      events: [event(1, 'text', { delta: 'a' }), event(2, 'text', { delta: 'b' })],
      nextSeq: 3,
      status: 'running',
      done: false
    });
    expect(subagentStore.eventsOf('a').map((e) => e.seq)).toEqual([1, 2]);
    expect(subagentStore.state.eventsLastSeqByRun.a).toBe(2);
    expect(subagentStore.state.eventsDoneByRun.a).toBe(false);

    subagentStore.applyEvents('a', { events: [event(3, 'done', {})], nextSeq: 4, status: 'completed', done: true });
    expect(subagentStore.eventsOf('a').map((e) => e.seq)).toEqual([1, 2, 3]);
    expect(subagentStore.state.eventsLastSeqByRun.a).toBe(3);
    expect(subagentStore.state.eventsDoneByRun.a).toBe(true);

    subagentStore.applyEventsError('a', '网络挂了');
    expect(subagentStore.eventsOf('a').map((e) => e.seq)).toEqual([1, 2, 3]);
    expect(subagentStore.state.eventsStatusByRun.a).toBe('error');
    expect(subagentStore.state.eventsErrorByRun.a).toBe('网络挂了');
  });

  it('markEventsPending 只把 done=true 的 run 标回待拉，不改变未完成/未知 run', () => {
    subagentStore.setThread('t1');
    subagentStore.applyEvents('a', { events: [event(1, 'text', { delta: 'a' })], done: true });
    subagentStore.applyEvents('b', { events: [event(1, 'text', { delta: 'b' })], done: false });
    subagentStore.markEventsPending('a');
    subagentStore.markEventsPending('b');
    subagentStore.markEventsPending('missing');
    expect(subagentStore.state.eventsDoneByRun.a).toBe(false);
    expect(subagentStore.state.eventsDoneByRun.b).toBe(false);
    expect(subagentStore.state.eventsDoneByRun.missing).toBeUndefined();
  });

  it('setLoading(true) 清掉旧 loadError、不动已有列表（已有列表时点重试，再失败旧列表要能回来）；setLoading(false) 不动错误', () => {
    subagentStore.setThread('t1');
    subagentStore.applyDirectory(
      directory({
        running: [run({ runId: 'live' })],
        ended: [run({ runId: 'done', status: 'completed', endedAt: 2_000 })]
      })
    );
    subagentStore.setLoadError('上一次失败');
    expect(subagentStore.state.loadError).toBe('上一次失败');
    subagentStore.setLoading(true);
    expect(subagentStore.state.loading).toBe(true);
    expect(subagentStore.state.loadError).toBe('');
    expect(subagentStore.state.running.map((r) => r.runId)).toEqual(['live']);
    expect(subagentStore.state.ended.map((r) => r.runId)).toEqual(['done']);
    subagentStore.setLoadError('又失败');
    subagentStore.setLoading(false);
    expect(subagentStore.state.loading).toBe(false);
    expect(subagentStore.state.loadError).toBe('又失败');
    expect(subagentStore.state.running.map((r) => r.runId)).toEqual(['live']);
    expect(subagentStore.state.ended.map((r) => r.runId)).toEqual(['done']);
  });

  it('applyDirectory 传 pendingDetailIds 时保留刚打开但详情未回的页签；不传时按目录结果剪枝', () => {
    subagentStore.setThread('t1');
    subagentStore.applyDirectory(directory({ running: [run({ runId: 'live' })] }));
    subagentStore.openChildTab('old');
    subagentStore.applyDirectory(directory({ running: [run({ runId: 'live' })] }), { pendingDetailIds: ['old'] });
    expect(subagentStore.state.openedRunIds).toEqual(['old']);
    subagentStore.applyDirectory(directory({ running: [run({ runId: 'live' })] }));
    expect(subagentStore.state.openedRunIds).toEqual([]);
  });
});

describe('侧栏页签模型 siderTabs', () => {
  beforeEach(() => {
    subagentStore.reset();
    siderTabs.reset();
  });

  it('页签顺序：文件、审查、子智能体目录、每个打开子体一个页签（同一 run 只开一个）', () => {
    expect(buildSideTabs([], { showDirectory: true }).map((t) => t.label)).toEqual(['文件', '审查', '子智能体目录']);
    expect(buildSideTabs([], { showDirectory: false }).map((t) => t.label)).toEqual(['文件', '审查']);
    siderTabs.openChild('r1', { label: '查数' });
    siderTabs.openChild('r1', { label: '查数' });
    siderTabs.openChild('r2', { label: '读文档' });
    expect(siderTabs.state.active).toBe('child:r2');
    const tabs = buildSideTabs(subagentStore.state.openedRunIds, {
      showDirectory: true,
      labels: { r1: '查数', r2: '读文档' }
    });
    expect(tabs.map((t) => t.key)).toEqual(['files', 'review', 'directory', 'child:r1', 'child:r2']);
    expect(tabs.filter((t) => t.closable).map((t) => t.runId)).toEqual(['r1', 'r2']);
    expect(tabs.find((t) => t.kind === 'child')?.label).toBe('查数');
    expect(buildSideTabs(['r9'], { showDirectory: true, labels: {} }).find((t) => t.key === 'child:r9')?.label).toBe('子智能体');
  });

  it('关闭子体页签：激活态回落到前一个相邻页签，没有则回文件；不做最近关闭', () => {
    siderTabs.openChild('r1', { label: 'A' });
    siderTabs.openChild('r2', { label: 'B' });
    siderTabs.openChild('r3', { label: 'C' });
    expect(nextActiveAfterClose('child:r3', 'r3', ['r1', 'r2', 'r3'])).toBe('child:r2');
    siderTabs.closeChild('r3');
    expect(siderTabs.state.active).toBe('child:r2');
    expect(subagentStore.state.openedRunIds).toEqual(['r1', 'r2']);
    siderTabs.closeChild('r2');
    siderTabs.closeChild('r1');
    expect(siderTabs.state.active).toBe('files');
    expect(subagentStore.state.openedRunIds).toEqual([]);
    // 关闭后不保留「最近关闭」，目录只列当前打开的
    expect(buildSideTabs(subagentStore.state.openedRunIds, { showDirectory: true }).map((t) => t.key)).toEqual([
      'files',
      'review',
      'directory'
    ]);
  });

  it('关闭非激活子体页签不改变当前激活页签', () => {
    siderTabs.openChild('r1');
    siderTabs.openChild('r2');
    siderTabs.closeChild('r1');
    expect(siderTabs.state.active).toBe('child:r2');
  });

  it('目录页签隐藏（<768px）时当前激活的目录页签回落到文件', () => {
    siderTabs.show('directory');
    expect(replaceActiveIfHidden('directory', false)).toBe('files');
    expect(replaceActiveIfHidden('review', false)).toBe('review');
    expect(replaceActiveIfHidden('directory', true)).toBe('directory');
    expect(replaceActiveIfHidden('child:r1', false)).toBe('child:r1');
  });

  it('先看文件 / 计划页签再开子会话：关掉子会话页签回落到该文件 / 计划页签', () => {
    siderTabs.openFile('a.md');
    siderTabs.openChild('r1', { label: 'A' });
    expect(siderTabs.state.active).toBe('child:r1');
    siderTabs.closeChild('r1');
    expect(siderTabs.state.active).toBe('file:a.md');

    siderTabs.openPlan('p1', { label: '旧计划' });
    siderTabs.openChild('r2', { label: 'B' });
    siderTabs.closeChild('r2');
    expect(siderTabs.state.active).toBe('plan:p1');
  });
});
