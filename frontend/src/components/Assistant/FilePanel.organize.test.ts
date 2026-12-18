import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick, type App } from 'vue';
import FilePanel from './FilePanel.vue';
import { filePanel } from './filePanel';
import { formatBytes } from './fileCard';
import { DELETE_CONFIRM_HINT, ORGANIZE_BUSY_TITLE, formatTrashTime } from './fileOrganize';
import type {
  WorkspaceDirVo,
  WorkspaceFileVo,
  WorkspaceTrashItemVo
} from '@/api/smartdock/assistant/workspaceFile';
import type { SandboxMemberStatusVo } from '@/api/smartdock/assistant/runtime';
import type { ReviewTurnLike } from './reviewGroups';

/**
 * 文件面板 · 文件整理 + 回收站 + busy 禁用 + Q5 小字 + 审查直达（沙箱板 Q1-1 / Q5-3，契约 §1.1 / §1.2）。
 *
 * @vitest-environment jsdom
 */
vi.mock('@/api/smartdock/assistant/workspaceFile', () => ({
  getWorkspaceFileContent: vi.fn(),
  listWorkspaceFileVersions: vi.fn(async () => []),
  listWorkspaceFilesWithDirs: vi.fn(),
  getWorkspaceDocInfo: vi.fn(async () => null),
  downloadWorkspaceFile: vi.fn(),
  listWorkspaceTrash: vi.fn(),
  mkdirWorkspaceFolder: vi.fn(),
  renameWorkspaceFile: vi.fn(),
  moveWorkspaceFile: vi.fn(),
  deleteWorkspaceFile: vi.fn(),
  restoreWorkspaceTrash: vi.fn()
}));
vi.mock('@/api/smartdock/assistant/conversion', () => ({
  listConversionTasks: vi.fn(async () => []),
  retryConversion: vi.fn(async () => ({}))
}));
vi.mock('@/api/smartdock/assistant/runtime', () => ({
  getSandboxMemberStatus: vi.fn()
}));

import {
  deleteWorkspaceFile,
  getWorkspaceFileContent,
  listWorkspaceFileVersions,
  listWorkspaceFilesWithDirs,
  listWorkspaceTrash,
  mkdirWorkspaceFolder,
  moveWorkspaceFile,
  renameWorkspaceFile,
  restoreWorkspaceTrash
} from '@/api/smartdock/assistant/workspaceFile';
import { getSandboxMemberStatus } from '@/api/smartdock/assistant/runtime';

const dirsMock = listWorkspaceFilesWithDirs as unknown as ReturnType<typeof vi.fn>;
const trashMock = listWorkspaceTrash as unknown as ReturnType<typeof vi.fn>;
const mkdirMock = mkdirWorkspaceFolder as unknown as ReturnType<typeof vi.fn>;
const renameMock = renameWorkspaceFile as unknown as ReturnType<typeof vi.fn>;
const moveMock = moveWorkspaceFile as unknown as ReturnType<typeof vi.fn>;
const deleteMock = deleteWorkspaceFile as unknown as ReturnType<typeof vi.fn>;
const restoreMock = restoreWorkspaceTrash as unknown as ReturnType<typeof vi.fn>;
const sandboxMock = getSandboxMemberStatus as unknown as ReturnType<typeof vi.fn>;
const contentMock = getWorkspaceFileContent as unknown as ReturnType<typeof vi.fn>;
const versionsMock = listWorkspaceFileVersions as unknown as ReturnType<typeof vi.fn>;

const DAY = 24 * 60 * 60 * 1000;

const NOT_READY_STATUS: SandboxMemberStatusVo = {
  state: 'NOT_READY',
  canRunScripts: false,
  reasonCategory: 'DISABLED',
  title: '运行环境未开启',
  message: '这项需要运行环境；管理员开启后可以运行脚本'
};
const READY_STATUS: SandboxMemberStatusVo = {
  state: 'READY',
  canRunScripts: true,
  reasonCategory: 'NONE',
  title: '运行环境可用',
  message: '现在可以运行脚本'
};

let currentFiles: WorkspaceFileVo[] = [];
let currentDirs: WorkspaceDirVo[] = [];
let app: App | null = null;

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

function trashItem(partial: Partial<WorkspaceTrashItemVo> = {}): WorkspaceTrashItemVo {
  const now = Date.now();
  return {
    trashId: 'tr-1',
    originalPath: 'notes/a.md',
    name: 'a.md',
    isDir: false,
    sizeBytes: 1200,
    deletedAt: now - 1000,
    expiresAt: now + 10 * DAY,
    ...partial
  };
}

