/**
 * @vitest-environment jsdom
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import type { App } from 'vue';
import TurnBlock from './TurnBlock.vue';
import type { AssistantStep, AssistantTurn } from './useAssistant';
import { turnFixture } from '@/views/dev/galleryFixtures';

/**
 * 被挡说明卡在 TurnBlock 工具时间线里的渲染接线：
 * A / B 状态渲染说明卡（不再渲染普通工具行）；C 状态与坏 JSON 回退普通工具行；
 * 双层编码 JSON 也能识别；同回合其它工具步骤照常渲染。
 */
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
vi.mock('@/api/smartdock/assistant/blockedCapability', () => ({
  reportBlockedCapabilityNeed: vi.fn()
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
  initFavsStore: vi.fn(),
  initFavsScope: vi.fn(),
  reloadFavs: vi.fn(),
  useFavs: () => ({ has: () => false, add: () => false, remove: () => false })
}));

const A_JSON = JSON.stringify({
  ok: true,
  tool: 'report_blocked_capability',
  recorded: true,
  state: 'A',
  title: '这项需要运行环境',
  reason: '原因：运行环境还没开启（管理员还没打开运行环境）',
  outlets: ['① 换成不用脚本的做法试一试', '② 下载到本地自己做', '③ 请管理员看运行环境（没开就请开；开了不可用就请修）'],
  buttonLabel: '我需要这个能力',
  message: '已把这项需要登记给管理员。请把这三条可走的下一步告诉用户，不要用别的办法绕。'
});

const B_JSON = JSON.stringify({
  ok: true,
  tool: 'report_blocked_capability',
  recorded: true,
  state: 'B',
  title: '这项需要运行环境',
  reason: '原因：管理员已开启，但当前检测未通过（不可用）',
  outlets: ['① 换成不用脚本的做法试一试', '② 下载到本地自己做', '③ 请管理员看运行环境（没开就请开；开了不可用就请修）'],
  buttonLabel: '我需要这个能力',
  message: '已把这项需要登记给管理员。请把这三条可走的下一步告诉用户，不要用别的办法绕。'
});

const C_JSON = JSON.stringify({
  ok: true,
  tool: 'report_blocked_capability',
  recorded: false,
  state: 'C',
  title: '运行环境当前可用',
  reason: '',
  outlets: [],
  buttonLabel: '',
  message: '现在可以运行脚本，无需登记，直接使用运行脚本工具即可。'
});

function step(over: Partial<AssistantStep>): AssistantStep {
  return {
    id: 'blocked-1',
    name: 'report_blocked_capability',
    verb: 'report blocked capability',
    argsText: JSON.stringify({ need: '按公式重算销售表' }),
    brief: '',
    resultFull: A_JSON,
    status: 'ok',
    startedAt: 0,
    durMs: 100,
    seq: 2,
    ...over
  };
}

function makeTurn(steps: AssistantStep[]): AssistantTurn {
  return {
    ...turnFixture,
    phase: 'thinking',
    steps,
    thinkSegs: [],
    thinkText: '',
    thinkDone: true,
    thinkActive: false,
    durMs: 0,
    answerHtml: '',
    bufText: '',
    shownLen: 0
  };
}

let app: App | null = null;
let host: HTMLElement | null = null;

async function flush(times = 8): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

async function mount(turn: AssistantTurn): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({
    render: () =>
      h(TurnBlock, {
        turn,
        now: Date.now(),
        threadId: 't-blocked',
        autoLoadDiffs: false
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
  return host;
}

beforeEach(() => {
  vi.clearAllMocks();
});

afterEach(() => {
  app?.unmount();
  app = null;
  if (host) host.remove();
  host = null;
  document.body.innerHTML = '';
});

describe('TurnBlock 工具时间线：被挡说明卡', () => {
  it('A 状态：原地渲染说明卡（标题 / 原因 / 三条出路 / 按钮），不渲染普通工具行', async () => {
    const root = await mount(
      makeTurn([
        step({ id: 'blocked-a', seq: 2 }),
        step({ id: 'normal-1', name: 'read_file', verb: '读归档', argsText: '{}', resultFull: '{}', seq: 3 })
      ])
    );
    const card = root.querySelector('.bcap');
    expect(card).toBeTruthy();
    const text = (card!.textContent ?? '').replace(/\s+/g, ' ');
    expect(text).toContain('这项需要运行环境');
    expect(text).toContain('原因：运行环境还没开启（管理员还没打开运行环境）');
    expect(text).toContain('① 换成不用脚本的做法试一试');
    expect(text).toContain('③ 请管理员看运行环境（没开就请开；开了不可用就请修）');
    expect(card!.querySelector('.bcap-need')!.textContent).toContain('我需要这个能力');
    // 被挡步骤不再是普通工具行；同回合其它工具步骤照常
    expect(root.querySelector('.tool[data-step-id="blocked-a"]')).toBeNull();
    expect(root.querySelector('.tool[data-step-id="normal-1"]')).toBeTruthy();
  });

  it('B 状态：原因照后端原文显示', async () => {
    const root = await mount(makeTurn([step({ id: 'blocked-b', resultFull: B_JSON })]));
    const card = root.querySelector('.bcap');
    expect(card).toBeTruthy();
    expect(card!.textContent ?? '').toContain('原因：管理员已开启，但当前检测未通过（不可用）');
    expect(root.querySelector('.tool[data-step-id="blocked-b"]')).toBeNull();
  });

  it('双层编码 JSON 也能识别并渲染卡片', async () => {
    const root = await mount(makeTurn([step({ id: 'blocked-double', resultFull: JSON.stringify(A_JSON) })]));
    expect(root.querySelector('.bcap')).toBeTruthy();
    expect(root.querySelector('.tool[data-step-id="blocked-double"]')).toBeNull();
  });

  it('C 状态不渲染卡片，回退普通工具行', async () => {
    const root = await mount(makeTurn([step({ id: 'blocked-c', resultFull: C_JSON })]));
    expect(root.querySelector('.bcap')).toBeNull();
    expect(root.querySelector('.tool[data-step-id="blocked-c"]')).toBeTruthy();
  });

  it('字段缺失 / 坏 JSON 不渲染卡片、不崩，回退普通过程行（相邻工具合并成一行，点开看明细）', async () => {
    // 2026-12-20 拍板 Q1-1/Q5-1：两条相邻普通工具并成一行 .prow（默认收起），
    // 点这一行原地展开明细，明细里两条各占一行 .kid[data-step-id]（旧断言 .tgh + .tool 随结构替换）
    const root = await mount(
      makeTurn([
        step({ id: 'blocked-bad', resultFull: '{"ok":true,"state":"A","title":"缺字段"}', status: 'run' }),
        step({ id: 'blocked-raw', resultFull: 'not json', seq: 3, status: 'run' })
      ])
    );
    expect(root.querySelector('.bcap')).toBeNull();
    expect(root.querySelector('.prow-detail')).toBeNull();
    (root.querySelector('.prow') as HTMLElement).click();
    await flush();
    expect(root.querySelector('.kid[data-step-id="blocked-bad"]')).toBeTruthy();
    expect(root.querySelector('.kid[data-step-id="blocked-raw"]')).toBeTruthy();
  });
});
