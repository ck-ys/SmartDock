// @vitest-environment jsdom
/**
 * 子智能体目录页签（WP-E）：
 * - 正在运行（running/waiting/blocked）与已结束（completed/failed/cancelled/lost）分组；
 * - 7 态中文文案 + 状态点；点击行 emit open-run；
 * - 已结束每页 20，底部「再显示 20 个」追加并 emit load-more；
 * - 加载 / 失败（可重试）/ 空态；只读无输入框 / 无停止 / 无确认。
 */
import { afterEach, describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { createApp, h, nextTick, reactive } from 'vue';
import SubagentDirectoryPane from './SubagentDirectoryPane.vue';
import { siderTabs } from './siderTabs';
import type { RunVo } from './subagentTypes';

function subRun(runId: string, over: Partial<RunVo> = {}): RunVo {
  return {
    runId,
    defId: 1,
    slug: 'general-purpose',
    name: `子体-${runId}`,
    color: 'green',
    parentThreadId: 't1',
    parentRunId: 'p1',
    status: 'running',
    taskText: `任务-${runId}`,
    latestAction: '',
    resultSummary: null,
    errorMessage: null,
    todoItems: [],
    editedFiles: [],
    startedAt: Date.now() - 4_000,
    endedAt: null,
    elapsedMs: 0,
    updatedAt: 1_000,
    ...over
  };
}

async function flush() {
  await nextTick();
  await Promise.resolve();
  await nextTick();
}

async function mount(props: Record<string, unknown>) {
  const host = document.createElement('div');
  document.body.appendChild(host);
  const emitted: Record<string, unknown[][]> = {};
  const app = createApp({
    render: () =>
      h(SubagentDirectoryPane, {
        ...props,
        onOpenRun: (id: string) => (emitted['open-run'] ??= []).push([id]),
        onRetry: () => (emitted.retry ??= []).push([]),
        // load-more 带一个「请求结束」回调：宿主在请求成功 / 失败 / 被忽略时调用它放开按钮
        onLoadMore: (done: () => void) => (emitted['load-more'] ??= []).push([done])
      })
  });
  app.mount(host);
  await flush();
  return { host, app, emitted };
}
/** 每次 load-more 都必须带一个函数回调（没有回调 = 宿主没法告诉面板请求结束了） */
const moreCalls = (emitted: Record<string, unknown[][]>) => (emitted['load-more'] ?? []).map((args) => typeof args[0]);

afterEach(() => {
  siderTabs.setTeamFilter(null);
  document.body.innerHTML = '';
});

describe('SubagentDirectoryPane：空态 / 加载 / 失败', () => {
  it('空态给出说明，不画零值也不制造假数据', async () => {
    const { host, app } = await mount({ running: [], ended: [], endedTotal: 0 });
    try {
      const empty = host.querySelector('.sd-empty')!;
      expect(empty.getAttribute('data-state')).toBe('empty');
      expect(empty.textContent).toContain('还没有子智能体');
      expect(host.querySelectorAll('.sd-row')).toHaveLength(0);
      expect(host.querySelector('.sd-sec')).toBeNull();
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('首次加载显示加载中，不误显示空态', async () => {
    const { host, app } = await mount({ running: [], ended: [], loading: true });
    try {
      const st = host.querySelector('.sd-state')!;
      expect(st.getAttribute('data-state')).toBe('loading');
      expect(st.textContent).toContain('正在加载子智能体目录');
      expect(host.querySelector('.sd-empty')).toBeNull();
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('错误条与加载态不同屏：error 存在时即使 loading=true 也不渲染加载态', async () => {
    const { host, app } = await mount({ running: [], ended: [], loading: true, error: '网关超时' });
    try {
      expect(host.querySelector('.sd-error')).not.toBeNull();
      expect(host.querySelector('.sd-state[data-state="loading"]')).toBeNull();
      expect(host.querySelector('.sd-empty')).toBeNull();
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('加载失败显示「无法加载子智能体目录」+ 重试按钮，点击 emit retry', async () => {
    const { host, app, emitted } = await mount({ running: [], ended: [], error: '网关超时' });
    try {
      const err = host.querySelector('.sd-error')!;
      expect(err.getAttribute('role')).toBe('alert');
      expect(err.textContent).toContain('无法加载子智能体目录');
      expect(host.querySelector('.sd-empty')).toBeNull();
      const retry = host.querySelector<HTMLButtonElement>('.sd-retry')!;
      expect(retry.textContent).toBe('重试');
      retry.click();
      await flush();
      expect(emitted.retry).toEqual([[]]);
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('目录里已有列表时读失败、宿主进入重试中（清掉错误条并置为加载中）：请求在飞期间显示「加载中」、不画旧列表和错误条；再失败错误条和旧列表一起回来，成功只剩列表（终版补审回修：原先只清错误条、没有任何加载提示）', async () => {
    const props = reactive<Record<string, unknown>>({ running: [subRun('r1')], ended: [subRun('r2', { status: 'completed', endedAt: Date.now() })], endedTotal: 1 });
    const { host, app } = await mount(props);
    try {
      // 读失败：错误条压在旧列表上方，旧数据保留（宿主不清行）
      props.error = '网关超时';
      await flush();
      expect(host.querySelectorAll('.sd-row')).toHaveLength(2);
      expect(host.querySelector('.sd-error')).not.toBeNull();
      // 宿主收到重试后先清掉错误条、置为加载中，请求还没回来——旧列表不能原样占着屏让人以为按钮没生效
      props.error = '';
      props.loading = true;
      await flush();
      expect(host.querySelector('.sd-state[data-state="loading"]')?.textContent).toContain('正在加载子智能体目录');
      expect(host.querySelectorAll('.sd-row')).toHaveLength(0);
      expect(host.querySelector('.sd-error')).toBeNull();
      // 这次又失败：错误条回来，旧列表也回来，加载块收起
      props.loading = false;
      props.error = '网关超时';
      await flush();
      expect(host.querySelectorAll('.sd-row')).toHaveLength(2);
      expect(host.querySelector('.sd-error')).not.toBeNull();
      expect(host.querySelector('.sd-state[data-state="loading"]')).toBeNull();
      // 再点一次、这次成功：只剩列表
      props.error = '';
      props.loading = true;
      await flush();
      props.loading = false;
      await flush();
      expect(host.querySelectorAll('.sd-row')).toHaveLength(2);
      expect(host.querySelector('.sd-error')).toBeNull();
      expect(host.querySelector('.sd-state')).toBeNull();
    } finally {
      app.unmount();
      host.remove();
    }
  });
});

describe('SubagentDirectoryPane：分组 / 7 态 / 点击打开', () => {
  const running = [
    subRun('r-run', { status: 'running', name: '查数', latestAction: '正在查数' }),
    subRun('r-wait', { status: 'waiting', name: '等模型', latestAction: '' }),
    subRun('r-block', { status: 'blocked', name: '待确认', latestAction: '' })
  ];
  const ended = [
    subRun('e-done', {
      status: 'completed',
      name: '写文档',
      resultSummary: '写完 3 节',
      startedAt: 1_000,
      endedAt: 13_000,
      elapsedMs: 12_000
    }),
    subRun('e-fail', {
      status: 'failed',
      name: '跑测试',
      errorMessage: '超时',
      startedAt: 1_000,
      endedAt: 6_000,
      elapsedMs: 5_000
    }),
    subRun('e-cancel', {
      status: 'cancelled',
      name: '联网查',
      latestAction: '已停止',
      startedAt: 1_000,
      endedAt: 4_000,
      elapsedMs: 3_000
    }),
    subRun('e-lost', {
      status: 'lost',
      name: '旧任务',
      startedAt: 1_000,
      endedAt: 3_000,
      elapsedMs: 2_000
    })
  ];

  it('分「正在运行」「已结束」两组，7 态中文文案、状态点、任务摘要与 latestAction 都正确', async () => {
    const { host, app } = await mount({ running, ended, endedTotal: 4 });
    try {
      const headers = Array.from(host.querySelectorAll('.sd-sec-hd')).map((h) => h.textContent?.replace(/\s+/g, ' ').trim());
      expect(headers).toEqual(['正在运行 · 3', '已结束 · 4']);

      const rowOf = (id: string) => host.querySelector(`.sd-row[data-run-id="${id}"]`)!;
      const statusOf = (id: string) => rowOf(id).querySelector('.sd-status')?.textContent?.replace(/\s+/g, ' ').trim();
      expect(statusOf('r-run')).toBe('运行中');
      expect(statusOf('r-wait')).toBe('等待中');
      expect(statusOf('r-block')).toBe('已阻塞');
      expect(statusOf('e-done')).toBe('已完成');
      expect(statusOf('e-fail')).toBe('失败');
      expect(statusOf('e-cancel')).toBe('已取消');
      expect(statusOf('e-lost')).toBe('已丢失');

      expect(rowOf('r-run').querySelector('.sd-dot')?.classList.contains('is-run')).toBe(true);
      expect(rowOf('r-wait').querySelector('.sd-dot')?.classList.contains('is-wait')).toBe(true);
      expect(rowOf('r-block').querySelector('.sd-dot')?.classList.contains('is-wait')).toBe(true);
      expect(rowOf('e-done').querySelector('.sd-dot')?.classList.contains('is-done')).toBe(true);
      expect(rowOf('e-fail').querySelector('.sd-dot')?.classList.contains('is-fail')).toBe(true);
      expect(rowOf('e-cancel').querySelector('.sd-dot')?.classList.contains('is-off')).toBe(true);
      expect(rowOf('e-lost').querySelector('.sd-dot')?.classList.contains('is-off')).toBe(true);

      expect(rowOf('r-run').querySelector('.sd-action')?.textContent).toBe('正在查数');
      expect(rowOf('r-run').querySelector('.sd-task')?.textContent).toBe('任务-r-run');
      expect(rowOf('e-done').querySelector('.sd-task')?.textContent).toBe('任务-e-done');
      expect(rowOf('e-done').querySelector('.sd-action')?.textContent).toBe('写完 3 节');
      expect(rowOf('e-done').querySelector('.sd-elapsed')?.textContent).toBe('12 秒');

      // 只读：无输入框、除整行按钮外没有任何操作/停止/确认按钮
      expect(host.querySelector('input, textarea, select, [contenteditable="true"]')).toBeNull();
      expect(host.querySelectorAll('button:not(.sd-row)')).toHaveLength(0);
      expect(Array.from(host.querySelectorAll('button')).every((b) => b.classList.contains('sd-row'))).toBe(true);
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('点击任意一行 emit open-run(runId)', async () => {
    const { host, app, emitted } = await mount({ running, ended, endedTotal: 4 });
    try {
      host.querySelector<HTMLButtonElement>('.sd-row[data-run-id="r-run"]')!.click();
      host.querySelector<HTMLButtonElement>('.sd-row[data-run-id="e-done"]')!.click();
      await flush();
      expect(emitted['open-run']).toEqual([['r-run'], ['e-done']]);
    } finally {
      app.unmount();
      host.remove();
    }
  });
});

describe('SubagentDirectoryPane：已结束分页 20 + 再显示 20 个', () => {
  function endedList(n: number): RunVo[] {
    return Array.from({ length: n }, (_, i) =>
      subRun(`e${i + 1}`, {
        status: i % 2 === 0 ? 'completed' : 'failed',
        name: `子体${i + 1}`,
        startedAt: 1_000 + i * 10,
        endedAt: 2_000 + i * 10,
        elapsedMs: 1_000
      })
    );
  }

  it('默认只显示前 20 条已结束；点「再显示 20 个」追加显示并 emit load-more', async () => {
    const ended = endedList(25);
    const { host, app, emitted } = await mount({ running: [], ended, endedTotal: 25 });
    try {
      expect(host.querySelectorAll('.sd-row')).toHaveLength(20);
      const more = host.querySelector<HTMLButtonElement>('.sd-more')!;
      expect(more.textContent).toBe('再显示 20 个');
      more.click();
      await flush();
      expect(host.querySelectorAll('.sd-row')).toHaveLength(25);
      expect(moreCalls(emitted)).toEqual(['function']);
      // 本地已显示完 25/25，且服务端没有更多 → 按钮消失
      expect(host.querySelector('.sd-more')).toBeNull();
    } finally {
      app.unmount();
      host.remove();
    }
  });

  // 两个条件各自单独为真都得保留按钮（审查回修：原先一次把两个条件都设真，实现里删掉任意一半都发现不了）
  it.each<[string, { endedTotal: number; hasMoreEnded: boolean }]>([
    ['只有服务端说还有更多（hasMoreEnded）', { endedTotal: 20, hasMoreEnded: true }],
    ['只有 endedTotal 大于已拉取条数', { endedTotal: 45, hasMoreEnded: false }]
  ])('已结束还有更多——%s：保留「再显示 20 个」按钮，点击继续 emit load-more', async (_case, over) => {
    const ended = endedList(20);
    const { host, app, emitted } = await mount({ running: [], ended, ...over });
    try {
      expect(host.querySelector('.sd-sec-hd')?.textContent?.replace(/\s+/g, ' ').trim()).toBe(`已结束 · ${over.endedTotal}`);
      const more = host.querySelector<HTMLButtonElement>('.sd-more')!;
      expect(more.textContent).toBe('再显示 20 个');
      more.click();
      await flush();
      expect(moreCalls(emitted)).toEqual(['function']);
      // 数据没变（宿主还没追加），按钮仍在
      expect(host.querySelector('.sd-more')).not.toBeNull();
      expect(host.querySelectorAll('.sd-row')).toHaveLength(20);
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('已结束不足 20 条且没有更多时不出「再显示」按钮', async () => {
    const { host, app } = await mount({ running: [], ended: endedList(3), endedTotal: 3 });
    try {
      expect(host.querySelectorAll('.sd-row')).toHaveLength(3);
      expect(host.querySelector('.sd-more')).toBeNull();
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('切换会话（ended 清空后重新加载）后展开条数复位，只显示 20 条', async () => {
    const props = reactive<Record<string, unknown>>({
      running: [],
      ended: endedList(25),
      endedTotal: 25,
      hasMoreEnded: false
    });
    const { host, app } = await mount(props);
    try {
      host.querySelector<HTMLButtonElement>('.sd-more')!.click();
      await flush();
      expect(host.querySelectorAll('.sd-row')).toHaveLength(25);

      props.ended = [];
      props.endedTotal = 0;
      props.loading = true;
      await flush();
      props.ended = endedList(45);
      props.endedTotal = 45;
      props.loading = false;
      await flush();
      expect(host.querySelectorAll('.sd-row')).toHaveLength(20);
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('切换专家团过滤后展开条数复位，只显示新列表的前 20 条', async () => {
    const teamA = Array.from({ length: 25 }, (_, i) =>
      subRun(`a${i + 1}`, {
        status: 'completed',
        name: `甲-${i + 1}`,
        teamRunId: 'team-a',
        startedAt: 1_000 + i,
        endedAt: 2_000 + i,
        elapsedMs: 1_000
      })
    );
    const teamB = Array.from({ length: 25 }, (_, i) =>
      subRun(`b${i + 1}`, {
        status: 'failed',
        name: `乙-${i + 1}`,
        teamRunId: 'team-b',
        startedAt: 1_000 + i,
        endedAt: 2_000 + i,
        elapsedMs: 1_000
      })
    );
    const { host, app } = await mount({ running: [], ended: [...teamA, ...teamB], endedTotal: 50 });
    try {
      host.querySelector<HTMLButtonElement>('.sd-more')!.click();
      await flush();
      expect(host.querySelectorAll('.sd-row')).toHaveLength(40);

      siderTabs.setTeamFilter('team-b');
      await flush();
      expect(host.querySelectorAll('.sd-row')).toHaveLength(20);
      expect(host.querySelectorAll('.sd-row')[0]?.getAttribute('data-run-id')).toMatch(/^b/);
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('连点「再显示 20 个」只发一次 load-more，本地已显示条数只加一页', async () => {
    const { host, app, emitted } = await mount({ running: [], ended: endedList(60), endedTotal: 60 });
    try {
      const more = host.querySelector<HTMLButtonElement>('.sd-more')!;
      more.click();
      more.click();
      await flush();
      expect(moreCalls(emitted)).toEqual(['function']);
      expect(host.querySelectorAll('.sd-row')).toHaveLength(40);
      expect(more.disabled).toBe(true);
    } finally {
      app.unmount();
      host.remove();
    }
  });

  // 这条只验面板这一层：请求失败时宿主不改任何属性、只在请求结束时回调，按钮也得放开。「请求失败也会走到回调」由 useSubagentPolling.test.ts 的失败注入用例守
  it('宿主回调一次就放开「再显示」按钮、能接着再点（审查回修：原先靠监听属性变化猜请求结束，连续两次同样的报错会让按钮永久灰死）', async () => {
    const { host, app, emitted } = await mount({ running: [], ended: endedList(60), endedTotal: 60 });
    try {
      const more = () => host.querySelector<HTMLButtonElement>('.sd-more')!;
      more().click();
      await flush();
      expect(more().disabled).toBe(true);
      // 失败：宿主什么属性都没改（同一条报错文案再写一遍不会触发任何变化），只在请求结束时回调
      (emitted['load-more'][0][0] as () => void)();
      await flush();
      expect(more().disabled).toBe(false);
      more().click();
      await flush();
      expect(moreCalls(emitted)).toEqual(['function', 'function']);
      expect(host.querySelectorAll('.sd-row')).toHaveLength(60);
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('请求在飞期间，一轮目录轮询（ended 换成内容相同的新数组）不会提前放开按钮；宿主回调后才放开（审查回修）', async () => {
    const props = reactive<Record<string, unknown>>({ running: [], ended: endedList(60), endedTotal: 60 });
    const { host, app, emitted } = await mount(props);
    try {
      const more = () => host.querySelector<HTMLButtonElement>('.sd-more')!;
      more().click();
      await flush();
      // 轮询刷新：宿主把目录整个换成一份新数组（内容没变），不碰 loading
      props.ended = endedList(60);
      await flush();
      expect(more().disabled).toBe(true);
      (emitted['load-more'][0][0] as () => void)();
      await flush();
      expect(more().disabled).toBe(false);
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('切换专家团过滤后：忙碌标记先复位；旧请求迟到的回调不放开新请求的忙碌标记', async () => {
    const teamRuns = (team: string, n: number) =>
      Array.from({ length: n }, (_, i) =>
        subRun(`${team}-${i + 1}`, {
          status: 'completed',
          name: `${team}子体${i + 1}`,
          teamRunId: team,
          startedAt: 1_000 + i * 10,
          endedAt: 2_000 + i * 10,
          elapsedMs: 1_000
        })
      );
    const props = reactive<Record<string, unknown>>({ running: [], ended: [...teamRuns('a', 25), ...teamRuns('b', 25)], endedTotal: 50, hasMoreEnded: true });
    const { host, app, emitted } = await mount(props);
    try {
      const more = () => host.querySelector<HTMLButtonElement>('.sd-more')!;
      more().click();
      await flush();
      expect(more().disabled).toBe(true);
      siderTabs.setTeamFilter('b');
      await flush();
      expect(more().disabled).toBe(false);
      more().click();
      await flush();
      expect(more().disabled).toBe(true);
      // 切换前那次请求这时才结束：它的回调是旧的，不许放开新请求的忙碌标记
      (emitted['load-more'][0][0] as () => void)();
      await flush();
      expect(more().disabled).toBe(true);
      (emitted['load-more'][1][0] as () => void)();
      await flush();
      expect(more().disabled).toBe(false);
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('上一页请求结束（宿主回调）后「再显示」恢复可点，能继续拉到下一页', async () => {
    const props = reactive<Record<string, unknown>>({
      running: [],
      ended: endedList(20),
      endedTotal: 60,
      hasMoreEnded: true
    });
    const { host, app, emitted } = await mount(props);
    try {
      const more = () => host.querySelector<HTMLButtonElement>('.sd-more')!;
      more().click();
      await flush();
      expect(moreCalls(emitted)).toEqual(['function']);
      expect(more().disabled).toBe(true);

      props.ended = endedList(40);
      props.endedTotal = 60;
      props.hasMoreEnded = true;
      (emitted['load-more'][0][0] as () => void)();
      await flush();
      expect(more().disabled).toBe(false);
      more().click();
      await flush();
      expect(moreCalls(emitted)).toEqual(['function', 'function']);

      (emitted['load-more'][1][0] as () => void)();
      props.ended = endedList(60);
      props.endedTotal = 60;
      props.hasMoreEnded = false;
      await flush();
      expect(host.querySelectorAll('.sd-row')).toHaveLength(60);
      expect(host.querySelector('.sd-more')).toBeNull();
    } finally {
      app.unmount();
      host.remove();
    }
  });
});

describe('SubagentDirectoryPane：空态 / 加载中 / 出错提示块垂直居中（Q3）', () => {
  it('无数据时根节点标记 is-state-only（出错条也居中）；有数据时不标记', async () => {
    const empty = await mount({ running: [], ended: [], error: '网关超时' });
    try {
      expect(empty.host.querySelector('.sd')?.classList.contains('is-state-only')).toBe(true);
    } finally {
      empty.app.unmount();
      empty.host.remove();
    }
    const withData = await mount({ running: [subRun('r1')], ended: [] });
    try {
      expect(withData.host.querySelector('.sd')?.classList.contains('is-state-only')).toBe(false);
    } finally {
      withData.app.unmount();
      withData.host.remove();
    }
  });

  it('样式守卫：.sd-state 撑满容器居中（flex: 1 1 auto）、空态说明断行均衡、空态出错条上下留白居中', () => {
    const src = fs.readFileSync(path.join(__dirname, 'SubagentDirectoryPane.vue'), 'utf8');
    const stateCss = src.slice(src.indexOf('.sd-state {'), src.indexOf('.sd-empty b {'));
    expect(stateCss).toContain('flex: 1 1 auto;');
    expect(stateCss).toContain('justify-content: center;');
    const emptySpanCss = src.slice(src.indexOf('.sd-empty span {'), src.indexOf('.sd-empty span {') + 80);
    expect(emptySpanCss).toContain('text-wrap: balance;');
    expect(src).toMatch(/\.sd\.is-state-only\s+\.sd-error\s*\{[^}]*margin-top:\s*auto;[^}]*margin-bottom:\s*auto;/);
  });
});