function listVo(files: WorkspaceFileVo[], dirs: WorkspaceDirVo[] = []) {
  return { files: files.slice(), dirs: dirs.slice() };
}

function flush(times = 12): Promise<void> {
  return (async () => {
    for (let i = 0; i < times; i++) {
      await Promise.resolve();
      await nextTick();
    }
  })();
}

async function openWithFiles(files: WorkspaceFileVo[], dirs: WorkspaceDirVo[] = []): Promise<void> {
  currentFiles = files.slice();
  currentDirs = dirs.slice();
  filePanel.setThread(null);
  filePanel.setThread('t-org');
  await filePanel.refreshList();
  filePanel.setFiles(currentFiles.slice());
  filePanel.openList();
}

async function mount(props: Record<string, unknown> = {}): Promise<HTMLElement> {
  const host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({ render: () => h(FilePanel, props) });
  app.mount(host);
  await flush();
  return host;
}

function rowFor(host: HTMLElement, label: string): HTMLElement {
  const rows = Array.from(host.querySelectorAll<HTMLElement>('.fp-row, .fp-dirrow'));
  const row = rows.find((r) => (r.textContent ?? '').includes(label));
  expect(row, `找不到含「${label}」的行`).toBeTruthy();
  return row!;
}

async function openRowMenu(host: HTMLElement, label: string): Promise<HTMLElement> {
  const row = rowFor(host, label);
  (row.querySelector('.fp-rowbtn') as HTMLElement).click();
  await flush(3);
  return row;
}

function menuItems(row: HTMLElement): HTMLButtonElement[] {
  return Array.from(row.querySelectorAll<HTMLButtonElement>('.fp-rowmenu .fp-mi'));
}

async function clickMenu(host: HTMLElement, label: string, item: string): Promise<HTMLElement> {
  const row = await openRowMenu(host, label);
  const btn = menuItems(row).find((b) => (b.textContent ?? '').trim().includes(item));
  expect(btn, `行菜单里找不到「${item}」`).toBeTruthy();
  (btn as HTMLButtonElement).click();
  await flush();
  return row;
}

async function submitOrgForm(host: HTMLElement, value?: string): Promise<void> {
  if (value !== undefined) {
    const input = host.querySelector('.fp-orginput') as HTMLInputElement;
    expect(input, '找不到整理输入框').not.toBeNull();
    input.value = value;
    input.dispatchEvent(new Event('input'));
    await flush(2);
  }
  const form = host.querySelector('.fp-orgform') as HTMLFormElement;
  expect(form, '找不到整理表单').not.toBeNull();
  form.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
  await flush();
}

beforeEach(() => {
  if (app) {
    app.unmount();
    app = null;
  }
  document.body.innerHTML = '';
  filePanel.close();
  filePanel.clear();
  filePanel.setThread(null);
  currentFiles = [];
  currentDirs = [];
  for (const m of [dirsMock, trashMock, mkdirMock, renameMock, moveMock, deleteMock, restoreMock, sandboxMock, contentMock, versionsMock]) {
    m.mockReset();
  }
  dirsMock.mockImplementation(async () => listVo(currentFiles, currentDirs));
  trashMock.mockResolvedValue([]);
  sandboxMock.mockResolvedValue({ ...NOT_READY_STATUS });
  versionsMock.mockResolvedValue([]);
  contentMock.mockResolvedValue(null);
  filePanel.registerLoaders({ list: async () => currentFiles.slice() });
});

afterEach(() => {
  if (app) {
    app.unmount();
    app = null;
  }
});

