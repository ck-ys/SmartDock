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
 * Q9（三张板并行 ★ 案 1 / 契约 §1.5）：TurnBlock 工具步骤循环里识别 search_skill_library。
 * 结果 JSON 可解析、ok===true、items 非空 → 渲染安装确认卡并替代普通工具行；
 * 坏 JSON / 非 ok / 空清单 → 回退普通工具行、不崩。
 */
vi.mock('element-plus', async (importOriginal) => {
  const actual = await importOriginal<typeof import('element-plus')>();
  return {
    ...actual,
    ElMessage: Object.assign(vi.fn(), { success: vi.fn(), error: vi.fn(), info: vi.fn(), warning: vi.fn() }),
    ElMessageBox: { ...actual.ElMessageBox, confirm: vi.fn(() => Promise.resolve()) }
  };
});
vi.mock('@/api/smartdock/assistant/workspaceFile', () => ({
  getWorkspaceFileContent: vi.fn(),
  listWorkspaceFileVersions: vi.fn(),
  restoreWorkspaceFile: vi.fn()
}));
vi.mock('@/api/smartdock/assistant/skillLibrary', () => ({
  installAssistantSkillLibrary: vi.fn()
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

const ITEMS = [
  {
    skillId: 'prompt-weekly',
    name: '周报助手',
    description: '把待办整理成周报',
    source: 'official',
    version: '1.2.0',
    sha256: 'a'.repeat(64),
    hasScripts: false,
    requiresMcp: false,
    needsApproval: false,
    tenantId: '000000',
    tenantName: '平台默认租户',
    installMode: 'self_install'
  },
  {
    skillId: 'script-heavy',
    name: '含脚本技能',
    description: '带脚本的技能',
    source: 'official',
    version: '1.0.0',
    sha256: 'b'.repeat(64),
    hasScripts: true,
    requiresMcp: false,
    needsApproval: true,
    tenantId: '000000',
    tenantName: '平台默认租户',
    installMode: 'approval_required'
  },
  {
    skillId: 'mcp-connector',
    name: 'MCP 连接器',
    description: '连接器',
    source: 'official',
    version: '2.0.0',
    sha256: 'c'.repeat(64),
    hasScripts: false,
    requiresMcp: true,
    needsApproval: true,
    tenantId: '000000',
    tenantName: '平台默认租户',
    installMode: 'reject_direct'
  }
];
const GOOD_JSON = JSON.stringify({ ok: true, tenantId: '000000', items: ITEMS });

function step(over: Partial<AssistantStep>): AssistantStep {
  return {
    id: 'skill-step-1',
    name: 'search_skill_library',
    verb: 'search_skill_library',
    argsText: '{}',
    brief: '',
    resultFull: GOOD_JSON,
    status: 'ok',
    startedAt: 0,
    durMs: 100,
    seq: 1,
    ...over
  };
}

function makeTurn(steps: AssistantStep[]): AssistantTurn {
  return {
    ...turnFixture,
    phase: 'done',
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
        threadId: 't-skill',
        autoLoadDiffs: false
      })
  });
  app.component('el-popover', {
    name: 'ElPopover',
    setup(_props: unknown, { slots }: { slots: { default?: () => unknown } }) {
      return () => h('div', slots.default ? slots.default() : []);
    }
  });
  app.mount(host);
  await flush();
  return host;
}

function text(el: Element | null): string {
  return ((el as HTMLElement | null)?.textContent ?? '').replace(/\s+/g, ' ');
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

describe('TurnBlock 工具步骤：search_skill_library 安装确认卡', () => {
  it('好结果：渲染安装确认卡（三条候选 + 三种 installMode 动作），替代普通工具行', async () => {
    const root = await mount(
      makeTurn([step({ id: 'skill-ok', seq: 1 }), step({ id: 'normal-1', name: 'read_file', verb: '读文件', resultFull: '{}', seq: 2 })])
    );
    const card = root.querySelector('.sic');
    expect(card).toBeTruthy();
    expect(root.querySelectorAll('.sic-item').length).toBe(3);
    expect(text(card)).toContain('周报助手');
    expect(text(card)).toContain('安装 ≠ 授权执行');
    expect(card!.querySelector('.sic-item[data-mode="self_install"] .sic-act')!.textContent).toContain('安装并启用');
    expect(card!.querySelector('.sic-item[data-mode="approval_required"] .sic-act')!.textContent).toContain('生成申请');
    const rejectItem = card!.querySelector('.sic-item[data-mode="reject_direct"]')!;
    expect(rejectItem.querySelector('.sic-act')).toBeNull();
    expect(text(rejectItem as Element)).toContain('MCP / 连接器不在聊天框直装，请到技能库提交申请，由平台管理员审批');
    expect(root.querySelector('.tool[data-step-id="skill-ok"]')).toBeNull();
    expect(root.querySelector('.tool[data-step-id="normal-1"]')).toBeTruthy();
  });

  it('双层编码 JSON 也能识别并渲染卡片', async () => {
    const root = await mount(makeTurn([step({ id: 'skill-double', resultFull: JSON.stringify(GOOD_JSON) })]));
    expect(root.querySelector('.sic')).toBeTruthy();
    expect(root.querySelector('.tool[data-step-id="skill-double"]')).toBeNull();
  });

  it('坏 JSON / 非 ok / 空 items：不渲染卡片、不崩，回退普通工具行', async () => {
    const cases = [
      { id: 'skill-bad', resultFull: 'not json' },
      { id: 'skill-not-ok', resultFull: JSON.stringify({ ok: false, tenantId: '000000', items: ITEMS }) },
      { id: 'skill-empty', resultFull: JSON.stringify({ ok: true, tenantId: '000000', items: [] }) }
    ];
    for (const c of cases) {
      const root = await mount(makeTurn([step(c)]));
      expect(root.querySelector('.sic')).toBeNull();
      expect(root.querySelector(`.tool[data-step-id="${c.id}"]`)).toBeTruthy();
      app?.unmount();
      app = null;
      if (host) host.remove();
      host = null;
      document.body.innerHTML = '';
    }
  });
});
