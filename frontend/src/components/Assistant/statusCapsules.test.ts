// @vitest-environment jsdom
import { describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import StatusCapsuleRow from './StatusCapsuleRow.vue';
import { buildStatusCapsules } from './statusCapsules';
import type { AssistantTodoItem } from '@/api/smartdock/assistant';
import type { AssistantTurn } from './useAssistant';
import type { RunVo } from './subagent/subagentTypes';

function subRun(over: Partial<RunVo> = {}): RunVo {
  return {
    runId: 'r1',
    defId: 1,
    slug: 'general-purpose',
    name: '查数',
    color: 'blue',
    parentThreadId: 't1',
    parentRunId: 'p1',
    status: 'running',
    taskText: '查一下本周新增',
    latestAction: '正在查数',
    resultSummary: null,
    errorMessage: null,
    todoItems: [],
    editedFiles: [],
    startedAt: 1_000,
    endedAt: null,
    elapsedMs: 0,
    ...over
  } as RunVo;
}

function turn(over: Partial<AssistantTurn> = {}): AssistantTurn {
  return {
    id: 't1',
    question: '查一下本周未提交名单',
    phase: 'done',
    thinkText: '',
    thinkDone: true,
    thinkActive: false,
    thinkDurMs: 0,
    thinkSegs: [],
    steps: [],
    bufText: '',
    shownLen: 0,
    streamDone: true,
    answerHtml: '',
    errorMsg: '',
    errorCode: '',
    costYuan: null,
    tokens: null,
    memInjected: null,
    memUpdated: [],
    stamp: '',
    startedAt: 0,
    durMs: 0,
    toolCalls: 0,
    hitl: null,
    plan: { steps: [] },
    ...over
  } as AssistantTurn;
}

const todo = (content: string, status: AssistantTodoItem['status']): AssistantTodoItem => ({
  content,
  status,
  priority: 'medium'
});

describe('状态胶囊行：数据派生', () => {
  it('全空时整行不出现（不画 0、不制造假目标）', () => {
    expect(buildStatusCapsules({ turns: [], todoItems: [], sending: false, subagentRuns: [] })).toEqual([]);
  });

  it('有真实数据时按固定顺序出现：待办 → 待你确认 → 活跃（不生成目标胶囊）', () => {
    const items = buildStatusCapsules({
      turns: [
        turn({
          phase: 'acting',
          hitl: { interruptId: 'i1', pendingIds: ['i1'], toolName: 'act_remind', reason: '要给 3 人发催办', cardState: 'pending' }
        } as never)
      ],
      todoItems: [todo('查名单', 'completed'), todo('发催办', 'in_progress'), todo('汇总', 'pending')],
      sending: true,
      subagentRuns: []
    });
    expect(items.map((i) => i.id)).toEqual(['todo', 'hitl', 'activity']);
    expect(items[0]).toMatchObject({ label: '待办', summary: '1/3' });
    expect(items[0].hint).toContain('发催办');
    expect(items[0].details.map((d) => d.label)).toEqual(['已完成', '处理中', '待处理']);
    expect(items[0].details.map((d) => d.state)).toEqual(['done', 'active', 'pending']);
    expect(items[1]).toMatchObject({ label: '待你确认', summary: '1 项', tone: 'warn' });
    expect(items[1].details[0]).toMatchObject({ label: 'act_remind', text: '要给 3 人发催办' });
    expect(items[2]).toMatchObject({ label: '活跃中', summary: '1 项' });
  });

  it('真实写文件时插入「文件变更」胶囊（按路径去重，不编造增删数字）', () => {
    const fileStep = (path: string, version: number) => ({
      id: `s-${path}-${version}`,
      name: 'write_file',
      verb: '写文件',
      argsText: '',
      brief: '',
      resultFull: JSON.stringify({ ok: true, path, version, bytes: 10, lines: 2 }),
      status: 'ok',
      startedAt: 0,
      durMs: 0
    });
    const items = buildStatusCapsules({
      turns: [
        turn({
          steps: [
            fileStep('docs/a.md', 1),
            fileStep('docs/a.md', 2),
            fileStep('docs/b.ts', 2)
          ] as never
        })
      ],
      todoItems: [],
      sending: false,
      subagentRuns: []
    });
    const files = items.find((i) => i.id === 'files')!;
    expect(files).toMatchObject({ label: '文件变更', summary: '2 个' });
    expect(files.details.map((d) => d.text)).toEqual(['docs/a.md', 'docs/b.ts']);
    expect(files.details[0]).toMatchObject({ label: '新建 · 第 2 版', path: 'docs/a.md', version: 2 });
    expect(files.details[1]).toMatchObject({ label: '修改 · 第 2 版', path: 'docs/b.ts', version: 2 });
    expect(JSON.stringify(files)).not.toMatch(/\+\d+|−\d+/);
  });

  it('待办全部完成时用成功色；仍保留待办胶囊到清单被替换', () => {
    const items = buildStatusCapsules({
      turns: [turn()],
      todoItems: [todo('查名单', 'completed'), todo('汇总', 'completed')],
      sending: false,
      subagentRuns: []
    });
    const td = items.find((i) => i.id === 'todo')!;
    expect(td).toMatchObject({ summary: '2/2', tone: 'ok' });
    expect(td.hint).toBe('清单已全部完成');
    expect(items.map((i) => i.id)).toEqual(['todo']);
  });

  it('反问卡与 HITL 合并计入待你确认', () => {
    const items = buildStatusCapsules({
      turns: [
        turn({
          hitl: { interruptId: 'i1', pendingIds: ['i1'], toolName: 'act_audit', cardState: 'pending' }
        } as never)
      ],
      todoItems: [],
      sending: false,
      askPending: true,
      subagentRuns: []
    });
    const hitl = items.find((i) => i.id === 'hitl')!;
    expect(hitl.summary).toBe('2 项');
    expect(hitl.details.map((d) => d.label)).toEqual(['act_audit', '追问']);
  });

  it('活跃胶囊带出正在运行的工具名', () => {
    const items = buildStatusCapsules({
      turns: [
        turn({
          phase: 'acting',
          steps: [
            { id: 's1', name: 'query', verb: '查询', argsText: '', brief: '查询本周提交', resultFull: '', status: 'run', startedAt: 0, durMs: 0 }
          ]
        } as never)
      ],
      todoItems: [],
      sending: true,
      subagentRuns: []
    });
    const act = items.find((i) => i.id === 'activity')!;
    expect(act.summary).toBe('1 项');
    expect(act.details[0].text).toContain('正在调用工具');
    expect(act.details[0].text).toContain('查询本周提交');
  });

  it('空闲且无待办/待确认时不显示任何胶囊', () => {
    const items = buildStatusCapsules({ turns: [turn()], todoItems: [], sending: false, subagentRuns: [] });
    expect(items).toEqual([]);
  });

  it('当前没有目标模式：即使有提问与运行中轮次，也不生成目标胶囊', () => {
    const items = buildStatusCapsules({
      turns: [turn({ question: '查一下本周未提交名单', phase: 'acting' })],
      todoItems: [],
      sending: true,
      subagentRuns: []
    });
    expect(items.map((i) => i.id)).toEqual(['activity']);
  });
});

describe('状态胶囊行：子智能体（活跃中 / 子智能体 / 目录入口）', () => {
  it('父回合不活跃但存在运行中子体：仍生成「活跃中」胶囊，details 带子体与可打开/可停止信息', () => {
    const items = buildStatusCapsules({
      turns: [turn()],
      todoItems: [],
      sending: false,
      subagentRuns: [subRun({ runId: 'r1', status: 'running', startedAt: Date.now() - 4000 })]
    });
    expect(items.map((i) => i.id)).toEqual(['activity']);
    const act = items[0];
    expect(act).toMatchObject({ label: '活跃中', summary: '1 项', directoryCount: 1 });
    expect(act.details).toHaveLength(1);
    expect(act.details[0]).toMatchObject({
      key: 'sub-r1',
      label: '查数',
      text: '正在查数',
      state: 'active',
      action: 'open',
      runId: 'r1',
      canStop: true
    });
    expect(act.details[0].elapsedMs).toBeGreaterThanOrEqual(3000);
  });

  it('父回合活跃 + 子体运行中/已阻塞：活跃项数 = 父占位 + 子体总数，保留父详情并追加子体', () => {
    const items = buildStatusCapsules({
      turns: [],
      todoItems: [],
      sending: true,
      subagentRuns: [
        subRun({ runId: 'r1', name: '读文档', status: 'running' }),
        subRun({ runId: 'r2', name: '联网查', status: 'blocked', latestAction: '' , taskText: '找资料' })
      ]
    });
    const act = items.find((i) => i.id === 'activity')!;
    expect(act).toMatchObject({ label: '活跃中', summary: '3 项', directoryCount: 2 });
    expect(act.details.map((d) => d.key)).toEqual(['activity-running', 'sub-r1', 'sub-r2']);
    expect(act.details[1]).toMatchObject({ label: '读文档', action: 'open', canStop: true });
    expect(act.details[2]).toMatchObject({ label: '联网查', text: '找资料', canStop: true });
  });

  it('全部结束但存在子体：生成「子智能体」胶囊，已结束项可打开，仍能到达目录', () => {
    const items = buildStatusCapsules({
      turns: [turn()],
      todoItems: [],
      sending: false,
      subagentRuns: [
        subRun({ runId: 'e1', name: '查数', status: 'completed', resultSummary: '新增 12', elapsedMs: 12000, endedAt: 13000 }),
        subRun({ runId: 'e2', name: '写文档', status: 'failed', errorMessage: '超时', elapsedMs: 5000, endedAt: 6000 })
      ]
    });
    expect(items.map((i) => i.id)).toEqual(['subagents']);
    const sub = items[0];
    expect(sub).toMatchObject({ label: '子智能体', summary: '2 个', directoryCount: 2 });
    expect(sub.details.map((d) => d.key)).toEqual(['sub-e1', 'sub-e2']);
    expect(sub.details[0]).toMatchObject({ label: '查数', text: '新增 12', action: 'open', runId: 'e1', elapsedMs: 12000, state: 'done' });
    expect(sub.details[1]).toMatchObject({ label: '写文档', text: '超时', action: 'open', runId: 'e2', state: 'pending' });
    expect(sub.details.every((d) => !d.canStop)).toBe(true);
  });

  it('没有子体时不生成零值胶囊，也不影响原空态', () => {
    expect(buildStatusCapsules({ turns: [], todoItems: [], sending: false, subagentRuns: [] })).toEqual([]);
    expect(buildStatusCapsules({ turns: [turn()], todoItems: [], sending: false, subagentRuns: [] })).toEqual([]);
  });

  it('父回合活跃 + 子体已全部结束：不生成子智能体胶囊，但活跃中胶囊仍带目录入口与总数', () => {
    const items = buildStatusCapsules({
      turns: [],
      todoItems: [],
      sending: true,
      subagentRuns: [subRun({ runId: 'e1', status: 'completed', endedAt: 2000, elapsedMs: 1000 })]
    });
    expect(items.map((i) => i.id)).toEqual(['activity']);
    expect(items[0]).toMatchObject({ label: '活跃中', summary: '1 项', directoryCount: 1 });
  });
});

async function flush() {
  await nextTick();
  await Promise.resolve();
  await nextTick();
}

async function mount(items: ReturnType<typeof buildStatusCapsules>) {
  const host = document.createElement('div');
  document.body.appendChild(host);
  const app = createApp({ render: () => h(StatusCapsuleRow, { items }) });
  app.mount(host);
  await flush();
  return { host, app };
}

async function mountWithEmits(items: ReturnType<typeof buildStatusCapsules>) {
  const host = document.createElement('div');
  document.body.appendChild(host);
  const emitted: Record<string, unknown[][]> = {};
  const app = createApp({
    render: () =>
      h(StatusCapsuleRow, {
        items,
        onOpenSubagent: (runId: string) => (emitted['open-subagent'] ??= []).push([runId]),
        onStopSubagent: (runId: string) => (emitted['stop-subagent'] ??= []).push([runId]),
        onOpenDirectory: () => (emitted['open-directory'] ??= []).push([])
      })
  });
  app.mount(host);
  await flush();
  return { host, app, emitted };
}

describe('状态胶囊行：交互', () => {
  it('点击胶囊向上展开详情；同一时间只开一个；Escape 关闭', async () => {
    const items = buildStatusCapsules({
      turns: [
        turn({
          phase: 'acting',
          hitl: { interruptId: 'i1', pendingIds: ['i1'], toolName: 'act_remind', reason: '请确认', cardState: 'pending' }
        } as never)
      ],
      todoItems: [todo('查名单', 'in_progress')],
      sending: true,
      subagentRuns: []
    });
    const { host, app } = await mount(items);
    try {
      const caps = host.querySelectorAll<HTMLButtonElement>('.cap');
      expect(caps.length).toBe(3);
      expect(host.querySelector('.cap-pop')).toBeNull();

      caps[0].click();
      await flush();
      expect(caps[0].getAttribute('aria-expanded')).toBe('true');
      expect(host.querySelector('.cap-pop')?.textContent).toContain('查名单');
      expect(host.querySelectorAll('.cap-pop').length).toBe(1);

      caps[1].click();
      await flush();
      expect(caps[0].getAttribute('aria-expanded')).toBe('false');
      expect(caps[1].getAttribute('aria-expanded')).toBe('true');
      expect(host.querySelectorAll('.cap-pop').length).toBe(1);
      expect(host.querySelector('.cap-pop')?.textContent).toContain('act_remind');

      document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
      await flush();
      expect(host.querySelector('.cap-pop')).toBeNull();
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('点外部关闭浮层', async () => {
    const items = buildStatusCapsules({
      turns: [turn()],
      todoItems: [todo('查名单', 'in_progress')],
      sending: false,
      subagentRuns: []
    });
    const { host, app } = await mount(items);
    try {
      host.querySelector<HTMLButtonElement>('.cap')!.click();
      await flush();
      expect(host.querySelector('.cap-pop')).not.toBeNull();
      document.body.dispatchEvent(new Event('pointerdown', { bubbles: true }));
      await flush();
      expect(host.querySelector('.cap-pop')).toBeNull();
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('子体明细可点击打开、行尾停止按钮发 stop-subagent、底部目录按钮发 open-directory', async () => {
    const items = buildStatusCapsules({
      turns: [turn()],
      todoItems: [],
      sending: false,
      subagentRuns: [
        subRun({ runId: 'r1', name: '读文档', latestAction: '正在读模板' }),
        subRun({ runId: 'r2', name: '联网查', status: 'completed', endedAt: 2000, elapsedMs: 1000 })
      ]
    });
    const { host, app, emitted } = await mountWithEmits(items);
    try {
      const cap = host.querySelector<HTMLButtonElement>('.cap')!;
      cap.click();
      await flush();
      expect(cap.getAttribute('aria-expanded')).toBe('true');
      const openBtns = Array.from(host.querySelectorAll<HTMLButtonElement>('.cap-li-main.is-clickable'));
      expect(openBtns.length).toBe(1);
      expect(openBtns[0].getAttribute('aria-label')).toContain('读文档');
      openBtns[0].click();
      await flush();
      expect(emitted['open-subagent']).toEqual([['r1']]);

      const stop = host.querySelector<HTMLButtonElement>('.cap-stop')!;
      expect(stop).toBeTruthy();
      expect(stop.getAttribute('aria-label')).toContain('读文档');
      stop.click();
      await flush();
      expect(emitted['stop-subagent']).toEqual([['r1']]);
      expect(host.querySelector('.cap-pop'), '点停止不关浮层').not.toBeNull();

      const foot = host.querySelector<HTMLButtonElement>('.cap-foot')!;
      expect(foot.textContent).toContain('子智能体目录 · 2 ›');
      // 手机档（<768px）该入口用 CSS 隐藏；类名守卫防样式失效（P2-02）
      expect(foot.classList.contains('cap-foot-dir')).toBe(true);
      foot.click();
      await flush();
      expect(emitted['open-directory']).toHaveLength(1);
      expect(host.querySelector('.cap-pop')).toBeNull();
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('子智能体胶囊（已结束）的明细也可点击打开、没有停止按钮', async () => {
    const items = buildStatusCapsules({
      turns: [turn()],
      todoItems: [],
      sending: false,
      subagentRuns: [subRun({ runId: 'e1', name: '查数', status: 'completed', resultSummary: '做完啦', endedAt: 2000, elapsedMs: 1000 })]
    });
    const { host, app, emitted } = await mountWithEmits(items);
    try {
      host.querySelector<HTMLButtonElement>('.cap')!.click();
      await flush();
      expect(host.querySelector('.cap-stop')).toBeNull();
      host.querySelector<HTMLButtonElement>('.cap-li-main.is-clickable')!.click();
      await flush();
      expect(emitted['open-subagent']).toEqual([['e1']]);
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('运行中子体耗时用独立秒级时钟刷新，不依赖父 sending', async () => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-12-19T00:00:00Z'));
    const base = Date.now();
    const items = buildStatusCapsules({
      turns: [turn()],
      todoItems: [],
      sending: false,
      subagentRuns: [subRun({ runId: 'r1', status: 'running', startedAt: base - 42_000 })]
    });
    const { host, app } = await mountWithEmits(items);
    try {
      host.querySelector<HTMLButtonElement>('.cap')!.click();
      await flush();
      expect(host.querySelector('.cap-elapsed')?.textContent).toContain('42 秒');
      await vi.advanceTimersByTimeAsync(1000);
      await flush();
      expect(host.querySelector('.cap-elapsed')?.textContent).toContain('43 秒');
    } finally {
      app.unmount();
      host.remove();
      vi.useRealTimers();
    }
  });
});
