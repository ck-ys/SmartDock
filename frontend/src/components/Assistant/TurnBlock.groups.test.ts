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
 * 批12 折叠案1（2026-12-12）：工具组运行中也能收起；收起只留组头，组头说「正在做什么」；
 * 不再渲染组内第一条。外层 tstat / 思考 / 待办不在本测试范围（案1 明确不动）。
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
vi.mock('@/api/smartdock/assistant', () => ({
  submitFeedback: vi.fn(),
  listConversations: vi.fn(),
  listMessages: vi.fn(),
  exportAssistantReport: vi.fn(),
  listAssistantFavorites: vi.fn(),
  addAssistantFavorite: vi.fn(),
  removeAssistantFavorite: vi.fn()
}));
vi.mock('@/store/modules/user', () => ({ useUserStore: () => ({ userId: 'u-test', roles: [] }) }));
vi.mock('./mcpCatalog', () => ({ ensureMcpCatalog: vi.fn(), resetMcpCatalog: vi.fn(), mcpServerOf: () => '' }));
vi.mock('./favStore', () => ({
  initFavsStore: vi.fn(),
  initFavsScope: vi.fn(),
  reloadFavs: vi.fn(),
  useFavs: () => ({ has: () => false, add: () => false, remove: () => false })
}));

function toolStep(
  id: string,
  name: string,
  verb: string,
  status: AssistantStep['status'],
  argsText = '',
  durMs = 0
): AssistantStep {
  return {
    id,
    name,
    verb,
    argsText,
    brief: '',
    resultFull: status === 'ok' ? '{"ok":true}' : '',
    status,
    startedAt: 0,
    durMs
  };
}

function turnWithSteps(steps: AssistantStep[], phase: AssistantTurn['phase']): AssistantTurn {
  return {
    ...turnFixture,
    phase,
    thinkSegs: [],
    thinkText: '',
    steps,
    answerHtml: '',
    streamDone: phase !== 'thinking',
    toolCalls: steps.length
  };
}

async function flush(times = 10): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

let app: App | null = null;
let host: HTMLElement | null = null;

async function mount(turn: AssistantTurn): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({
    render: () => h(TurnBlock, { turn, now: Date.now(), threadId: 't-group', threadBusy: turn.phase === 'thinking' })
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

function text(root: HTMLElement): string {
  return (root.textContent ?? '').replace(/\s+/g, ' ');
}

beforeEach(() => {
  vi.clearAllMocks();
});

afterEach(() => {
  app?.unmount();
  app = null;
  if (host) host.remove();
  host = null;
});

describe('TurnBlock 工具组折叠（批12 案1）', () => {
  it('运行中默认收起：只留组头，组头显示正在做什么与项数，不渲染组内第一条', async () => {
    const root = await mount(
      turnWithSteps(
        [
          toolStep('s1', 'web_search', '联网搜索', 'ok', '{"query":"北京天气"}', 1000),
          toolStep('s2', 'read_file', '读归档', 'run', '{"path":"notes/weekly.md"}')
        ],
        'thinking'
      )
    );

    const head = root.querySelector('.tgh') as HTMLElement;
    expect(head).toBeTruthy();
    expect(head.getAttribute('aria-expanded')).toBe('false');
    expect(root.querySelectorAll('.tool')).toHaveLength(0);
    expect(text(head)).toContain('正在 读归档');
    expect(text(head)).toContain('notes/weekly.md');
    expect(text(head)).toContain('2 项');
    expect(text(head)).not.toContain('合计');
  });

  it('运行中点组头可展开明细，再点收回；展开时组头切回计数', async () => {
    const root = await mount(
      turnWithSteps(
        [
          toolStep('s1', 'web_search', '联网搜索', 'ok', '{"query":"北京天气"}', 1000),
          toolStep('s2', 'read_file', '读归档', 'run', '{"path":"notes/weekly.md"}')
        ],
        'thinking'
      )
    );

    const head = root.querySelector('.tgh') as HTMLElement;
    head.click();
    await flush();
    expect(head.getAttribute('aria-expanded')).toBe('true');
    expect(root.querySelectorAll('.tool')).toHaveLength(2);
    expect(text(head)).toContain('合计');

    head.click();
    await flush();
    expect(head.getAttribute('aria-expanded')).toBe('false');
    expect(root.querySelectorAll('.tool')).toHaveLength(0);
    expect(text(head)).toContain('正在 读归档');
  });

  it('完成后组默认收起：组头给计数与合计，点开才出现逐条明细', async () => {
    const root = await mount(
      turnWithSteps(
        [
          toolStep('s1', 'web_search', '联网搜索', 'ok', '{"query":"北京天气"}', 1000),
          toolStep('s2', 'read_file', '读归档', 'ok', '{"path":"notes/weekly.md"}', 800)
        ],
        'done'
      )
    );

    const head = root.querySelector('.tgh') as HTMLElement;
    expect(head).toBeTruthy();
    expect(root.querySelectorAll('.tool')).toHaveLength(0);
    expect(text(head)).toContain('2 项');
    expect(text(head)).toContain('合计');

    head.click();
    await flush();
    expect(root.querySelectorAll('.tool')).toHaveLength(2);
  });
});