describe('新建文件夹（沙箱板 Q1-1）', () => {
  it('工具栏有「新建文件夹」「回收站」；合法相对路径调用 mkdir 并刷新清单与目录', async () => {
    const existing = [file('notes/a.md')];
    const dirs = [dir('notes')];
    await openWithFiles(existing, dirs);
    const host = await mount();
    expect(host.querySelector('.fp-mkdir')?.textContent).toContain('新建文件夹');
    expect(host.querySelector('.fp-trash-entry')?.textContent).toContain('回收站');

    (host.querySelector('.fp-mkdir') as HTMLButtonElement).click();
    await flush(3);
    const created = file('归档/2026/plan.md');
    const newDirs = [dir('notes'), dir('归档'), dir('归档/2026')];
    mkdirMock.mockImplementation(async () => {
      currentFiles = [...existing, created];
      currentDirs = newDirs;
      return listVo(currentFiles, currentDirs);
    });
    await submitOrgForm(host, ' 归档/2026 ');

    expect(mkdirMock).toHaveBeenCalledWith('t-org', '归档/2026');
    expect(filePanel.state.files.map((f) => f.path)).toContain('归档/2026/plan.md');
    expect(host.querySelector('.fp-org-notice')?.textContent).toContain('已新建文件夹');
    expect(host.querySelector('.fp-orgform')).toBeNull();
    expect(host.textContent).toContain('归档');
  });

  it('空 / 绝对路径 / .. 在前端先拦下：不发请求并提示', async () => {
    await openWithFiles([file('notes/a.md')], [dir('notes')]);
    const host = await mount();
    (host.querySelector('.fp-mkdir') as HTMLButtonElement).click();
    await flush(3);
    for (const bad of ['', '/abs', 'a/../b', '../x', 'D:/work']) {
      await submitOrgForm(host, bad);
      expect(mkdirMock, `非法输入 ${bad} 不该发请求`).not.toHaveBeenCalled();
      expect(host.querySelector('.fp-org-error')?.textContent?.length ?? 0).toBeGreaterThan(0);
    }
  });

  it('后端失败：错误文案取 response.data.msg 并保留表单', async () => {
    await openWithFiles([file('notes/a.md')], [dir('notes')]);
    mkdirMock.mockRejectedValue({ response: { status: 400, data: { code: 400, msg: '同名文件或文件夹已存在' } } });
    const host = await mount();
    (host.querySelector('.fp-mkdir') as HTMLButtonElement).click();
    await flush(3);
    await submitOrgForm(host, '归档');
    expect(host.querySelector('.fp-org-error')?.textContent).toContain('同名文件或文件夹已存在');
    expect(host.querySelector('.fp-orgform')).not.toBeNull();
  });
});

describe('重命名（文件与文件夹，只允许单段名）', () => {
  it('文件行菜单含重命名/移动/删除；重命名成功调用接口、写 blockedPaths、刷新清单', async () => {
    await openWithFiles([file('notes/weekly-report.md')], [dir('notes')]);
    const host = await mount();
    renameMock.mockImplementation(async () => {
      currentFiles = [file('notes/weekly.md')];
      return listVo(currentFiles, [dir('notes')]);
    });
    const row = await openRowMenu(host, 'weekly-report.md');
    expect(menuItems(row).map((b) => b.textContent?.trim())).toEqual(['历史版本', '下载', '重命名', '移动', '删除']);
    (menuItems(row).find((b) => (b.textContent ?? '').trim() === '重命名') as HTMLButtonElement).click();
    await flush();
    const input = host.querySelector('.fp-orginput') as HTMLInputElement;
    expect(input.value).toBe('weekly-report.md');
    await submitOrgForm(host, 'weekly.md');

    expect(renameMock).toHaveBeenCalledWith('t-org', 'notes/weekly-report.md', 'weekly.md');
    expect(filePanel.state.blockedPaths['notes/weekly-report.md']).toBe('已改名为 notes/weekly.md，无法回滚');
    expect(filePanel.state.files.map((f) => f.path)).toEqual(['notes/weekly.md']);
    expect(host.querySelector('.fp-org-notice')?.textContent).toContain('已改名');
  });

  it('重命名边界：带 /、..、与原名字相同都拦下，不发请求', async () => {
    await openWithFiles([file('notes/a.md')], [dir('notes')]);
    const host = await mount();
    await clickMenu(host, 'a.md', '重命名');
    for (const bad of ['sub/b.md', '..', 'a..b', 'a.md']) {
      await submitOrgForm(host, bad);
      expect(renameMock, `非法重命名 ${bad} 不该发请求`).not.toHaveBeenCalled();
      expect(host.querySelector('.fp-org-error')?.textContent?.length ?? 0).toBeGreaterThan(0);
    }
  });

  it('文件夹行也有菜单；改名后目录与其中的文件都记 blockedPaths', async () => {
    await openWithFiles([file('notes/a.md')], [dir('notes')]);
    const host = await mount();
    const row = await openRowMenu(host, 'notes');
    expect(row.classList.contains('fp-dirrow')).toBe(true);
    expect(menuItems(row).map((b) => b.textContent?.trim())).toEqual(['重命名', '移动', '删除']);
    (menuItems(row).find((b) => b.textContent?.includes('重命名')) as HTMLButtonElement).click();
    await flush();
    renameMock.mockImplementation(async () => {
      currentFiles = [file('archive/a.md')];
      return listVo(currentFiles, [dir('archive')]);
    });
    await submitOrgForm(host, 'archive');
    expect(renameMock).toHaveBeenCalledWith('t-org', 'notes', 'archive');
    expect(filePanel.state.blockedPaths['notes']).toBe('已改名为 archive，无法回滚');
    expect(filePanel.state.blockedPaths['notes/a.md']).toBe('已改名为 archive/a.md，无法回滚');
  });
});

