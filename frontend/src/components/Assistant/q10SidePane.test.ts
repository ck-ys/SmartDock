// @vitest-environment jsdom
/**
 * Q10-10 / Q10-11 / Q10-23 右栏多页签行为：
 * - 文件可多开（独立 file:<path> 页签、重复打开复用、切页签拉对应文件）；
 * - 计划目录 + 完整详情页签（点击目录项打开/复用 plan:<key> 页签）；
 * - 关闭子会话页签回落到用户刚看的页签（审查 / 文件 / 目录 / 计划），不再只认相邻 child。
 */
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import WorkspaceSidePane from './WorkspaceSidePane.vue';
import { subagentStore } from './subagent/subagentStore';
import { siderTabs } from './subagent/siderTabs';
import { filePanel } from './filePanel';
import type { PlanDirectoryItem } from './planDirectory';

function planItem(over: Partial<PlanDirectoryItem> = {}): PlanDirectoryItem {
  return {
    key: 'id:p1',
    planId: 'p1',
    title: '查数计划',
    steps: [
      { label: '查数据', state: 'done' },
      { label: '写报告', state: 'run' }
    ],
    status: 'pending',
    turnIndex: 1,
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
          onLoadMore: (done: () => void) => (emitted['load-more'] ??= []).push([done])
        },
        {
          file: (scope: { tab?: string }) =>
            h(
              'div',
              {
                class: 'fake-file',
                'data-tab': scope.tab,
                'data-path': filePanel.state.path ?? '',
                'data-mode': filePanel.state.mode ?? ''
              },
              `slot:${scope.tab}`
            )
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
function tabButton(host: HTMLElement, label: string): HTMLButtonElement {
  const found = Array.from(host.querySelectorAll<HTMLButtonElement>('.sp-tab')).find(
    (b) => b.querySelector('.sp-tab-label')?.textContent === label
  );
  if (!found) throw new Error(`tab not found: ${label}`);
  return found;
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

describe('Q10-10 右栏文件可多开页签', () => {
  it('打开两个文件生成两个独立页签，重复打开同一个文件复用；切页签让 FilePanel 拉对应文件内容', async () => {
    siderTabs.openFile('a.md');
    siderTabs.openFile('b.md');
    siderTabs.openFile('b.md', { version: 2 });
    expect(siderTabs.state.fileTabs.map((t) => t.path)).toEqual(['a.md', 'b.md']);
    expect(siderTabs.state.fileTabs[1].version).toBe(2);

    const { host, app } = await mountPane({ showDirectory: true });
    try {
      expect(tabLabels(host)).toEqual(['文件', 'a.md', 'b.md', '审查', '子智能体目录']);
      expect(activeTabLabel(host)).toBe('b.md');
      expect(host.querySelector('.fake-file')?.getAttribute('data-tab')).toBe('files');

      // 点 a.md 页签：激活并加载 a.md（不再顶掉 b.md）
      tabButton(host, 'a.md').click();
      await flush();
      expect(activeTabLabel(host)).toBe('a.md');
      expect(filePanel.state.mode).toBe('saved');
      expect(filePanel.state.path).toBe('a.md');
      expect(siderTabs.state.fileTabs.map((t) => t.path)).toEqual(['a.md', 'b.md']);

      // 点 b.md 页签：切到 b.md（保留 a.md 页签）
      tabButton(host, 'b.md').click();
      await flush();
      expect(activeTabLabel(host)).toBe('b.md');
      expect(filePanel.state.path).toBe('b.md');
      expect(filePanel.state.version).toBe(2);

      // 文件页签带关闭按钮，文件 / 审查主页签不关
      const bItem = Array.from(host.querySelectorAll('.sp-tab-item')).find(
        (el) => el.querySelector('.sp-tab-label')?.textContent === 'b.md'
      )!;
      expect(bItem.querySelector('.sp-tab-x')).toBeTruthy();
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('关闭当前文件页签：优先落到相邻文件页签；没有相邻回文件列表且 FilePanel 回到清单态', async () => {
    siderTabs.openFile('a.md');
    siderTabs.openFile('b.md');
    const { host, app } = await mountPane({ showDirectory: true });
    try {
      const bItem = Array.from(host.querySelectorAll('.sp-tab-item')).find(
        (el) => el.querySelector('.sp-tab-label')?.textContent === 'b.md'
      )!;
      bItem.querySelector<HTMLButtonElement>('.sp-tab-x')!.click();
      await flush();
      expect(siderTabs.state.fileTabs.map((t) => t.path)).toEqual(['a.md']);
      expect(siderTabs.state.active).toBe('file:a.md');
      expect(activeTabLabel(host)).toBe('a.md');

      const aItem = Array.from(host.querySelectorAll('.sp-tab-item')).find(
        (el) => el.querySelector('.sp-tab-label')?.textContent === 'a.md'
      )!;
      aItem.querySelector<HTMLButtonElement>('.sp-tab-x')!.click();
      await flush();
      expect(siderTabs.state.fileTabs).toEqual([]);
      expect(siderTabs.state.active).toBe('files');
      expect(activeTabLabel(host)).toBe('文件');
      expect(filePanel.state.mode).toBe('list');
    } finally {
      app.unmount();
      host.remove();
    }
  });
});

describe('Q10-11 右栏计划目录与完整详情页签', () => {
  it('有会话计划时出现「计划」目录页签；点击目录项打开完整详情页签，重复点复用同一页签', async () => {
    const plans = [
      planItem({ key: 'id:p2', planId: 'p2', title: '新计划', status: 'confirmed', turnIndex: 3 }),
      planItem({ key: 'id:p1', planId: 'p1', title: '旧计划', status: 'cancelled', turnIndex: 1 })
    ];
    const { host, app } = await mountPane({ showDirectory: true, plans });
    try {
      expect(tabLabels(host)).toEqual(['文件', '审查', '计划', '子智能体目录']);
      tabButton(host, '计划').click();
      await flush();
      expect(host.querySelector('[data-testid="plans-directory"]')).toBeTruthy();
      const rows = Array.from(host.querySelectorAll<HTMLButtonElement>('.sp-plan-item'));
      expect(rows.map((r) => r.querySelector('.sp-plan-title')?.textContent)).toEqual(['新计划', '旧计划']);
      expect(rows[0].textContent).toContain('已确认');

      rows[0].click();
      await flush();
      expect(siderTabs.state.active).toBe('plan:id:p2');
      expect(host.querySelector('[data-testid="plan-detail"]')).toBeTruthy();
      expect(activeTabLabel(host)).toBe('新计划');
      const detailText = host.querySelector('[data-testid="plan-detail"]')?.textContent ?? '';
      expect(detailText).toContain('查数据');
      expect(detailText).toContain('写报告');

      // 再点目录里的同一项（先切回计划目录）→ 复用同一个详情页签，不重复出现
      tabButton(host, '计划').click();
      await flush();
      host.querySelector<HTMLButtonElement>('.sp-plan-item')!.click();
      await flush();
      expect(tabLabels(host).filter((l) => l === '新计划')).toHaveLength(1);
      expect(siderTabs.state.planTabs.map((t) => t.planKey)).toEqual(['id:p2']);

      // 不同计划各自并存
      tabButton(host, '计划').click();
      await flush();
      host.querySelectorAll<HTMLButtonElement>('.sp-plan-item')[1].click();
      await flush();
      expect(siderTabs.state.planTabs.map((t) => t.planKey)).toEqual(['id:p2', 'id:p1']);
      expect(host.querySelector('[data-testid="plan-detail"]')?.textContent).toContain('旧计划');
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('没有计划时不出现「计划」页签（保持原三/四页签布局）', async () => {
    const { host, app } = await mountPane({ showDirectory: true, plans: [] });
    try {
      expect(tabLabels(host)).toEqual(['文件', '审查', '子智能体目录']);
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('计划详情页签标题为空时用「计划」兜底；详情里完整渲染全部步骤', async () => {
    const plans = [planItem({ key: 'id:p3', planId: 'p3', title: '' })];
    const { host, app } = await mountPane({ showDirectory: true, plans });
    try {
      tabButton(host, '计划').click();
      await flush();
      host.querySelector<HTMLButtonElement>('.sp-plan-item')!.click();
      await flush();
      expect(siderTabs.state.active).toBe('plan:id:p3');
      expect(host.querySelector('[data-testid="plan-detail"]')?.textContent).toContain('未命名计划');
      expect(host.querySelectorAll('[data-testid="plan-detail"] .pstep-full').length).toBe(2);
    } finally {
      app.unmount();
      host.remove();
    }
  });
});

describe('Q10-23 关闭子会话页签回落用户刚看的页签', () => {
  it('先看「审查」再开子会话：关掉当前子会话页签回落到「审查」，不是回文件', async () => {
    subagentStore.applyDirectory({
      running: [
        {
          runId: 'r1',
          defId: 1,
          slug: 'general-purpose',
          name: '查数',
          color: 'blue',
          parentThreadId: 't1',
          parentRunId: 'p1',
          status: 'running',
          taskText: '查数',
          latestAction: '处理中',
          resultSummary: null,
          errorMessage: null,
          todoItems: [],
          editedFiles: [],
          startedAt: 1,
          endedAt: null,
          elapsedMs: 0,
          updatedAt: 1
        }
      ],
      ended: [],
      endedTotal: 0,
      hasMoreEnded: false,
      page: 1,
      pageSize: 20
    });
    siderTabs.show('review');
    siderTabs.openChild('r1', { label: '查数' });
    const { host, app } = await mountPane({ showDirectory: true });
    try {
      expect(activeTabLabel(host)).toBe('查数');
      host.querySelector<HTMLButtonElement>('.sp-tab-x')!.click();
      await flush();
      expect(subagentStore.state.openedRunIds).toEqual([]);
      expect(siderTabs.state.active).toBe('review');
      expect(activeTabLabel(host)).toBe('审查');
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('先看「计划」目录再开子会话：关掉子会话后回到计划目录', async () => {
    subagentStore.applyDirectory({
      running: [],
      ended: [
        {
          runId: 'r2',
          defId: 1,
          slug: 'general-purpose',
          name: '写文档',
          color: 'green',
          parentThreadId: 't1',
          parentRunId: 'p1',
          status: 'completed',
          taskText: '写文档',
          latestAction: '',
          resultSummary: '完成',
          errorMessage: null,
          todoItems: [],
          editedFiles: [],
          startedAt: 1,
          endedAt: 2,
          elapsedMs: 1,
          updatedAt: 1
        }
      ],
      endedTotal: 1,
      hasMoreEnded: false,
      page: 1,
      pageSize: 20
    });
    siderTabs.show('plans');
    siderTabs.openChild('r2', { label: '写文档' });
    const { host, app } = await mountPane({ showDirectory: true, plans: [planItem()] });
    try {
      expect(activeTabLabel(host)).toBe('写文档');
      host.querySelector<HTMLButtonElement>('.sp-tab-x')!.click();
      await flush();
      expect(siderTabs.state.active).toBe('plans');
      expect(host.querySelector('[data-testid="plans-directory"]')).toBeTruthy();
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('没有先看其它页签时保持原行为：关闭当前子会话回落到相邻 child', () => {
    siderTabs.openChild('r1');
    siderTabs.openChild('r2');
    siderTabs.closeChild('r2');
    expect(siderTabs.state.active).toBe('child:r1');
  });
});
