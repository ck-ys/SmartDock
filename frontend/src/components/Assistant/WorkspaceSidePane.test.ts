// @vitest-environment jsdom
/**
 * 右栏顶层壳 WorkspaceSidePane（WP-E）：
 * - 主页签：文件 / 审查 / 子智能体目录（≥768px，可通过 showDirectory 覆盖）；
 * - 每个打开的子体一个只读页签（同一 run 只开一个、可关闭、失效 run 剪枝回落）；
 * - 文件 / 审查内容由 #file 插槽交给 FilePanel（tab 通过插槽回传）；
 * - 目录点击行打开子会话；目录 retry / load-more 转发给宿主。
 */
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import WorkspaceSidePane from './WorkspaceSidePane.vue';
import { subagentStore } from './subagent/subagentStore';
import { siderTabs } from './subagent/siderTabs';
import { filePanel } from './filePanel';
import type { RunVo } from './subagent/subagentTypes';

function subRun(runId: string, over: Partial<RunVo> = {}): RunVo {
  return {
    runId,
    defId: 1,
    slug: 'general-purpose',
    name: `子体${runId}`,
    color: 'blue',
    parentThreadId: 't1',
    parentRunId: 'p1',
    status: 'running',
    taskText: `任务${runId}`,
    latestAction: '正在处理',
    resultSummary: null,
    errorMessage: null,
    todoItems: [],
    editedFiles: [],
    startedAt: Date.now() - 3_000,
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

async function mountPane(props: Record<string, unknown> = {}) {
  const host = document.createElement('div');
  document.body.appendChild(host);
  const emitted: Record<string, unknown[][]> = {};
  const app = createApp({
    render: () =>
      h(
        WorkspaceSidePane,
        {
          ...props,
          onClose: () => (emitted.close ??= []).push([]),
          onRetry: () => (emitted.retry ??= []).push([]),
          onLoadMore: () => (emitted['load-more'] ??= []).push([])
        },
        {
          file: (scope: { tab?: string }) => h('div', { class: 'fake-file', 'data-tab': scope.tab }, `slot:${scope.tab}`)
        }
      )
  });
  app.mount(host);
  await flush();
  return { host, app, emitted };
}

function tabLabels(host: HTMLElement): string[] {
  return Array.from(host.querySelectorAll('.sp-tab-label')).map((e) => e.textContent ?? '');
}

function activeTabLabel(host: HTMLElement): string {
  const on = host.querySelector('.sp-tab.on');
  return on?.querySelector('.sp-tab-label')?.textContent ?? '';
}

beforeEach(() => {
  subagentStore.reset();
  siderTabs.reset();
  filePanel.setThread('t1', { eagerList: false });
  filePanel.close();
});

afterEach(() => {
  filePanel.close();
  filePanel.setThread(null, { eagerList: false });
  subagentStore.reset();
  siderTabs.reset();
  document.body.innerHTML = '';
});

describe('WorkspaceSidePane：主页签与文件/审查插槽', () => {
  it('默认显示 文件 / 审查 / 子智能体目录 三个主页签，文件插槽收到 tab=files；收起按钮 emit close', async () => {
    const { host, app, emitted } = await mountPane({ showDirectory: true });
    try {
      expect(tabLabels(host)).toEqual(['文件', '审查', '子智能体目录']);
      expect(activeTabLabel(host)).toBe('文件');
      expect(host.querySelector('.fake-file')?.getAttribute('data-tab')).toBe('files');
      expect(host.querySelector('.fake-file')?.textContent).toBe('slot:files');
      expect(host.querySelector('.sp-tab-x')).toBeNull();

      host.querySelector<HTMLButtonElement>('.sp-close')!.click();
      await flush();
      expect(emitted.close).toEqual([[]]);
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('点「审查」主页签：切到审查 tab（插槽 tab=review），并触发 filePanel.openReview 打开右栏', async () => {
    const tickBefore = filePanel.state.reviewTick;
    const { host, app } = await mountPane({ showDirectory: true });
    try {
      const review = Array.from(host.querySelectorAll<HTMLButtonElement>('.sp-tab')).find(
        (b) => b.querySelector('.sp-tab-label')?.textContent === '审查'
      )!;
      review.click();
      await flush();
      expect(activeTabLabel(host)).toBe('审查');
      expect(host.querySelector('.fake-file')?.getAttribute('data-tab')).toBe('review');
      expect(filePanel.state.open).toBe(true);
      expect(filePanel.state.reviewTick).toBe(tickBefore + 1);

      // 切回文件
      const files = Array.from(host.querySelectorAll<HTMLButtonElement>('.sp-tab')).find(
        (b) => b.querySelector('.sp-tab-label')?.textContent === '文件'
      )!;
      files.click();
      await flush();
      expect(activeTabLabel(host)).toBe('文件');
      expect(host.querySelector('.fake-file')?.getAttribute('data-tab')).toBe('files');
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('未传 showDirectory 时按视口断点决定（Vue Boolean prop 不能把缺省值静默变成 false）', async () => {
    const { host, app } = await mountPane();
    try {
      expect(tabLabels(host)).toEqual(['文件', '审查', '子智能体目录']);
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('showDirectory=false（<768px）：不显示子智能体目录页签，激活中的目录页签回落文件', async () => {
    siderTabs.show('directory');
    const { host, app } = await mountPane({ showDirectory: false });
    try {
      expect(tabLabels(host)).toEqual(['文件', '审查']);
      expect(host.querySelector('[data-tab-kind="directory"]')).toBeNull();
      expect(activeTabLabel(host)).toBe('文件');
      expect(siderTabs.state.active).toBe('files');
      expect(host.querySelector('.fake-file')?.getAttribute('data-tab')).toBe('files');
    } finally {
      app.unmount();
      host.remove();
    }
  });
});

describe('WorkspaceSidePane：子会话页签与目录联动', () => {
  it('打开的子体页签显示首字头像与名称；同一 run 只开一个、可关闭并回落文件', async () => {
    subagentStore.applyDirectory({
      running: [subRun('r1', { name: '查数' }), subRun('r2', { name: '写文档' })],
      ended: [],
      endedTotal: 0,
      hasMoreEnded: false,
      page: 1,
      pageSize: 20
    });
    siderTabs.showChild('r1', { label: '查数' });
    const { host, app } = await mountPane({ showDirectory: true });
    try {
      expect(tabLabels(host)).toEqual(['文件', '审查', '子智能体目录', '查数']);
      expect(activeTabLabel(host)).toBe('查数');
      const childItem = host.querySelector('.sp-tab-item.child')!;
      expect(childItem.querySelector('.sp-tab-av')?.textContent?.trim()).toBe('查');
      expect(childItem.querySelector('.sp-tab-x')).toBeTruthy();

      // 子会话内容由 SubagentChildView 渲染（来自 store 的 run）
      expect(host.querySelector('[data-testid="subagent-child-view"]')).toBeTruthy();
      expect(host.querySelector('.sc-name')?.textContent).toBe('查数');

      // 切回文件页签隐藏子会话内容；再点子体页签切回来
      const files = Array.from(host.querySelectorAll<HTMLButtonElement>('.sp-tab')).find(
        (b) => b.querySelector('.sp-tab-label')?.textContent === '文件'
      )!;
      files.click();
      await flush();
      expect(activeTabLabel(host)).toBe('文件');
      expect(host.querySelector('.fake-file')?.getAttribute('data-tab')).toBe('files');
      const childTab = host.querySelector<HTMLButtonElement>('.sp-tab-item.child .sp-tab')!;
      childTab.click();
      await flush();
      expect(activeTabLabel(host)).toBe('查数');
      expect(host.querySelector('.sc-name')?.textContent).toBe('查数');

      // 关闭子体页签 → 从 store 移除、回落文件
      host.querySelector<HTMLButtonElement>('.sp-tab-x')!.click();
      await flush();
      expect(subagentStore.state.openedRunIds).toEqual([]);
      expect(tabLabels(host)).toEqual(['文件', '审查', '子智能体目录']);
      expect(activeTabLabel(host)).toBe('文件');
      expect(host.querySelector('[data-testid="subagent-child-view"]')).toBeNull();
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('目录页签：点行打开该 run 只读页签（重复点同一 run 不重复开页签）；retry / load-more 转发给宿主', async () => {
    const ended = Array.from({ length: 21 }, (_, i) =>
      subRun(`e${i + 1}`, {
        name: `已结束${i + 1}`,
        status: 'completed',
        resultSummary: '做完',
        startedAt: 1_000 + i,
        endedAt: 2_000 + i,
        elapsedMs: 1_000
      })
    );
    subagentStore.applyDirectory({
      running: [subRun('r1', { name: '查数' })],
      ended,
      endedTotal: 45,
      hasMoreEnded: true,
      page: 1,
      pageSize: 20
    });
    const { host, app, emitted } = await mountPane({ showDirectory: true });
    try {
      const dirTab = host.querySelector<HTMLButtonElement>('[data-tab-kind="directory"]')!;
      dirTab.click();
      await flush();
      expect(host.querySelector('[data-testid="subagent-directory"]')).toBeTruthy();
      const row = host.querySelector<HTMLButtonElement>('.sd-row[data-run-id="r1"]')!;
      row.click();
      await flush();
      expect(subagentStore.state.openedRunIds).toEqual(['r1']);
      expect(activeTabLabel(host)).toBe('查数');
      expect(host.querySelector('.sc-name')?.textContent).toBe('查数');

      // 回到目录再点同一个 run：仍然只有一个子会话页签，且停留在该只读页签
      dirTab.click();
      await flush();
      host.querySelector<HTMLButtonElement>('.sd-row[data-run-id="r1"]')!.click();
      await flush();
      expect(subagentStore.state.openedRunIds).toEqual(['r1']);
      expect(tabLabels(host)).toEqual(['文件', '审查', '子智能体目录', '查数']);
      expect(activeTabLabel(host)).toBe('查数');

      // 目录 load-more 按钮 → 宿主收到 load-more
      dirTab.click();
      await flush();
      host.querySelector<HTMLButtonElement>('.sd-more')!.click();
      await flush();
      expect(emitted['load-more']).toEqual([[]]);

      // 目录错误态的重试 → 宿主收到 retry
      subagentStore.setLoadError('加载失败');
      await flush();
      host.querySelector<HTMLButtonElement>('.sd-retry')!.click();
      await flush();
      expect(emitted.retry).toEqual([[]]);
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('打开的 run 消失（失效 / 已删）时页签自动剪枝，激活页签回落文件', async () => {
    subagentStore.applyDirectory({
      running: [subRun('r1', { name: '查数' }), subRun('r2', { name: '写文档' })],
      ended: [],
      endedTotal: 0,
      hasMoreEnded: false,
      page: 1,
      pageSize: 20
    });
    siderTabs.showChild('r1', { label: '查数' });
    siderTabs.showChild('r2', { label: '写文档' });
    const { host, app } = await mountPane({ showDirectory: true });
    try {
      expect(tabLabels(host)).toEqual(['文件', '审查', '子智能体目录', '查数', '写文档']);
      expect(activeTabLabel(host)).toBe('写文档');

      // 下一轮目录只剩 r1：r2 页签自动剪枝，激活回落到文件
      subagentStore.applyDirectory({
        running: [subRun('r1', { name: '查数' })],
        ended: [],
        endedTotal: 0,
        hasMoreEnded: false,
        page: 1,
        pageSize: 20
      });
      await flush();
      expect(subagentStore.state.openedRunIds).toEqual(['r1']);
      expect(tabLabels(host)).toEqual(['文件', '审查', '子智能体目录', '查数']);
      expect(activeTabLabel(host)).toBe('文件');
    } finally {
      app.unmount();
      host.remove();
    }
  });
});