describe('移动（空串=根；不能移进自己/子目录）', () => {
  it('移动到目标目录；blockedPaths 写明「已移动到 <newPath>，无法回滚」', async () => {
    await openWithFiles([file('notes/a.md')], [dir('notes')]);
    const host = await mount();
    await clickMenu(host, 'a.md', '移动');
    expect((host.querySelector('.fp-orginput') as HTMLInputElement).value).toBe('notes');
    moveMock.mockImplementation(async () => {
      currentFiles = [file('归档/a.md')];
      return listVo(currentFiles, [dir('归档')]);
    });
    await submitOrgForm(host, '归档');
    expect(moveMock).toHaveBeenCalledWith('t-org', 'notes/a.md', '归档');
    expect(filePanel.state.blockedPaths['notes/a.md']).toBe('已移动到 归档/a.md，无法回滚');
    expect(filePanel.state.files.map((f) => f.path)).toEqual(['归档/a.md']);
  });

  it('目标留空 = 会话根目录（targetDir 传空串）', async () => {
    await openWithFiles([file('notes/a.md')], [dir('notes')]);
    const host = await mount();
    await clickMenu(host, 'a.md', '移动');
    moveMock.mockImplementation(async () => {
      currentFiles = [file('a.md')];
      return listVo(currentFiles, []);
    });
    await submitOrgForm(host, '');
    expect(moveMock).toHaveBeenCalledWith('t-org', 'notes/a.md', '');
    expect(filePanel.state.blockedPaths['notes/a.md']).toBe('已移动到 a.md，无法回滚');
  });

  it('文件夹不能移进自己或自己的子目录：前端拦下不发请求', async () => {
    await openWithFiles([file('notes/a.md')], [dir('notes'), dir('notes/sub')]);
    const host = await mount();
    await clickMenu(host, 'notes', '移动');
    for (const bad of ['notes', 'notes/sub', 'notes/sub/deep']) {
      await submitOrgForm(host, bad);
      expect(moveMock, `非法目标 ${bad} 不该发请求`).not.toHaveBeenCalled();
      expect(host.querySelector('.fp-org-error')?.textContent).toContain('自己');
    }
  });

  it('移动失败：显示 response.data.msg', async () => {
    await openWithFiles([file('notes/a.md')], [dir('notes')]);
    const host = await mount();
    await clickMenu(host, 'a.md', '移动');
    moveMock.mockRejectedValue({ response: { status: 400, data: { msg: '同名文件或文件夹已存在' } } });
    await submitOrgForm(host, '归档');
    expect(host.querySelector('.fp-org-error')?.textContent).toContain('同名文件或文件夹已存在');
  });
});

