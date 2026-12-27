// @vitest-environment jsdom
/**
 * 主对话子智能体单行摘要（WP-E）：
 * - 永不展开：无展开箭头、无 aria-expanded；
 * - 整行 role=button / tabindex=0，点击与 Enter / Space 都 emit open-subagent；
 * - 有 store run 时展示实时状态/摘要/耗时（独立秒级时钟），没有 run 时静态回退、不编造运行数据。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import SubagentSummaryRow from './SubagentSummaryRow.vue';
import { subagentStore } from './subagentStore';
import type { RunVo } from './subagentTypes';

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
  const emitted: string[][] = [];
  const app = createApp({
    render: () =>
      h(SubagentSummaryRow, {
        ...props,
        onOpenSubagent: (id: string) => emitted.push([id])
      })
  });
  app.mount(host);
  await flush();
  return { host, app, emitted };
}

beforeEach(() => {
  subagentStore.reset();
});

afterEach(() => {
  siRestore();
  subagentStore.reset();
  document.body.innerHTML = '';
});

function siRestore() {
  if (vi.isFakeTimers()) {
    vi.useRealTimers();
  }
}

describe('SubagentSummaryRow：静态回退 + 无展开箭头', () => {
  it('取不到 run 时按 args / 结果静态展示，不编造耗时；无展开箭头与 aria-expanded', async () => {
    const { host, app } = await mount({
      runId: 'missing-1',
      name: '读文档',
      task: '读一下 docs/plan.md',
      stepStatus: 'run'
    });
    try {
      const root = host.querySelector('.sr')!;
      expect(root).toBeTruthy();
      expect(root.getAttribute('role')).toBe('button');
      expect(root.getAttribute('tabindex')).toBe('0');
      expect(root.querySelector('[aria-expanded]')).toBeNull();
      expect(root.outerHTML).not.toContain('aria-expanded');
      expect(root.outerHTML).not.toContain('chevron');
      expect(root.textContent).toContain('读文档');
      expect(root.textContent).toContain('读一下 docs/plan.md');
      expect(root.textContent).toContain('运行中');
      expect(root.querySelector('.sr-elapsed')).toBeNull();
      expect(root.querySelector('.sr-dot')?.classList.contains('is-run')).toBe(true);
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('步骤结束但 run 没取到：按 result.status 映射状态词（DONE 用绿勾 aria-label；已拒绝 / 失败 / 详情不可用）', async () => {
    for (const [result, stepStatus, expected, label] of [
      [{ status: 'DONE', resultSummary: '新增 12 条' }, 'ok', '', '已完成'],
      [{ status: 'REJECTED', message: '超出配额' }, 'ok', '已拒绝', '已拒绝'],
      [{ status: 'ERROR', message: '模型超时' }, 'ok', '失败', '失败'],
      [{ status: 'RUNNING' }, 'ok', '详情不可用', '详情不可用']
    ] as const) {
      const { host, app } = await mount({ runId: 'missing-2', name: '查数', task: '', result, stepStatus });
      try {
        const root = host.querySelector('.sr')!;
        // Q9-23：DONE 不再重复写「已完成」文字，用绿勾 + aria-label 表达
        expect(root.querySelector('.sr-status')?.textContent ?? '').toBe(expected);
        expect(root.querySelector('.sr-dot')?.getAttribute('aria-label')).toBe(label);
        expect(root.querySelector('.sr-elapsed')).toBeNull();
      } finally {
        app.unmount();
        host.remove();
      }
    }
  });

  it('没有 runId 时不可点（无 role=button / tabindex），键盘与点击都不 emit', async () => {
    const { host, app, emitted } = await mount({ name: '静态', task: '没有 runId', stepStatus: 'run' });
    try {
      const root = host.querySelector('.sr')!;
      expect(root.getAttribute('role')).toBeNull();
      expect(root.getAttribute('tabindex')).toBeNull();
      root.dispatchEvent(new MouseEvent('click', { bubbles: true }));
      root.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
      await flush();
      expect(emitted).toEqual([]);
    } finally {
      app.unmount();
      host.remove();
    }
  });
});

describe('SubagentSummaryRow：交互', () => {
  it('点击、Enter、Space 都 emit open-subagent(runId)', async () => {
    const { host, app, emitted } = await mount({ runId: 'r1', name: '查数', task: 't', stepStatus: 'run' });
    try {
      const root = host.querySelector<HTMLElement>('.sr')!;
      root.click();
      await flush();
      root.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
      await flush();
      root.dispatchEvent(new KeyboardEvent('keydown', { key: ' ', bubbles: true }));
      await flush();
      expect(emitted).toEqual([['r1'], ['r1'], ['r1']]);
    } finally {
      app.unmount();
      host.remove();
    }
  });
});

describe('SubagentSummaryRow：store run 实时展示 + 独立秒级时钟', () => {
  it('有 run 时用 run 的名称/摘要/状态，运行中耗时每秒刷新（不依赖父 sending）', async () => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-12-19T00:00:00Z'));
    const base = Date.now();
    subagentStore.applyDirectory({
      running: [subRun({ runId: 'r1', name: '查数', status: 'running', latestAction: '正在查数', startedAt: base - 42_000 })],
      ended: [],
      endedTotal: 0,
      hasMoreEnded: false,
      page: 1,
      pageSize: 20
    });
    const { host, app, emitted } = await mount({ runId: 'r1', name: '旧名字', task: '旧任务', stepStatus: 'run' });
    try {
      const root = host.querySelector<HTMLElement>('.sr')!;
      expect(root.textContent).toContain('查数');
      expect(root.textContent).toContain('正在查数');
      expect(root.textContent).toContain('运行中');
      expect(root.querySelector('.sr-elapsed')?.textContent).toBe('42 秒');
      expect(root.querySelector('.sr-dot')?.classList.contains('is-run')).toBe(true);

      await vi.advanceTimersByTimeAsync(1000);
      await flush();
      expect(root.querySelector('.sr-elapsed')?.textContent).toBe('43 秒');

      root.click();
      await flush();
      expect(emitted).toEqual([['r1']]);
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('run 终态后停止耗时时钟并换成完成状态/结果摘要', async () => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-12-19T00:00:00Z'));
    const base = Date.now();
    subagentStore.applyDirectory({
      running: [subRun({ runId: 'r1', status: 'running', startedAt: base - 5_000 })],
      ended: [],
      endedTotal: 0,
      hasMoreEnded: false,
      page: 1,
      pageSize: 20
    });
    const { host, app } = await mount({ runId: 'r1', name: '查数', task: 't', stepStatus: 'run' });
    try {
      expect(host.querySelector('.sr-elapsed')?.textContent).toBe('5 秒');
      subagentStore.upsertRun(
        subRun({
          runId: 'r1',
          status: 'completed',
          resultSummary: '查到 12 条新增',
          latestAction: '已完成',
          startedAt: base - 5_000,
          endedAt: base - 2_000,
          elapsedMs: 3_000
        })
      );
      await flush();
      const root = host.querySelector('.sr')!;
      // Q9-23：完成态绿勾已说明结果，不再在勾旁重复「已完成」文字
      expect(root.textContent).not.toContain('已完成');
      expect(root.querySelector('.sr-status')).toBeNull();
      expect(root.querySelector('.sr-dot')?.getAttribute('aria-label')).toBe('已完成');
      expect(root.textContent).toContain('查到 12 条新增');
      expect(root.querySelector('.sr-dot')?.classList.contains('is-done')).toBe(true);
      expect(root.querySelector('.sr-elapsed')?.textContent).toBe('3 秒');
      // 终态后时钟已停：再过几秒数值不变
      await vi.advanceTimersByTimeAsync(5_000);
      await flush();
      expect(root.querySelector('.sr-elapsed')?.textContent).toBe('3 秒');
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('等待/阻塞用灰点、失败红点、取消/丢失灰点', async () => {
    const cases: Array<[RunVo['status'], string]> = [
      ['waiting', 'is-wait'],
      ['blocked', 'is-wait'],
      ['failed', 'is-fail'],
      ['cancelled', 'is-off'],
      ['lost', 'is-off']
    ];
    for (const [status, dotClass] of cases) {
      subagentStore.reset();
      subagentStore.applyDirectory({
        running: status === 'waiting' || status === 'blocked' ? [subRun({ runId: 'r1', status, startedAt: 1000 })] : [],
        ended:
          status === 'waiting' || status === 'blocked'
            ? []
            : [subRun({ runId: 'r1', status, startedAt: 1000, endedAt: 2000, elapsedMs: 1000 })],
        endedTotal: 0,
        hasMoreEnded: false,
        page: 1,
        pageSize: 20
      });
      const { host, app } = await mount({ runId: 'r1', name: '查数', task: 't' });
      try {
        expect(host.querySelector('.sr-dot')?.classList.contains(dotClass), status).toBe(true);
      } finally {
        app.unmount();
        host.remove();
      }
    }
  });

  it('Q9-23：取消 / 丢失用不同符号 + 文字区分，不只靠圆点颜色', async () => {
    for (const [status, label, expectedStatus, kind] of [
      ['cancelled', '已取消', '已取消', 'square'],
      ['lost', '已丢失', '已丢失', 'warn']
    ] as const) {
      subagentStore.reset();
      subagentStore.applyDirectory({
        running: [],
        ended: [subRun({ runId: 'r1', status, startedAt: 1000, endedAt: 2000, elapsedMs: 1000 })],
        endedTotal: 0,
        hasMoreEnded: false,
        page: 1,
        pageSize: 20
      });
      const { host, app } = await mount({ runId: 'r1', name: '查数', task: 't' });
      try {
        const root = host.querySelector('.sr')!;
        expect(root.querySelector('.sr-status')?.textContent).toBe(expectedStatus);
        const dot = root.querySelector('.sr-dot')!;
        expect(dot.getAttribute('aria-label')).toBe(label);
        const svg = dot.querySelector('svg');
        expect(svg, status).toBeTruthy();
        if (kind === 'square') {
          expect(svg!.innerHTML).toContain('<rect');
        } else {
          expect(svg!.innerHTML).toContain('m21.73 18');
        }
      } finally {
        app.unmount();
        host.remove();
      }
    }
  });
});

describe('SubagentSummaryRow：Q9-08 空摘要不重复状态词 / 最新子步骤', () => {
  it('运行中 run 的 latestAction 为空时用任务文本，不出现两个「运行中」', async () => {
    subagentStore.applyDirectory({
      running: [subRun({ runId: 'r1', status: 'running', latestAction: '', taskText: '查一下本周新增', startedAt: 1000 })],
      ended: [],
      endedTotal: 0,
      hasMoreEnded: false,
      page: 1,
      pageSize: 20
    });
    const { host, app } = await mount({ runId: 'r1', name: '查数', task: '', stepStatus: 'run' });
    try {
      const root = host.querySelector('.sr')!;
      const sum = root.querySelector('.sr-sum')?.textContent ?? '';
      const statusCount = (root.textContent?.match(/运行中/g) ?? []).length;
      expect(sum).toBe('查一下本周新增');
      expect(statusCount).toBe(1);
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('运行中显示最新子步骤（latestAction），状态栏只出现一次「运行中」', async () => {
    subagentStore.applyDirectory({
      running: [subRun({ runId: 'r1', status: 'running', latestAction: '正在读 uploads/周报模板.docx', taskText: '查一下本周新增', startedAt: 1000 })],
      ended: [],
      endedTotal: 0,
      hasMoreEnded: false,
      page: 1,
      pageSize: 20
    });
    const { host, app } = await mount({ runId: 'r1', name: '查数', task: '', stepStatus: 'run' });
    try {
      const root = host.querySelector('.sr')!;
      expect(root.querySelector('.sr-sum')?.textContent).toBe('正在读 uploads/周报模板.docx');
      expect((root.textContent?.match(/运行中/g) ?? []).length).toBe(1);
    } finally {
      app.unmount();
      host.remove();
    }
  });
});
