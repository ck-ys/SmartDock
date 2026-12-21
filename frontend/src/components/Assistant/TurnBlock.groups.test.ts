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
 * 过程行合并（2026-12-20 拍板 Q1-1/Q5-1/Q6-1/Q7-1，取代批12「组头 .tgh + 组内 .tool」结构）：
 * - 相邻普通工具 ≥2 并成一行 .prow，默认收起只留这一行；
 * - 运行中未展开：行头换成当前步骤写法（无「已」、无「· N 项」）；
 * - 点这一行 1 次原地展开明细 .prow-detail，明细里每步一行 .kid；
 * - 完成后行头是统计文案「已查阅 N 项…」，不再有旧「合计」字样。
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
    textSegs: [],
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

describe('TurnBlock 过程行合并与展开（2026-12-20 拍板）', () => {
  it('运行中默认收起：只留一行 .prow，行头换成当前步骤写法（无「已」、无「· N 项」），不渲染明细', async () => {
    const root = await mount(
      turnWithSteps(
        [
          toolStep('s1', 'web_search', '联网搜索', 'ok', '{"query":"北京天气"}', 1000),
          toolStep('s2', 'read_file', '读归档', 'run', '{"path":"notes/weekly.md"}')
        ],
        'thinking'
      )
    );

    const head = root.querySelector('.prow') as HTMLElement;
    expect(head).toBeTruthy();
    expect(head.getAttribute('aria-expanded')).toBe('false');
    expect(root.querySelector('.prow-detail')).toBeNull();
    expect(root.querySelectorAll('.kid')).toHaveLength(0);
    expect(text(head)).toContain('读取 notes/weekly.md');
    expect(text(head)).not.toContain('已读取');
    expect(text(head)).not.toContain('项');
    expect(text(head)).not.toContain('合计');
  });

  it('运行中点这一行 1 次展开明细，再点收回；展开时行头切回统计文案（去「已」）', async () => {
    const root = await mount(
      turnWithSteps(
        [
          toolStep('s1', 'web_search', '联网搜索', 'ok', '{"query":"北京天气"}', 1000),
          toolStep('s2', 'read_file', '读归档', 'run', '{"path":"notes/weekly.md"}')
        ],
        'thinking'
      )
    );

    const head = root.querySelector('.prow') as HTMLElement;
    head.click();
    await flush();
    expect(head.getAttribute('aria-expanded')).toBe('true');
    expect(root.querySelectorAll('.kid')).toHaveLength(2);
    expect(text(head)).toContain('查阅 2 项');
    expect(text(head)).not.toContain('已查阅');

    head.click();
    await flush();
    expect(head.getAttribute('aria-expanded')).toBe('false');
    expect(root.querySelectorAll('.kid')).toHaveLength(0);
    expect(text(head)).toContain('读取 notes/weekly.md');
  });

  it('完成后默认收起：行头给 ZCode 统计文案，点开才出现逐条明细', async () => {
    const root = await mount(
      turnWithSteps(
        [
          toolStep('s1', 'web_search', '联网搜索', 'ok', '{"query":"北京天气"}', 1000),
          toolStep('s2', 'read_file', '读归档', 'ok', '{"path":"notes/weekly.md"}', 800)
        ],
        'done'
      )
    );

    const head = root.querySelector('.prow') as HTMLElement;
    expect(head).toBeTruthy();
    expect(root.querySelector('.prow-detail')).toBeNull();
    expect(text(head)).toContain('已查阅 2 项');
    expect(text(head)).not.toContain('合计');

    head.click();
    await flush();
    expect(root.querySelectorAll('.kid')).toHaveLength(2);
  });
});