describe('删除进回收站（30 天内可恢复）', () => {
  it('确认写明「移入回收站，30 天内可恢复」；删除后写 blockedPaths、刷新清单、可撤销提示', async () => {
    await openWithFiles([file('notes/a.md'), file('notes/b.md')], [dir('notes')]);
    const host = await mount();
    await clickMenu(host, 'a.md', '删除');
    const confirm = host.querySelector('.fp-delconfirm') as HTMLElement;
    expect(confirm).not.toBeNull();
    expect(confirm.textContent).toContain(DELETE_CONFIRM_HINT);
    deleteMock.mockImplementation(async () => {
      currentFiles = [file('notes/b.md')];
      return trashItem();
    });
    (confirm.querySelector('.fp-del-ok') as HTMLButtonElement).click();
    await flush();

    expect(deleteMock).toHaveBeenCalledWith('t-org', 'notes/a.md');
    expect(filePanel.state.blockedPaths['notes/a.md']).toBe('已删除（回收站），无法回滚');
    expect(filePanel.state.files.map((f) => f.path)).toEqual(['notes/b.md']);
    expect(host.querySelector('.fp-org-notice')?.textContent).toContain('已移入回收站');
    expect(host.querySelector('.fp-delconfirm')).toBeNull();
  });

  it('删除文件夹：目录及其下文件都记 blockedPaths，同前缀的另一个目录不算', async () => {
    await openWithFiles(
      [file('notes/a.md'), file('notes/sub/b.md'), file('notes2/c.md')],
      [dir('notes'), dir('notes/sub'), dir('notes2')]
    );
    const host = await mount();
    await clickMenu(host, 'notes', '删除');
    deleteMock.mockImplementation(async () => {
      currentFiles = [file('notes2/c.md')];
      return trashItem({ trashId: 'tr-dir', originalPath: 'notes', name: 'notes', isDir: true });
    });
    (host.querySelector('.fp-del-ok') as HTMLButtonElement).click();
    await flush();
    expect(deleteMock).toHaveBeenCalledWith('t-org', 'notes');
    expect(filePanel.state.blockedPaths['notes']).toBe('已删除（回收站），无法回滚');
    expect(filePanel.state.blockedPaths['notes/a.md']).toBe('已删除（回收站），无法回滚');
    expect(filePanel.state.blockedPaths['notes/sub/b.md']).toBe('已删除（回收站），无法回滚');
    expect(filePanel.state.blockedPaths['notes2/c.md']).toBeUndefined();
    expect(filePanel.state.files.map((f) => f.path)).toEqual(['notes2/c.md']);
  });

  it('删除失败：错误留在确认框里，不写 blockedPaths，清单不变', async () => {
    await openWithFiles([file('notes/a.md')], [dir('notes')]);
    const host = await mount();
    await clickMenu(host, 'a.md', '删除');
    deleteMock.mockRejectedValue({ response: { status: 400, data: { msg: '文件已被清理' } } });
    (host.querySelector('.fp-del-ok') as HTMLButtonElement).click();
    await flush();
    expect(host.querySelector('.fp-delconfirm .fp-org-error')?.textContent).toContain('文件已被清理');
    expect(filePanel.state.blockedPaths).toEqual({});
    expect(filePanel.state.files.map((f) => f.path)).toEqual(['notes/a.md']);
  });

  it('删除回包时正预览被删文件：回到清单并给出人话提示，不显示旧内容', async () => {
    await openWithFiles([file('notes/a.md'), file('notes/b.md')], [dir('notes')]);
    const host = await mount();
    await clickMenu(host, 'a.md', '删除');
    let resolveDelete: (v: WorkspaceTrashItemVo) => void = () => {};
    deleteMock.mockImplementation(() => new Promise<WorkspaceTrashItemVo>((r) => (resolveDelete = r)));
    (host.querySelector('.fp-del-ok') as HTMLButtonElement).click();
    await flush(3);
    // 删除请求在途时用户点开了被删文件预览
    filePanel.openSaved({ path: 'notes/a.md' });
    await flush(3);
    expect(filePanel.state.mode).toBe('saved');
    currentFiles = [file('notes/b.md')];
    resolveDelete(trashItem());
    await flush();

    expect(filePanel.state.mode).toBe('list');
    expect(filePanel.state.files.map((f) => f.path)).toEqual(['notes/b.md']);
    expect(host.textContent).toContain('当前预览已关闭');
  });
});

