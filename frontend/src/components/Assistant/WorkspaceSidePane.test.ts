// @vitest-environment jsdom
/**
 * 右栏顶层壳 WorkspaceSidePane（WP-E）：
 * - 主页签：文件 / 审查 / 子智能体目录（≥768px，可通过 showDirectory 覆盖）；
 * - 每个打开的子体一个只读页签（同一 run 只开一个、可关闭、失效 run 剪枝回落）；
 * - 文件 / 审查内容由 #file 插槽交给 FilePanel（tab 通过插槽回传）；
 * - 目录点击行打开子会话；目录 retry / load-more 转发给宿主。
 */
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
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
          onLoadMore: (done: () => void) => (emitted['load-more'] ??= []).push([done]),
          onSandboxSettings: () => (emitted['sandbox-settings'] ??= []).push([])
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

  it('目录：store 置「加载中」→ 面板画「正在加载子智能体目录…」（:loading 绑定不能断）', async () => {
    siderTabs.show('directory');
    subagentStore.setLoading(true);
    const { host, app } = await mountPane({ showDirectory: true });
    try {
      const loading = host.querySelector('.sd-state[data-state="loading"]');
      expect(loading?.textContent).toContain('正在加载子智能体目录');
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

      // 目录 load-more 按钮 → 宿主收到 load-more，且「请求结束」回调原样转发（不是被这层吞掉）
      dirTab.click();
      await flush();
      host.querySelector<HTMLButtonElement>('.sd-more')!.click();
      await flush();
      expect(emitted['load-more']).toHaveLength(1);
      expect(typeof emitted['load-more'][0][0]).toBe('function');
      (emitted['load-more'][0][0] as () => void)();
      await flush();
      expect(host.querySelector<HTMLButtonElement>('.sd-more')!.disabled).toBe(false);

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

  it('子会话详情未回显示「正在加载子会话…」，详情失败显示失败原因', async () => {
    siderTabs.showChild('ghost', { label: '幽灵' });
    const { host, app } = await mountPane({ showDirectory: true });
    try {
      const loading = host.querySelector('.sc-state');
      expect(loading?.getAttribute('data-state')).toBe('loading');
      expect(loading?.textContent).toContain('正在加载子会话…');

      subagentStore.setDetailError('ghost', '网络错误');
      await flush();
      const err = host.querySelector('.sc-state');
      expect(err?.getAttribute('data-state')).toBe('error');
      expect(err?.getAttribute('role')).toBe('alert');
      expect(err?.textContent).toContain('子会话加载失败：网络错误');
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

describe('WorkspaceSidePane：页签栏沙箱状态标签（2026-12-28 拍板 Q1 案 1）', () => {
  const ok = { tone: 'ok' as const, text: '沙箱可用', title: '运行环境已就绪，可以运行脚本', showSettings: false };
  const off = { tone: 'off' as const, text: '沙箱不可用', title: '管理员还没有配置运行环境', showSettings: true };

  it('可用态：.sp-tabs 右侧渲染紧凑标签「● 沙箱可用」，title 用后端说明，不出现去设置', async () => {
    const { host, app } = await mountPane({ showDirectory: true, sandbox: ok });
    try {
      const badge = host.querySelector('.sp-tabs .sp-sandbox') as HTMLElement;
      expect(badge).not.toBeNull();
      expect(badge.getAttribute('data-sandbox-badge')).toBe('ok');
      expect(badge.getAttribute('title')).toBe(ok.title);
      expect(badge.getAttribute('role')).toBe('status');
      expect(badge.textContent).toContain('沙箱可用');
      expect(badge.querySelector('.sp-sandbox-dot')).not.toBeNull();
      expect(host.querySelector('.sp-sandbox-go')).toBeNull();
      // 位于页签栏右侧（sp-grow 之后）、收起按钮之前
      const tabs = host.querySelector('.sp-tabs')!;
      const children = Array.from(tabs.children);
      expect(children.indexOf(badge)).toBeGreaterThan(children.indexOf(host.querySelector('.sp-grow')!));
      expect(children.indexOf(badge)).toBeLessThan(children.indexOf(host.querySelector('.sp-close')!));
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('不可用态：显示「● 沙箱不可用」+ 可点「去设置」emit sandbox-settings', async () => {
    const { host, app, emitted } = await mountPane({ showDirectory: true, sandbox: off });
    try {
      const badge = host.querySelector('.sp-sandbox') as HTMLElement;
      expect(badge).not.toBeNull();
      expect(badge.getAttribute('data-sandbox-badge')).toBe('off');
      expect(badge.textContent).toContain('沙箱不可用');
      expect(badge.getAttribute('title')).toBe(off.title);
      const go = host.querySelector('.sp-sandbox-go') as HTMLButtonElement;
      expect(go).not.toBeNull();
      expect(go.textContent).toContain('去设置');
      go.click();
      await flush();
      expect(emitted['sandbox-settings']).toEqual([[]]);
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('加载中 / 未知（未传 sandbox 或 null）：不渲染状态标签与去设置', async () => {
    for (const sandbox of [undefined, null]) {
      const { host, app } = await mountPane({ showDirectory: true, ...(sandbox === null ? { sandbox: null } : {}) });
      try {
        expect(host.querySelector('.sp-sandbox')).toBeNull();
        expect(host.querySelector('.sp-sandbox-go')).toBeNull();
      } finally {
        app.unmount();
        host.remove();
      }
    }
  });

  it('390 顶栏不挤压：.sp-tabs 保留横向滚动兜底，状态标签与去设置不收缩且单行', () => {
    const src = fs.readFileSync(path.join(__dirname, 'WorkspaceSidePane.vue'), 'utf8');
    const tabsCss = src.slice(src.indexOf('.sp-tabs {'), src.indexOf('.sp-tab-item {'));
    expect(tabsCss).toContain('overflow-x: auto;');
    const badgeCss = src.slice(src.indexOf('.sp-sandbox {'), src.indexOf('.sp-body {'));
    expect(badgeCss).toContain('flex: none;');
    expect(badgeCss).toContain('white-space: nowrap;');
  });
});
