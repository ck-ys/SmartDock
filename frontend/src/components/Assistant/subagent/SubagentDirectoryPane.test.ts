// @vitest-environment jsdom
/**
 * 子智能体目录页签（WP-E）：
 * - 正在运行（running/waiting/blocked）与已结束（completed/failed/cancelled/lost）分组；
 * - 7 态中文文案 + 状态点；点击行 emit open-run；
 * - 已结束每页 20，底部「再显示 20 个」追加并 emit load-more；
 * - 加载 / 失败（可重试）/ 空态；只读无输入框 / 无停止 / 无确认。
 */
import { afterEach, describe, expect, it } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import SubagentDirectoryPane from './SubagentDirectoryPane.vue';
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
        onLoadMore: () => (emitted['load-more'] ??= []).push([])
      })
  });
  app.mount(host);
  await flush();
  return { host, app, emitted };
}

afterEach(() => {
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
      expect(emitted['load-more']).toEqual([[]]);
      // 本地已显示完 25/25，且服务端没有更多 → 按钮消失
      expect(host.querySelector('.sd-more')).toBeNull();
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('服务端还有更多（hasMoreEnded）或 endedTotal 大于已拉取条数时保留按钮，点击继续 emit load-more', async () => {
    const ended = endedList(20);
    const { host, app, emitted } = await mount({ running: [], ended, endedTotal: 45, hasMoreEnded: true });
    try {
      expect(host.querySelector('.sd-sec-hd')?.textContent?.replace(/\s+/g, ' ').trim()).toBe('已结束 · 45');
      const more = host.querySelector<HTMLButtonElement>('.sd-more')!;
      expect(more.textContent).toBe('再显示 20 个');
      more.click();
      await flush();
      expect(emitted['load-more']).toEqual([[]]);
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
});