describe('回收站：列表 / 过期禁用 / 恢复 / 空加载失败态', () => {
  it('点开回收站：列名称、原路径、删除时间、到期时间、大小；过期项禁用并说明', async () => {
    await openWithFiles([file('notes/a.md')], [dir('notes')]);
    const active = trashItem({ trashId: 'tr-1', originalPath: 'notes/a.md', name: 'a.md', sizeBytes: 1200 });
    const expired = trashItem({
      trashId: 'tr-2',
      originalPath: 'notes/old.md',
      name: 'old.md',
      sizeBytes: 2048,
      deletedAt: Date.now() - 40 * DAY,
      expiresAt: Date.now() - 1000
    });
    trashMock.mockResolvedValue([active, expired]);
    const host = await mount();
    (host.querySelector('.fp-trash-entry') as HTMLButtonElement).click();
    await flush();
    expect(trashMock).toHaveBeenCalledWith('t-org');
    const rows = Array.from(host.querySelectorAll<HTMLElement>('.fp-trash-row'));
    expect(rows).toHaveLength(2);
    const text = host.textContent ?? '';
    expect(text).toContain('a.md');
    expect(text).toContain('notes/a.md');
    expect(text).toContain(formatTrashTime(active.deletedAt));
    expect(text).toContain(formatTrashTime(active.expiresAt));
    expect(text).toContain(formatBytes(1200));
    expect(text).toContain('还剩 10 天可恢复');
    expect(text).toContain('已过期，不能恢复');
    const activeBtn = rows[0].querySelector('.fp-trash-restore') as HTMLButtonElement;
    const expiredBtn = rows[1].querySelector('.fp-trash-restore') as HTMLButtonElement;
    expect(activeBtn.disabled).toBe(false);
    expect(expiredBtn.disabled).toBe(true);
    expect(expiredBtn.title).toBe('已过期，不能恢复');
  });

  it('恢复成功：调用 restore、更新清单、条目消失并提示', async () => {
    await openWithFiles([], []);
    const item = trashItem();
    trashMock.mockResolvedValue([item]);
    const host = await mount();
    (host.querySelector('.fp-trash-entry') as HTMLButtonElement).click();
    await flush();
    restoreMock.mockImplementation(async () => {
      currentFiles = [file('notes/a.md')];
      return listVo(currentFiles, [dir('notes')]);
    });
    (host.querySelector('.fp-trash-restore') as HTMLButtonElement).click();
    await flush();
    expect(restoreMock).toHaveBeenCalledWith('t-org', 'tr-1');
    expect(filePanel.state.files.map((f) => f.path)).toEqual(['notes/a.md']);
    expect(host.querySelector('.fp-org-notice')?.textContent).toContain('已恢复：notes/a.md');
    expect(host.querySelectorAll('.fp-trash-row')).toHaveLength(0);
    expect(host.textContent).toContain('回收站是空的');
  });

  it('恢复失败：显示后端人话，条目保留', async () => {
    await openWithFiles([], []);
    const item = trashItem();
    trashMock.mockResolvedValue([item]);
    const host = await mount();
    (host.querySelector('.fp-trash-entry') as HTMLButtonElement).click();
    await flush();
    restoreMock.mockRejectedValue({
      response: { status: 400, data: { msg: '原位置已有同名文件，先改名或移走后再恢复' } }
    });
    (host.querySelector('.fp-trash-restore') as HTMLButtonElement).click();
    await flush();
    expect(host.querySelector('.fp-trash')?.textContent).toContain('原位置已有同名文件，先改名或移走后再恢复');
    expect(host.querySelectorAll('.fp-trash-row')).toHaveLength(1);
  });

  it('空态 / 加载中 / 失败可重试', async () => {
    await openWithFiles([], []);
    trashMock.mockResolvedValue([]);
    let host = await mount();
    (host.querySelector('.fp-trash-entry') as HTMLButtonElement).click();
    await flush();
    expect(host.textContent).toContain('回收站是空的');
    app!.unmount();
    app = null;
    document.body.innerHTML = '';

    filePanel.setThread(null);
    filePanel.setThread('t-org');
    filePanel.setFiles([]);
    filePanel.openList();
    trashMock.mockImplementation(() => new Promise(() => {}));
    host = await mount();
    (host.querySelector('.fp-trash-entry') as HTMLButtonElement).click();
    await flush(4);
    expect(host.textContent).toContain('正在读取回收站');
    app!.unmount();
    app = null;
    document.body.innerHTML = '';

    filePanel.setThread(null);
    filePanel.setThread('t-org');
    filePanel.setFiles([]);
    filePanel.openList();
    trashMock.mockRejectedValue(new Error('boom'));
    host = await mount();
    (host.querySelector('.fp-trash-entry') as HTMLButtonElement).click();
    await flush();
    expect(host.textContent).toContain('回收站读取失败，请稍后再试');
    const retry = host.querySelector('.fp-trash-retry') as HTMLButtonElement;
    expect(retry).not.toBeNull();
    trashMock.mockResolvedValue([]);
    retry.click();
    await flush();
    expect(host.textContent).toContain('回收站是空的');
  });
});

