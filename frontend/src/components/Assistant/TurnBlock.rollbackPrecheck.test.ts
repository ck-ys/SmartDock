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
 * Q4（三张板并行 ★ 案 1 / 契约 §1.6）：回滚先只读预检、再执行。
 * 三组夹具（全安全 / 含外部修改 / 含改名移动）分别断言：三组分类、确认按钮禁用、
 * restoreWorkspaceFile 写入次数 = 1 / 0 / 0；取消后提示「已整批取消，未写入任何文件」。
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

import { ElMessage } from 'element-plus';
import { getWorkspaceFileContent, listWorkspaceFileVersions, restoreWorkspaceFile } from '@/api/smartdock/assistant/workspaceFile';
import { filePanel } from './filePanel';

const contentMock = getWorkspaceFileContent as unknown as ReturnType<typeof vi.fn>;
const versionsMock = listWorkspaceFileVersions as unknown as ReturnType<typeof vi.fn>;
const restoreMock = restoreWorkspaceFile as unknown as ReturnType<typeof vi.fn>;
const infoMock = (ElMessage as unknown as { info: ReturnType<typeof vi.fn> }).info;

function step(name: string, result: unknown, status: AssistantStep['status'] = 'ok', seq = 1): AssistantStep {
  return {
    id: `${name}-${status}-${seq}`,
    name,
    verb: name,
    argsText: '',
    brief: '',
    resultFull: typeof result === 'string' ? result : JSON.stringify(result),
    status,
    startedAt: 0,
    durMs: 1,
    seq
  };
}

function writeFile(path: string, version?: number, lines = 10): Record<string, unknown> {
  return { ok: true, path, name: path.split('/').pop(), bytes: 100, lines, version, modifiedAt: Date.now(), message: '已写入' };
}

