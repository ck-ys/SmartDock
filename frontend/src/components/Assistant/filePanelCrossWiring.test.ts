/**
 * @vitest-environment jsdom
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createApp, h, nextTick } from 'vue';
import type { App } from 'vue';
import TurnBlock from './TurnBlock.vue';
import FilePanel from './FilePanel.vue';
import type { AssistantStep, AssistantTurn } from './useAssistant';
import { turnFixture } from '@/views/dev/galleryFixtures';
import { filePanel } from './filePanel';
import type { ReviewTurnLike } from './reviewGroups';
import type { WorkspaceDirVo, WorkspaceFileVo, WorkspaceTrashItemVo } from '@/api/smartdock/assistant/workspaceFile';

/**
 * 大批次 2 跨组件真实接线（B2-TEST）：
 * - AssistantWorkspace 两个 <file-panel> 各自都传 :busy="state.sending"（不是只看出现次数）；
 * - TurnBlock 点「审查」→ 同一个 filePanel 单例 → FilePanel 切到审查页签、范围=本轮改动
 *   （面板已挂载 / 面板未挂载后挂载两种时序都走真实组件，不用 spy 替换 openReview）；
 * - FilePanel 里真实跑一次重命名 / 删除 → blockedPaths 出现原路径 → TurnBlock 回滚预检把它归
 *   「不能安全撤销」，弹窗里原因与契约 §1.1 逐字一致，确认按钮禁用且 0 次 restore。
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
  restoreWorkspaceFile: vi.fn(),
  listWorkspaceFilesWithDirs: vi.fn(),
  listWorkspaceFiles: vi.fn(),
  listWorkspaceTrash: vi.fn(),
  mkdirWorkspaceFolder: vi.fn(),
  renameWorkspaceFile: vi.fn(),
  moveWorkspaceFile: vi.fn(),
  deleteWorkspaceFile: vi.fn(),
  restoreWorkspaceTrash: vi.fn(),
  downloadWorkspaceFile: vi.fn(),
  getWorkspaceDocInfo: vi.fn()
}));
vi.mock('@/api/smartdock/assistant/conversion', () => ({
  listConversionTasks: vi.fn(async () => []),
  retryConversion: vi.fn(async () => ({}))
}));
vi.mock('@/api/smartdock/assistant/runtime', () => ({
  getSandboxMemberStatus: vi.fn()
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

import {
  getWorkspaceFileContent,
  getWorkspaceDocInfo,
  listWorkspaceFileVersions,
  listWorkspaceFilesWithDirs,
  listWorkspaceTrash,
  renameWorkspaceFile,
  deleteWorkspaceFile,
  restoreWorkspaceFile
} from '@/api/smartdock/assistant/workspaceFile';
import { getSandboxMemberStatus } from '@/api/smartdock/assistant/runtime';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const WORKSPACE = fs.readFileSync(path.join(HERE, 'AssistantWorkspace.vue'), 'utf8');

const dirsMock = listWorkspaceFilesWithDirs as unknown as ReturnType<typeof vi.fn>;
const trashMock = listWorkspaceTrash as unknown as ReturnType<typeof vi.fn>;
const renameMock = renameWorkspaceFile as unknown as ReturnType<typeof vi.fn>;
const deleteMock = deleteWorkspaceFile as unknown as ReturnType<typeof vi.fn>;
const restoreMock = restoreWorkspaceFile as unknown as ReturnType<typeof vi.fn>;
const versionsMock = listWorkspaceFileVersions as unknown as ReturnType<typeof vi.fn>;
const contentMock = getWorkspaceFileContent as unknown as ReturnType<typeof vi.fn>;
const docInfoMock = getWorkspaceDocInfo as unknown as ReturnType<typeof vi.fn>;
const sandboxMock = getSandboxMemberStatus as unknown as ReturnType<typeof vi.fn>;

let currentFiles: WorkspaceFileVo[] = [];
let currentDirs: WorkspaceDirVo[] = [];
let app: App | null = null;
let host: HTMLElement | null = null;

function file(path: string, version = 1): WorkspaceFileVo {
  return {
    path,
    name: path.split('/').pop() ?? path,
    ext: path.split('.').pop() ?? 'md',
    bytes: 100,
    lines: 2,
    version,
    modifiedAt: 1
  };
}

function dir(path: string): WorkspaceDirVo {
  return { path, files: 1, dirs: 0, createdByAssistant: false, createdAt: '1' };
}

function listVo(files: WorkspaceFileVo[], dirs: WorkspaceDirVo[] = []) {
  return { files: files.slice(), dirs: dirs.slice() };
}

function trashItem(partial: Partial<WorkspaceTrashItemVo> = {}): WorkspaceTrashItemVo {
  const now = Date.now();
  return {
    trashId: 'tr-cross-1',
    originalPath: 'notes/a.md',
    name: 'a.md',
    isDir: false,
    sizeBytes: 1200,
    deletedAt: now - 1000,
    expiresAt: now + 10 * 24 * 60 * 60 * 1000,
    ...partial
  };
}

function step(name: string, result: unknown, seq = 1, status: AssistantStep['status'] = 'ok'): AssistantStep {
  return {
    id: `${name}-${seq}`,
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

function writeFile(path: string, version: number, lines = 10): Record<string, unknown> {
  return {
    ok: true,
    path,
    name: path.split('/').pop(),
    bytes: 100,
    lines,
    version,
    modifiedAt: Date.now(),
    message: '已写入'
  };
}

/** 一轮改过旧文件的回合：同一路径写两次（version 2 → 3），回滚预检会按旧文件处理 */
function turnWithExisting(path: string): AssistantTurn {
  return {
    ...turnFixture,
    phase: 'done',
    steps: [
      step('write_file', writeFile(path, 2, 38), 1),
      step('edit_file', writeFile(path, 3, 42), 2)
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

function turnWithCreated(): AssistantTurn {
  return {
    ...turnFixture,
    phase: 'done',
    steps: [step('write_file', writeFile('notes/meeting.md', 1, 3), 1)],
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

function flush(times = 20): Promise<void> {
  return (async () => {
    for (let i = 0; i < times; i++) {
      await Promise.resolve();
      await nextTick();
    }
  })();
}

function text(el: Element | Document | null): string {
  return ((el as HTMLElement | null)?.textContent ?? '').replace(/\s+/g, ' ');
}

async function openPanelWithFiles(threadId: string, files: WorkspaceFileVo[], dirs: WorkspaceDirVo[] = []): Promise<void> {
  currentFiles = files.slice();
  currentDirs = dirs.slice();
  filePanel.setThread(null);
  filePanel.setThread(threadId);
  await filePanel.refreshList();
  filePanel.setFiles(currentFiles.slice());
  filePanel.openList();
}

async function mountSingle(component: unknown, props: Record<string, unknown>): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({ render: () => h(component as never, props) });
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

function unmountSingle(): void {
  app?.unmount();
  app = null;
  if (host) host.remove();
  host = null;
  document.body.innerHTML = '';
}

async function mountTurnAndPanel(turn: AssistantTurn): Promise<{ turnHost: HTMLElement; panelHost: HTMLElement }> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({
    render: () =>
      h('div', [
        h('div', { class: 'turn-slot' }, [
          h(TurnBlock, {
            turn,
            now: Date.now(),
            threadId: filePanel.state.threadId ?? 't-cross',
            autoLoadDiffs: false,
            threadBusy: false
          })
        ]),
        h('div', { class: 'panel-slot' }, [h(FilePanel, { turns: [turn] as unknown as ReviewTurnLike[], resizable: false })])
      ])
  });
  app.component('el-popover', {
    name: 'ElPopover',
    setup(_props: unknown, { slots }: { slots: { default?: () => unknown } }) {
      return () => h('div', slots.default ? slots.default() : []);
    }
  });
  app.mount(host);
  await flush();
  return {
    turnHost: host.querySelector('.turn-slot') as HTMLElement,
    panelHost: host.querySelector('.panel-slot') as HTMLElement
  };
}

function rowFor(root: HTMLElement, label: string): HTMLElement {
  const rows = Array.from(root.querySelectorAll<HTMLElement>('.fp-row, .fp-dirrow'));
  const row = rows.find((r) => (r.textContent ?? '').includes(label));
  expect(row, `找不到含「${label}」的行`).toBeTruthy();
  return row!;
}

async function openRowMenu(root: HTMLElement, label: string): Promise<HTMLElement> {
  const row = rowFor(root, label);
  (row.querySelector('.fp-rowbtn') as HTMLElement).click();
  await flush(3);
  return row;
}

async function clickMenu(root: HTMLElement, label: string, item: string): Promise<void> {
  const row = await openRowMenu(root, label);
  const btn = Array.from(row.querySelectorAll<HTMLButtonElement>('.fp-rowmenu .fp-mi')).find((b) =>
    (b.textContent ?? '').trim().includes(item)
  );
  expect(btn, `行菜单里找不到「${item}」`).toBeTruthy();
  (btn as HTMLButtonElement).click();
  await flush();
}

async function submitOrgForm(root: HTMLElement, value: string): Promise<void> {
  const input = root.querySelector('.fp-orginput') as HTMLInputElement;
  expect(input, '找不到整理输入框').not.toBeNull();
  input.value = value;
  input.dispatchEvent(new Event('input'));
  await flush(2);
  const form = root.querySelector('.fp-orgform') as HTMLFormElement;
  expect(form, '找不到整理表单').not.toBeNull();
  form.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
  await flush();
}

async function openRollbackDialog(turnHost: HTMLElement): Promise<void> {
  (turnHost.querySelector('.tfc-head') as HTMLElement).click();
  await flush();
  (turnHost.querySelector('.tfc-rollback') as HTMLButtonElement).click();
  await flush(30);
}

function reviewTabActive(panelHost: HTMLElement): boolean {
  return (panelHost.querySelector('.fp-wtab.on')?.textContent ?? '').includes('审查');
}

function reviewScopePressed(panelHost: HTMLElement, label: string): string | null {
  const btn = Array.from(panelHost.querySelectorAll<HTMLButtonElement>('.fp-rseg')).find((b) =>
    (b.textContent ?? '').includes(label)
  );
  return btn?.getAttribute('aria-pressed') ?? null;
}

beforeEach(() => {
  unmountSingle();
  filePanel.close();
  filePanel.clear();
  filePanel.setThread(null);
  currentFiles = [];
  currentDirs = [];
  for (const m of [
    dirsMock,
    trashMock,
    renameMock,
    deleteMock,
    restoreMock,
    versionsMock,
    contentMock,
    docInfoMock,
    sandboxMock
  ]) {
    m.mockReset();
  }
  dirsMock.mockImplementation(async () => listVo(currentFiles, currentDirs));
  trashMock.mockResolvedValue([]);
  versionsMock.mockResolvedValue([{ version: 1 }, { version: 2 }, { version: 3 }]);
  contentMock.mockResolvedValue({ content: 'a\nb', lines: 2, truncated: false });
  docInfoMock.mockResolvedValue(null);
  sandboxMock.mockResolvedValue(null);
  filePanel.registerLoaders({ list: async () => currentFiles.slice() });
});

afterEach(() => {
  unmountSingle();
  document.body.innerHTML = '';
});

describe('AssistantWorkspace：两个 <file-panel> 都传 :busy="state.sending"', () => {
  it('逐标签断言：宽屏常驻栏与窄屏抽屉两个 <file-panel> 各自带 :busy="state.sending"', () => {
    const tags = WORKSPACE.match(/<file-panel\b[^>]*\/>/g) ?? [];
    expect(tags).toHaveLength(2);
    for (const tag of tags) {
      expect(tag).toContain(':busy="state.sending"');
      expect(tag).toContain(':turns="state.turns"');
    }
    expect(tags[0]).not.toContain(':resizable="false"');
    expect(tags[1]).toContain(':resizable="false"');
    expect(WORKSPACE).toContain('<div v-if="fpWide && filePanel.state.open" class="fp-host">');
    const drawerAt = WORKSPACE.indexOf('<el-drawer');
    const firstTagAt = WORKSPACE.indexOf(tags[0]);
    const secondTagAt = WORKSPACE.indexOf(tags[1]);
    expect(drawerAt).toBeGreaterThan(firstTagAt);
    expect(secondTagAt).toBeGreaterThan(drawerAt);
  });
});

describe('TurnBlock 点「审查」→ FilePanel 真实接线（共享 filePanel 单例）', () => {
  it('面板已挂载：点 TurnBlock 的审查按钮 → FilePanel 切到审查页签并回到「本轮改动」，列表显示本轮文件', async () => {
    await openPanelWithFiles('t-cross-review', [file('notes/weekly-report.md')], [dir('notes')]);
    const turn = turnWithExisting('notes/weekly-report.md');
    const tickBefore = filePanel.state.reviewTick;
    const { turnHost, panelHost } = await mountTurnAndPanel(turn);

    // 面板初始在文件页签
    expect(panelHost.querySelector('.fp-wtab.on')?.textContent ?? '').toContain('文件');
    // 先把面板切到审查页签 + 全部回合，证明随后由 TurnBlock 触发的 openReview 会把范围拉回本轮
    const reviewTab = Array.from(panelHost.querySelectorAll<HTMLButtonElement>('.fp-wtab')).find((b) =>
      (b.textContent ?? '').includes('审查')
    ) as HTMLButtonElement;
    reviewTab.click();
    await flush();
    const allBtn = Array.from(panelHost.querySelectorAll<HTMLButtonElement>('.fp-rseg')).find((b) =>
      (b.textContent ?? '').includes('全部回合')
    ) as HTMLButtonElement;
    allBtn.click();
    await flush();
    expect(reviewScopePressed(panelHost, '全部回合')).toBe('true');

    const reviewBtn = turnHost.querySelector('.tfc-review') as HTMLButtonElement;
    expect(reviewBtn).toBeTruthy();
    reviewBtn.click();
    await flush();

    expect(filePanel.state.reviewTick).toBe(tickBefore + 1);
    expect(filePanel.state.open).toBe(true);
    expect(reviewTabActive(panelHost)).toBe(true);
    expect(reviewScopePressed(panelHost, '本轮改动')).toBe('true');
    expect(panelHost.querySelector('.fp-rlist')?.textContent ?? '').toContain('notes/weekly-report.md');
    expect(panelHost.querySelectorAll('.fp-rrow').length).toBeGreaterThan(0);
  });

  it('面板未挂载：先点 TurnBlock 的审查按钮，随后才挂载 FilePanel 也能直达审查「本轮改动」', async () => {
    await openPanelWithFiles('t-cross-later', [file('notes/weekly-report.md')], [dir('notes')]);
    const turn = turnWithExisting('notes/weekly-report.md');
    filePanel.close();
    expect(filePanel.state.open).toBe(false);
    const tickBefore = filePanel.state.reviewTick;

    const turnHost = await mountSingle(TurnBlock, {
      turn,
      now: Date.now(),
      threadId: 't-cross-later',
      autoLoadDiffs: false,
      threadBusy: false
    });
    (turnHost.querySelector('.tfc-review') as HTMLButtonElement).click();
    await flush();

    expect(filePanel.state.open).toBe(true);
    expect(filePanel.state.mode).toBe('list');
    expect(filePanel.state.reviewTick).toBe(tickBefore + 1);

    unmountSingle();
    const panelHost = await mountSingle(FilePanel, {
      turns: [turn] as unknown as ReviewTurnLike[],
      resizable: false
    });
    await flush();

    expect(reviewTabActive(panelHost)).toBe(true);
    expect(reviewScopePressed(panelHost, '本轮改动')).toBe('true');
    expect(panelHost.querySelector('.fp-rlist')?.textContent ?? '').toContain('notes/weekly-report.md');
  });
});

describe('FilePanel 整理 → blockedPaths → TurnBlock 回滚预检', () => {
  it('重命名：blockedPaths 写入「已改名为 …，无法回滚」；同会话 setThread 不清；TurnBlock 预检归不能安全撤销且原因逐字一致、0 次 restore', async () => {
    await openPanelWithFiles('t-cross-rename', [file('notes/weekly-report.md')], [dir('notes')]);
    const panelHost = await mountSingle(FilePanel, { turns: [], resizable: false });

    renameMock.mockImplementation(async (_threadId: string, _path: string, newName: string) => {
      currentFiles = [file(`notes/${newName}`)];
      return listVo(currentFiles, [dir('notes')]);
    });
    await clickMenu(panelHost, 'weekly-report.md', '重命名');
    await submitOrgForm(panelHost, 'weekly.md');

    expect(renameMock).toHaveBeenCalledWith('t-cross-rename', 'notes/weekly-report.md', 'weekly.md');
    expect(filePanel.state.blockedPaths).toEqual({
      'notes/weekly-report.md': '已改名为 notes/weekly.md，无法回滚'
    });
    // 席位口径：同一会话重复 setThread 不清空，避免同会话重设时丢掉无法回滚记录
    filePanel.setThread('t-cross-rename');
    expect(filePanel.state.blockedPaths['notes/weekly-report.md']).toBe('已改名为 notes/weekly.md，无法回滚');

    unmountSingle();
    const turn = turnWithExisting('notes/weekly-report.md');
    const turnHost = await mountSingle(TurnBlock, {
      turn,
      now: Date.now(),
      threadId: 't-cross-rename',
      autoLoadDiffs: false,
      threadBusy: false
    });
    await openRollbackDialog(turnHost);

    const unsafe = document.querySelector('.rpd-sec.is-unsafe');
    expect(unsafe).toBeTruthy();
    expect(text(unsafe)).toContain('notes/weekly-report.md');
    expect(text(unsafe)).toContain('已改名为 notes/weekly.md，无法回滚');
    expect(document.querySelector('.rpd-sec.is-safe')).toBeNull();
    expect(text(document.querySelector('.rpd-warn'))).toContain('未写入任何文件');
    expect((document.querySelector('.rpd-confirm') as HTMLButtonElement).disabled).toBe(true);
    expect(restoreMock).toHaveBeenCalledTimes(0);
    // 被整理过的原路径不查版本接口（原因优先，避免查不到版本把原因盖掉）
    expect(versionsMock).not.toHaveBeenCalled();
  });

  it('删除：blockedPaths 写入「已删除（回收站），无法回滚」；TurnBlock 预检归不能安全撤销且原因逐字一致、0 次 restore', async () => {
    await openPanelWithFiles('t-cross-delete', [file('notes/a.md')], [dir('notes')]);
    const panelHost = await mountSingle(FilePanel, { turns: [], resizable: false });

    deleteMock.mockImplementation(async () => {
      currentFiles = [];
      return trashItem();
    });
    await clickMenu(panelHost, 'a.md', '删除');
    const confirm = panelHost.querySelector('.fp-delconfirm') as HTMLElement;
    expect(confirm).not.toBeNull();
    (confirm.querySelector('.fp-del-ok') as HTMLButtonElement).click();
    await flush();

    expect(deleteMock).toHaveBeenCalledWith('t-cross-delete', 'notes/a.md');
    expect(filePanel.state.blockedPaths).toEqual({ 'notes/a.md': '已删除（回收站），无法回滚' });

    unmountSingle();
    const turn = turnWithExisting('notes/a.md');
    const turnHost = await mountSingle(TurnBlock, {
      turn,
      now: Date.now(),
      threadId: 't-cross-delete',
      autoLoadDiffs: false,
      threadBusy: false
    });
    await openRollbackDialog(turnHost);

    const unsafe = document.querySelector('.rpd-sec.is-unsafe');
    expect(unsafe).toBeTruthy();
    expect(text(unsafe)).toContain('notes/a.md');
    expect(text(unsafe)).toContain('已删除（回收站），无法回滚');
    expect(document.querySelector('.rpd-sec.is-safe')).toBeNull();
    expect(text(document.querySelector('.rpd-warn'))).toContain('未写入任何文件');
    expect((document.querySelector('.rpd-confirm') as HTMLButtonElement).disabled).toBe(true);
    expect(restoreMock).toHaveBeenCalledTimes(0);
    expect(versionsMock).not.toHaveBeenCalled();
  });

  it('对照：同一回合如果没被整理过，预检仍归可安全撤销（证明上面的不能安全撤销来自 blockedPaths 而不是夹具本身）', async () => {
    await openPanelWithFiles('t-cross-clean', [file('notes/weekly-report.md')], [dir('notes')]);
    expect(filePanel.state.blockedPaths).toEqual({});
    const turn = turnWithExisting('notes/weekly-report.md');
    const turnHost = await mountSingle(TurnBlock, {
      turn,
      now: Date.now(),
      threadId: 't-cross-clean',
      autoLoadDiffs: false,
      threadBusy: false
    });
    await openRollbackDialog(turnHost);

    const safe = document.querySelector('.rpd-sec.is-safe');
    expect(safe).toBeTruthy();
    expect(text(safe)).toContain('notes/weekly-report.md');
    expect(document.querySelector('.rpd-sec.is-unsafe')).toBeNull();
    expect((document.querySelector('.rpd-confirm') as HTMLButtonElement).disabled).toBe(false);
    expect(restoreMock).toHaveBeenCalledTimes(0);
  });

  it('lifecycle：切会话与 clear() 都会清空 blockedPaths（真实整理后的记录不带到新会话）', async () => {
    await openPanelWithFiles('t-cross-life', [file('notes/a.md')], [dir('notes')]);
    expect(filePanel.state.blockedPaths).toEqual({});
    filePanel.markFileDeleted('notes/a.md');
    expect(filePanel.state.blockedPaths['notes/a.md']).toBe('已删除（回收站），无法回滚');

    filePanel.setThread('t-cross-other');
    expect(filePanel.state.blockedPaths).toEqual({});

    filePanel.markFileDeleted('notes/a.md');
    filePanel.clear();
    expect(filePanel.state.blockedPaths).toEqual({});
  });

  // 对照夹具：本轮只新建文件时没有可回滚的旧文件（按钮不出现，明示需手动删除）
  it('对照：本轮只新建文件时摘要标「新建 · 需手动删除」且不出现回滚按钮（不把新建文件当可回滚）', async () => {
    await openPanelWithFiles('t-cross-created', [], []);
    const turnHost = await mountSingle(TurnBlock, {
      turn: turnWithCreated(),
      now: Date.now(),
      threadId: 't-cross-created',
      autoLoadDiffs: false,
      threadBusy: false
    });
    (turnHost.querySelector('.tfc-head') as HTMLElement).click();
    await flush();
    expect(turnHost.querySelector('.tfc-rollback')).toBeNull();
    expect(text(turnHost)).toContain('notes/meeting.md');
    expect(text(turnHost)).toContain('新建 · 需手动删除');
    expect(text(turnHost.querySelector('.tfc-foot'))).toContain('新建的 1 个文件不会随回滚删除');
  });
});