describe('busy 禁用（助手运行中不能整理文件）', () => {
  it('busy=true：新建文件夹 / 行菜单重命名·移动·删除 / 回收站恢复都禁用并带统一 title', async () => {
    await openWithFiles([file('notes/a.md')], [dir('notes')]);
    trashMock.mockResolvedValue([trashItem()]);
    const host = await mount({ busy: true });
    const mkdir = host.querySelector('.fp-mkdir') as HTMLButtonElement;
    expect(mkdir.disabled).toBe(true);
    expect(mkdir.title).toBe(ORGANIZE_BUSY_TITLE);

    const row = await openRowMenu(host, 'a.md');
    for (const b of menuItems(row)) {
      if (['重命名', '移动', '删除'].includes((b.textContent ?? '').trim())) {
        expect(b.disabled, `${b.textContent} 应禁用`).toBe(true);
        expect(b.title).toBe(ORGANIZE_BUSY_TITLE);
      }
    }

    (host.querySelector('.fp-trash-entry') as HTMLButtonElement).click();
    await flush();
    const restore = host.querySelector('.fp-trash-restore') as HTMLButtonElement;
    expect(restore.disabled).toBe(true);
    expect(restore.title).toBe(ORGANIZE_BUSY_TITLE);
  });

  it('操作进行中同样禁用（含提交按钮），完成后恢复可点', async () => {
    await openWithFiles([file('notes/a.md')], [dir('notes')]);
    const host = await mount({ busy: false });
    (host.querySelector('.fp-mkdir') as HTMLButtonElement).click();
    await flush(3);
    let resolveMkdir: (v: unknown) => void = () => {};
    mkdirMock.mockImplementation(() => new Promise((r) => (resolveMkdir = r)));
    await submitOrgForm(host, '归档');
    await flush(2);
    const mkdir = host.querySelector('.fp-mkdir') as HTMLButtonElement;
    const submit = host.querySelector('.fp-org-submit') as HTMLButtonElement;
    expect(mkdir.disabled).toBe(true);
    expect(mkdir.title).toBe(ORGANIZE_BUSY_TITLE);
    expect(submit.disabled).toBe(true);
    expect(submit.title).toBe(ORGANIZE_BUSY_TITLE);

    resolveMkdir(listVo(currentFiles, currentDirs));
    await flush();
    expect((host.querySelector('.fp-mkdir') as HTMLButtonElement).disabled).toBe(false);
  });
});

describe('Q5-3 文件栏顶部小字（同源状态，失败隐藏）', () => {
  it('READY 且 canRunScripts → 现在可以运行脚本；title 属性是 message 完整说明', async () => {
    await openWithFiles([file('notes/a.md')], [dir('notes')]);
    sandboxMock.mockResolvedValue({ ...READY_STATUS, message: '运行环境已就绪，可以运行脚本' });
    const host = await mount();
    const line = host.querySelector('.fp-sandbox-line') as HTMLElement;
    expect(line).not.toBeNull();
    expect(line.getAttribute('data-sandbox-line')).toBe('ok');
    expect(line.textContent).toContain('现在可以运行脚本');
    expect(line.title).toBe('运行环境已就绪，可以运行脚本');
  });

  it('NOT_READY → 现在不能运行脚本：title；直到刷新再变', async () => {
    await openWithFiles([file('notes/a.md')], [dir('notes')]);
    sandboxMock.mockResolvedValue({ ...NOT_READY_STATUS });
    const host = await mount();
    const line = host.querySelector('.fp-sandbox-line') as HTMLElement;
    expect(line.getAttribute('data-sandbox-line')).toBe('off');
    expect(line.textContent).toContain('现在不能运行脚本：运行环境未开启');
    expect(line.title).toBe(NOT_READY_STATUS.message);

    sandboxMock.mockResolvedValue({ ...READY_STATUS });
    (host.querySelector('.fp-refresh') as HTMLButtonElement).click();
    await flush();
    expect(host.querySelector('.fp-sandbox-line')?.textContent).toContain('现在可以运行脚本');
    expect(sandboxMock).toHaveBeenCalledTimes(2);
  });

  it('加载中不闪假状态、请求失败隐藏该行', async () => {
    await openWithFiles([file('notes/a.md')], [dir('notes')]);
    sandboxMock.mockImplementationOnce(() => new Promise(() => {}));
    let host = await mount();
    expect(host.querySelector('.fp-sandbox-line')).toBeNull();
    app!.unmount();
    app = null;
    document.body.innerHTML = '';

    filePanel.setThread(null);
    filePanel.setThread('t-org');
    filePanel.setFiles([]);
    filePanel.openList();
    sandboxMock.mockRejectedValue(new Error('network'));
    host = await mount();
    expect(host.querySelector('.fp-sandbox-line')).toBeNull();
    expect(host.textContent).not.toContain('现在可以运行脚本');
    expect(host.textContent).not.toContain('现在不能运行脚本');
  });

  it('切会话丢弃迟到响应（序号守卫）', async () => {
    await openWithFiles([file('notes/a.md')], [dir('notes')]);
    let resolveOld: (v: unknown) => void = () => {};
    let resolveNew: (v: unknown) => void = () => {};
    sandboxMock
      .mockImplementationOnce(() => new Promise((r) => (resolveOld = r)))
      .mockImplementationOnce(() => new Promise((r) => (resolveNew = r)));
    const host = await mount();
    expect(sandboxMock).toHaveBeenCalledTimes(1);

    filePanel.setThread('t-other');
    filePanel.setFiles([]);
    filePanel.openList();
    await flush();
    expect(sandboxMock).toHaveBeenCalledTimes(2);

    resolveNew({ ...READY_STATUS });
    await flush();
    expect(host.querySelector('.fp-sandbox-line')?.textContent).toContain('现在可以运行脚本');

    resolveOld({ ...NOT_READY_STATUS, title: '旧会话状态' });
    await flush();
    expect(host.querySelector('.fp-sandbox-line')?.textContent).toContain('现在可以运行脚本');
    expect(host.textContent).not.toContain('旧会话状态');
  });

  it('不重复轮询：挂载后 10 秒内不额外请求', async () => {
    await openWithFiles([file('notes/a.md')], [dir('notes')]);
    sandboxMock.mockResolvedValue({ ...READY_STATUS });
    vi.useFakeTimers();
    try {
      await mount();
      expect(sandboxMock).toHaveBeenCalledTimes(1);
      await vi.advanceTimersByTimeAsync(10_000);
      expect(sandboxMock).toHaveBeenCalledTimes(1);
    } finally {
      vi.useRealTimers();
    }
  });
});

