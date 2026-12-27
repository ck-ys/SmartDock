/**
 * @vitest-environment jsdom
 *
 * WP-E：TurnBlock 对 dispatch_subagent 步骤的特殊渲染（组件行为测试）：
 * - subagentMode=true（agent 工作台）：只渲染单行 SubagentSummaryRow，不出现普通工具行；点击 emit open-subagent(runId)；
 * - subagentMode=false（普通会话页 / 悬浮抽屉）：仍是普通工具行，不渲染子智能体摘要行。
 */
import { afterEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import type { App } from 'vue';
import TurnBlock from './TurnBlock.vue';
import type { AssistantStep, AssistantTurn } from './useAssistant';
import { turnFixture } from '@/views/dev/galleryFixtures';

vi.mock('element-plus', async (importOriginal) => {
  const actual = await importOriginal<typeof import('element-plus')>();
  return {
    ...actual,
    ElMessage: Object.assign(vi.fn(), { success: vi.fn(), error: vi.fn() }),
    ElMessageBox: { ...actual.ElMessageBox, confirm: vi.fn(() => Promise.resolve()) }
  };
});
vi.mock('@/api/smartdock/assistant/workspaceFile', () => ({
  getWorkspaceFileContent: vi.fn(),
  listWorkspaceFileVersions: vi.fn(),
  restoreWorkspaceFile: vi.fn()
}));
vi.mock('@/api/smartdock/assistant', () => ({
  submitFeedback: vi.fn(),
  listConversations: vi.fn(),
  listMessages: vi.fn(),
  exportAssistantReport: vi.fn(),
  listAssistantFavorites: vi.fn(),
  addAssistantFavorite: vi.fn(),
  removeAssistantFavorite: vi.fn()
}));
vi.mock('@/store/modules/user', () => ({ useUserStore: () => ({ userId: 'u-test' }) }));
vi.mock('./mcpCatalog', () => ({
  ensureMcpCatalog: vi.fn(),
  resetMcpCatalog: vi.fn(),
  mcpServerOf: () => ''
}));
vi.mock('./favStore', () => ({
  initFavsScope: vi.fn(),
  reloadFavs: vi.fn(),
  useFavs: () => ({ has: () => false, add: () => false, remove: () => false })
}));

async function flush(times = 10): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

function dispatchStep(over: Partial<AssistantStep> = {}): AssistantStep {
  return {
    id: 'd1',
    name: 'dispatch_subagent',
    verb: '派活',
    argsText: JSON.stringify({ name: '查数', task: '查一下本周新增' }),
    brief: '',
    resultFull: JSON.stringify({ status: 'DONE', runId: 'r1', name: '查数', resultSummary: '查到 12 条新增' }),
    status: 'ok',
    startedAt: 0,
    durMs: 1,
    ...over
  };
}

function turnWithDispatch(): AssistantTurn {
  return { ...turnFixture, steps: [dispatchStep()] };
}

let app: App | null = null;
let host: HTMLElement | null = null;

afterEach(() => {
  app?.unmount();
  app = null;
  host?.remove();
  host = null;
});

async function mount(turn: AssistantTurn, opts: { subagentMode?: boolean } = {}) {
  host = document.createElement('div');
  document.body.appendChild(host);
  const emitted: string[][] = [];
  app = createApp({
    render: () =>
      h(TurnBlock, {
        turn,
        now: Date.now(),
        threadId: 't-sub',
        subagentMode: opts.subagentMode ?? false,
        onOpenSubagent: (id: string) => emitted.push([id])
      })
  });
  app.component('el-popover', {
    name: 'ElPopover',
    setup(_props, { slots }) {
      return () => h('div', slots.default ? slots.default() : []);
    }
  });
  app.mount(host);
  await flush();
  return { host, emitted };
}

describe('TurnBlock：dispatch_subagent 特殊渲染（Q9-08 所有宿主都生效）', () => {
  it('subagentMode=true：渲染单行摘要（名称/任务/状态），不渲染普通工具行；点击 emit open-subagent(runId)', async () => {
    const { host, emitted } = await mount(turnWithDispatch(), { subagentMode: true });
    const sr = host.querySelector('.sr')!;
    expect(sr).toBeTruthy();
    expect(sr.getAttribute('role')).toBe('button');
    expect(sr.getAttribute('tabindex')).toBe('0');
    expect(sr.textContent).toContain('查数');
    expect(sr.textContent).toContain('查一下本周新增');
    // Q9-23：完成态用绿勾 + aria-label，不再在勾旁重复「已完成」文字
    expect(sr.textContent).not.toContain('已完成');
    expect(sr.querySelector('.sr-dot')?.classList.contains('is-done')).toBe(true);
    expect(sr.querySelector('.sr-dot')?.getAttribute('aria-label')).toBe('已完成');
    expect(sr.querySelector('[aria-expanded]')).toBeNull();
    expect(sr.outerHTML).not.toContain('chevron');
    // 普通工具行（含步骤 id）不出现
    expect(host.querySelector('.tool[data-step-id="d1"]')).toBeNull();

    sr.dispatchEvent(new MouseEvent('click', { bubbles: true }));
    await flush();
    expect(emitted).toEqual([['r1']]);
  });

  it('subagentMode=false（普通会话页 / 悬浮抽屉）：同样渲染摘要行，不再退回普通工具行（Q9-08）', async () => {
    const { host, emitted } = await mount(turnWithDispatch(), { subagentMode: false });
    expect(host.querySelector('.sr')).toBeTruthy();
    expect(host.querySelector('.tool[data-step-id="d1"]')).toBeNull();
    expect(emitted).toEqual([]);
  });

  it('坏 JSON / 无 runId 的 dispatch_subagent：仍渲染摘要行静态回退，不编造耗时', async () => {
    const turn = { ...turnFixture, steps: [dispatchStep({ resultFull: '', argsText: 'not-json', status: 'run' })] };
    const { host } = await mount(turn, { subagentMode: true });
    const sr = host.querySelector('.sr')!;
    expect(sr).toBeTruthy();
    expect(sr.textContent).toContain('运行中');
    expect(sr.textContent).toContain('详情不可用');
    expect(sr.querySelector('.sr-elapsed')).toBeNull();
    // 没有 runId：不可点
    expect(sr.getAttribute('role')).toBeNull();
  });

  it('dispatch 结果二次编码 JSON 字符串仍能解析出 runId/结果摘要并可点击打开', async () => {
    const doubleEncoded = JSON.stringify(
      JSON.stringify({ status: 'DONE', runId: 'r-double', name: '查数', resultSummary: '查到 12 条新增' })
    );
    const turn = {
      ...turnFixture,
      steps: [dispatchStep({ resultFull: doubleEncoded, argsText: JSON.stringify({ name: '查数' }) })]
    };
    const { host, emitted } = await mount(turn, { subagentMode: true });
    const sr = host.querySelector('.sr')!;
    expect(sr.textContent).toContain('查数');
    expect(sr.textContent).toContain('查到 12 条新增');
    expect(sr.textContent).not.toContain('已完成');
    expect(sr.querySelector('.sr-dot')?.getAttribute('aria-label')).toBe('已完成');
    expect(sr.getAttribute('data-run-id')).toBe('r-double');
    sr.dispatchEvent(new MouseEvent('click', { bubbles: true }));
    await flush();
    expect(emitted).toEqual([['r-double']]);
  });

  it('子智能体摘要行进时间线（2026-12-20 拍板 Q1-1）：在 .tl 里，不在旧 .proc-wrap 折叠区', async () => {
    const { host } = await mount(turnWithDispatch(), { subagentMode: true });
    const sr = host.querySelector('.sr')!;
    expect(sr).toBeTruthy();
    expect(sr.closest('.proc-wrap')).toBeNull();
    expect(sr.closest('.tl')).toBeTruthy();
  });

  it('历史回放 resultFull 不落库：从截断 brief 解析 runId/name，摘要行仍可点开子会话', async () => {
    const brief =
      '"{\\"status\\":\\"STARTED\\",\\"runId\\":\\"r-replay\\",\\"name\\":\\"只读探索\\",\\"message\\":\\"子智能体已在后台开始执行，可用 ';
    const turn = {
      ...turnFixture,
      steps: [
        dispatchStep({
          resultFull: '',
          brief,
          argsText: JSON.stringify({ name: 'explore', task: '只读看一下当前根目录' }),
          status: 'ok'
        })
      ]
    };
    const { host, emitted } = await mount(turn, { subagentMode: true });
    const sr = host.querySelector('.sr')!;
    expect(sr).toBeTruthy();
    expect(sr.textContent).toContain('只读探索');
    expect(sr.textContent).toContain('只读看一下当前根目录');
    expect(sr.getAttribute('data-run-id')).toBe('r-replay');
    expect(sr.getAttribute('role')).toBe('button');
    sr.dispatchEvent(new MouseEvent('click', { bubbles: true }));
    await flush();
    expect(emitted).toEqual([['r-replay']]);
  });
});
