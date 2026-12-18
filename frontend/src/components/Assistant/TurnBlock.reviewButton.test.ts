/**
 * @vitest-environment jsdom
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import type { App } from 'vue';
import TurnBlock from './TurnBlock.vue';
import type { AssistantStep, AssistantTurn } from './useAssistant';
import { turnFixture } from '@/views/dev/galleryFixtures';
import { filePanel } from './filePanel';

/**
 * Q1（三张板并行 ★ 案 1 / 契约 §1.1）：本轮改动摘要标题旁「审查」直达按钮。
 * 点击调用 filePanel.openReview()，不触发展开/收起；title 说明「在右栏打开审查页签」。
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

function step(name: string, result: unknown, seq = 1): AssistantStep {
  return {
    id: `${name}-${seq}`,
    name,
    verb: name,
    argsText: '',
    brief: '',
    resultFull: typeof result === 'string' ? result : JSON.stringify(result),
    status: 'ok',
    startedAt: 0,
    durMs: 1,
    seq
  };
}

function makeTurn(): AssistantTurn {
  return {
    ...turnFixture,
    phase: 'done',
    steps: [
      step('write_file', { ok: true, path: 'notes/weekly-report.md', version: 2, lines: 10, bytes: 100, modifiedAt: 1 }, 1),
      step('write_file', { ok: true, path: 'notes/meeting.md', version: 1, lines: 3, bytes: 30, modifiedAt: 2 }, 2)
    ],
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
let openReviewSpy: ReturnType<typeof vi.fn<() => void>>;
const originalOpenReview = (filePanel as unknown as { openReview?: () => void }).openReview;

async function flush(times = 8): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

async function mount(): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({
    render: () => h(TurnBlock, { turn: makeTurn(), now: Date.now(), threadId: 't-review', autoLoadDiffs: false })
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

beforeEach(() => {
  vi.clearAllMocks();
  openReviewSpy = vi.fn<() => void>();
  (filePanel as unknown as { openReview?: () => void }).openReview = openReviewSpy;
});

afterEach(() => {
  app?.unmount();
  app = null;
  if (host) host.remove();
  host = null;
  document.body.innerHTML = '';
  if (originalOpenReview) {
    (filePanel as unknown as { openReview?: () => void }).openReview = originalOpenReview;
  } else {
    delete (filePanel as unknown as { openReview?: () => void }).openReview;
  }
});

describe('TurnBlock 本轮改动摘要：审查直达', () => {
  it('标题旁有「审查」按钮（title 说明在右栏打开审查页签）；点击只调 openReview，不展开/收起', async () => {
    const root = await mount();
    const btn = root.querySelector('.tfc-review') as HTMLButtonElement;
    expect(btn).toBeTruthy();
    expect(btn.textContent).toContain('审查');
    expect(btn.getAttribute('title')).toBe('在右栏打开审查页签');
    expect(root.querySelector('.tfc-list')).toBeNull();

    btn.click();
    await flush();
    expect(openReviewSpy).toHaveBeenCalledTimes(1);
    expect(root.querySelector('.tfc-list')).toBeNull();

    (root.querySelector('.tfc-head') as HTMLButtonElement).click();
    await flush();
    expect(root.querySelector('.tfc-list')).toBeTruthy();
    expect(root.querySelector('.tfc-review')).toBeTruthy();
  });
});