describe('审查直达（openReview / reviewTick，契约 §1.1）', () => {
  function turns(): ReviewTurnLike[] {
    return [
      {
        id: 't1',
        question: 'q',
        startedAt: 1,
        steps: [
          {
            name: 'write_file',
            status: 'ok',
            argsText: '',
            brief: '',
            resultFull: JSON.stringify({ ok: true, path: 'notes/a.md', name: 'a.md', version: 1, bytes: 10, lines: 2 })
          }
        ]
      }
    ];
  }

  it('面板关着时调 openReview()：重新挂载后直达审查页签、默认本轮改动', async () => {
    await openWithFiles([file('notes/a.md')], [dir('notes')]);
    filePanel.close();
    filePanel.openReview();
    await flush();
    const host = await mount({ turns: turns() });
    await flush();
    expect(host.querySelector('.fp-wtab.on')?.textContent).toContain('审查');
    const current = Array.from(host.querySelectorAll<HTMLButtonElement>('.fp-rseg')).find((b) =>
      (b.textContent ?? '').includes('本轮改动')
    )!;
    expect(current.getAttribute('aria-pressed')).toBe('true');
    expect(host.querySelector('.fp-rlist')?.textContent).toContain('notes/a.md');
  });

  it('面板开着且选了全部回合时调 openReview()：切回审查本轮，并触发统计加载', async () => {
    await openWithFiles([file('notes/a.md')], [dir('notes')]);
    const host = await mount({ turns: turns() });
    const reviewTab = Array.from(host.querySelectorAll<HTMLButtonElement>('.fp-wtab')).find((b) =>
      (b.textContent ?? '').includes('审查')
    )!;
    reviewTab.click();
    await flush();
    const allBtn = Array.from(host.querySelectorAll<HTMLButtonElement>('.fp-rseg')).find((b) =>
      (b.textContent ?? '').includes('全部回合')
    )!;
    allBtn.click();
    await flush();
    expect(allBtn.getAttribute('aria-pressed')).toBe('true');

    filePanel.openReview();
    await flush();
    const current = Array.from(host.querySelectorAll<HTMLButtonElement>('.fp-rseg')).find((b) =>
      (b.textContent ?? '').includes('本轮改动')
    )!;
    expect(current.getAttribute('aria-pressed')).toBe('true');
    expect(host.querySelector('.fp-wtab.on')?.textContent).toContain('审查');
    expect(host.querySelectorAll('.fp-rrow').length).toBeGreaterThan(0);
  });
});