/** 3 个改动文件夹具：weekly-report（旧文件，本轮写 2 次）+ meeting（本轮新建，已忽略） */
function turnWithFiles(opts: { weeklyLast?: number } = {}): AssistantTurn {
  const last = opts.weeklyLast ?? 3;
  return {
    ...turnFixture,
    phase: 'done',
    steps: [
      step('write_file', writeFile('notes/weekly-report.md', 2, 38), 'ok', 1),
      step('edit_file', writeFile('notes/weekly-report.md', last, 42), 'ok', 2),
      step('write_file', writeFile('notes/meeting.md', 1, 3), 'ok', 3)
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

/** 夹具 2 用：weekly-report 被外部改过 + plan 可安全 + meeting 新建（验证「有一个不安全也整批不写」） */
function turnWithExternalAndSafe(): AssistantTurn {
  return {
    ...turnFixture,
    phase: 'done',
    steps: [
      step('write_file', writeFile('notes/weekly-report.md', 2, 38), 'ok', 1),
      step('edit_file', writeFile('notes/weekly-report.md', 3, 42), 'ok', 2),
      step('write_file', writeFile('notes/plan.md', 2, 12), 'ok', 3),
      step('write_file', writeFile('notes/meeting.md', 1, 3), 'ok', 4)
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

async function flush(times = 16): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

let app: App | null = null;
let host: HTMLElement | null = null;

async function mount(turn: AssistantTurn, opts: { threadBusy?: boolean } = {}): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({
    render: () =>
      h(TurnBlock, {
        turn,
        now: Date.now(),
        threadId: 't-rb',
        autoLoadDiffs: false,
        threadBusy: opts.threadBusy ?? false
      })
  });
  app.component('el-popover', {
    name: 'ElPopover',
    setup(_props: { slots?: { default?: () => unknown } }, { slots }: { slots: { default?: () => unknown } }) {
      return () => h('div', slots.default ? slots.default() : []);
    }
  });
  app.mount(host);
  await flush();
  return host;
}

async function openRollbackDialog(root: HTMLElement): Promise<void> {
  (root.querySelector('.tfc-head') as HTMLElement).click();
  await flush();
  (root.querySelector('.tfc-rollback') as HTMLButtonElement).click();
  await flush(24);
}

function text(el: Element | Document | null): string {
  return ((el as HTMLElement | null)?.textContent ?? '').replace(/\s+/g, ' ');
}

beforeEach(() => {
  vi.clearAllMocks();
  contentMock.mockResolvedValue({ content: 'a\nb', lines: 2, truncated: false });
  versionsMock.mockResolvedValue([{ version: 1 }, { version: 2 }, { version: 3 }]);
  restoreMock.mockResolvedValue({});
});

afterEach(() => {
  app?.unmount();
  app = null;
  if (host) host.remove();
  host = null;
  document.body.innerHTML = '';
  const state = filePanel.state as unknown as { blockedPaths?: Record<string, string> };
  state.blockedPaths = {};
});

describe('T-回滚预检弹窗（三组夹具）', () => {
  it('夹具 1 全安全：三组分类正确、确认按钮可点、写入 1 次（带基线版与期望当前版）', async () => {
    versionsMock.mockImplementation(async (_threadId: string, path: string) =>
      path === 'notes/weekly-report.md' ? [{ version: 1 }, { version: 2 }, { version: 3 }] : [{ version: 1 }]
    );
    const root = await mount(turnWithFiles());
    await openRollbackDialog(root);

    const safe = document.querySelector('.rpd-sec.is-safe');
    const unsafe = document.querySelector('.rpd-sec.is-unsafe');
    const ignored = document.querySelector('.rpd-sec.is-ignored');
    expect(safe).toBeTruthy();
    expect(text(safe)).toContain('notes/weekly-report.md');
    expect(text(safe)).toContain('本轮写入 2 次');
    expect(unsafe).toBeNull();
    expect(ignored).toBeTruthy();
    expect(text(ignored)).toContain('notes/meeting.md');
    expect(text(ignored)).toContain('不会随回滚删除');

    const confirm = document.querySelector('.rpd-confirm') as HTMLButtonElement;
    expect(confirm).toBeTruthy();
    expect(confirm.disabled).toBe(false);
    expect(restoreMock).toHaveBeenCalledTimes(0);

    confirm.click();
    await flush(24);
    expect(restoreMock).toHaveBeenCalledTimes(1);
    expect(restoreMock).toHaveBeenCalledWith('t-rb', 'notes/weekly-report.md', 1, 3);
    expect(document.querySelector('.rpd-scrim')).toBeNull();
    expect(text(root)).toContain('已回滚');
  });

  it('夹具 2 含外部修改：本轮之后又改了 1 版 → 确认按钮禁用、未写入任何文件、写入 0 次；取消不发写请求', async () => {
    const root = await mount(turnWithExternalAndSafe());
    versionsMock.mockImplementation(async (_threadId: string, path: string) => {
      if (path === 'notes/weekly-report.md') {
        return [{ version: 1 }, { version: 2 }, { version: 3 }, { version: 4 }];
      }
      if (path === 'notes/plan.md') {
        return [{ version: 1 }, { version: 2 }];
      }
      return [{ version: 1 }];
    });
    await openRollbackDialog(root);

    const safe = document.querySelector('.rpd-sec.is-safe');
    expect(safe).toBeTruthy();
    expect(text(safe)).toContain('notes/plan.md');
    const unsafe = document.querySelector('.rpd-sec.is-unsafe');
    expect(unsafe).toBeTruthy();
    expect(text(unsafe)).toContain('notes/weekly-report.md');
    expect(text(unsafe)).toContain('本轮之后又改了 1 版');
    expect(text(unsafe)).toContain('本轮写入 2 次');
    expect(text(document.querySelector('.rpd-warn'))).toContain('未写入任何文件');

    const confirm = document.querySelector('.rpd-confirm') as HTMLButtonElement;
    expect(confirm.disabled).toBe(true);
    confirm.click();
    await flush();
    expect(restoreMock).toHaveBeenCalledTimes(0);

    (document.querySelector('.rpd-cancel') as HTMLButtonElement).click();
    await flush();
    expect(restoreMock).toHaveBeenCalledTimes(0);
    expect(infoMock).toHaveBeenCalledWith('已整批取消，未写入任何文件');
    expect(document.querySelector('.rpd-scrim')).toBeNull();
  });

  it('夹具 3 含改名/移动（blockedPaths）：原因原样显示 → 确认禁用、未写入任何文件、写入 0 次', async () => {
    (filePanel.state as unknown as { blockedPaths?: Record<string, string> }).blockedPaths = {
      'notes/weekly-report.md': '已改名为 归档/周报.md，无法回滚'
    };
    const root = await mount(turnWithFiles());
    await openRollbackDialog(root);

    const unsafe = document.querySelector('.rpd-sec.is-unsafe');
    expect(unsafe).toBeTruthy();
    expect(text(unsafe)).toContain('已改名为 归档/周报.md，无法回滚');
    expect(document.querySelector('.rpd-sec.is-safe')).toBeNull();
    expect(text(document.querySelector('.rpd-warn'))).toContain('未写入任何文件');
    expect((document.querySelector('.rpd-confirm') as HTMLButtonElement).disabled).toBe(true);
    expect(restoreMock).toHaveBeenCalledTimes(0);
    // 被改名/移动的原路径不调版本接口（原因优先，避免查不到版本盖掉人话原因）
    expect(versionsMock).not.toHaveBeenCalled();
  });

  it('预检加载中显示加载态、确认禁用；回滚进行中/非终态/threadBusy 守卫仍在', async () => {
    let resolveVersions!: (v: Array<{ version: number }>) => void;
    versionsMock.mockImplementation(
      () =>
        new Promise((resolve) => {
          resolveVersions = resolve;
        })
    );
    const root = await mount(turnWithFiles());
    (root.querySelector('.tfc-head') as HTMLElement).click();
    await flush();
    (root.querySelector('.tfc-rollback') as HTMLButtonElement).click();
    await flush(4);
    expect(document.querySelector('.rpd-state')).toBeTruthy();
    expect(text(document.querySelector('.rpd-state'))).toContain('正在检查');
    expect((document.querySelector('.rpd-confirm') as HTMLButtonElement).disabled).toBe(true);
    resolveVersions([{ version: 1 }, { version: 2 }, { version: 3 }]);
    await flush(20);
    expect(document.querySelector('.rpd-sec.is-safe')).toBeTruthy();

    // threadBusy 时回滚按钮禁用
    app?.unmount();
    app = null;
    if (host) host.remove();
    host = null;
    document.body.innerHTML = '';
    versionsMock.mockResolvedValue([{ version: 1 }, { version: 2 }, { version: 3 }]);
    const busyRoot = await mount(turnWithFiles(), { threadBusy: true });
    (busyRoot.querySelector('.tfc-head') as HTMLElement).click();
    await flush();
    expect((busyRoot.querySelector('.tfc-rollback') as HTMLButtonElement).disabled).toBe(true);
  });
});
