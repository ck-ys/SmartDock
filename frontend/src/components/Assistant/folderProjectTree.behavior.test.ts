/**
 * @vitest-environment jsdom
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { Mock } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createApp, h, nextTick, reactive } from 'vue';
import type { App } from 'vue';
import type { AssistantFolderTaskVo, AssistantFolderVo } from '@/api/smartdock/assistant/folder';
import { listFolderTasks } from '@/api/smartdock/assistant/folder';
import { BusinessError } from '@/utils/businessError';
import { folderWorkspace } from './folderWorkspaceStore';
import FolderProjectTree from './FolderProjectTree.vue';
import type { UnreadFallbackRow } from './FolderProjectTree.vue';
import type { CardAnchor } from './FolderInfoCard.vue';
import FolderProjectRow from './FolderProjectRow.vue';
import { readTaskReadAt, taskReadAtKey } from './FolderTaskRow.vue';

/**
 * 左栏项目树 / 项目行真挂载行为测试（主代理质检补，2026-12-20）。
 *
 * FE-3 交付的是纯函数测试 + 读源码的接线守卫；这里补的是只有挂起来才看得出的行为：
 * 已读时间在什么时候记、折叠项目的未读点从哪来、任务缓存作废时屏上闪不闪、
 * 归档项目行上哪些按钮不该能点。接口与共享状态都换成假的，不碰网络。
 */

vi.mock('@/api/smartdock/assistant/folder', () => ({ listFolderTasks: vi.fn() }));
vi.mock('./folderWorkspaceStore', async () => {
  const { reactive } = await import('vue');
  const folderWorkspace = reactive({
    folders: [] as AssistantFolderVo[],
    loaded: true,
    loading: false,
    error: null as string | null,
    draftMode: false,
    draftFolderId: null as string | null,
    infoCache: {},
    infoLoading: {},
    infoError: {},
    getInfo: () => Promise.resolve(null),
    folderById(id: string | number | null | undefined) {
      const key = id === null || id === undefined ? '' : String(id);
      return folderWorkspace.folders.find((f) => String(f.id) === key);
    }
  });
  return { folderWorkspace };
});
vi.mock('./folderUploadStore', async () => {
  const { reactive } = await import('vue');
  return { folderUploadStore: reactive({ batches: {}, current: null, getBatch: () => null }) };
});

const HERE = path.dirname(fileURLToPath(import.meta.url));
const rowSrc = fs.readFileSync(path.join(HERE, 'FolderProjectRow.vue'), 'utf8');
const treeSrc = fs.readFileSync(path.join(HERE, 'FolderProjectTree.vue'), 'utf8');

/** 北京时间 2026-12-20 10:00 */
const T0 = Date.parse('2026-12-20T02:00:00Z');
/** epoch → 后端下发的北京墙钟串（`YYYY-MM-DD HH:mm:ss`） */
const wall = (ms: number) => new Date(ms + 8 * 3600_000).toISOString().slice(0, 19).replace('T', ' ');

const F1 = { id: '9200000000000001001', name: '周会材料', icon: null, pinned: false, archived: false } as AssistantFolderVo;
const F2 = { id: '9200000000000001002', name: '产品方案', icon: 'lucide:rocket', pinned: false, archived: false } as AssistantFolderVo;

function task(threadId: string, lastMessageTime: string, extra: Partial<AssistantFolderTaskVo> = {}): AssistantFolderTaskVo {
  return {
    id: threadId,
    threadId,
    title: `任务 ${threadId}`,
    lastMessageTime,
    running: false,
    lastRunStatus: 'SUCCESS',
    archived: false,
    folderId: F1.id,
    ...extra
  } as AssistantFolderTaskVo;
}

let app: App | null = null;
let host: HTMLDivElement | null = null;

async function flush(times = 10): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

function mount() {
  host = document.createElement('div');
  document.body.appendChild(host);
  app?.mount(host);
}

interface TreeProps {
  activeThreadId: string;
  search: string;
  now: number;
  conversationRows: UnreadFallbackRow[];
  /** 输入框在屏幕上的位置（工作台传入；null = 输入框收起） */
  infoAvoid?: () => CardAnchor | null;
}

interface TreeExposed {
  invalidateTasks(): void;
  invalidateFolder(id: string | number | null | undefined): void;
}

function mountTree(p: Partial<TreeProps> = {}) {
  const props = reactive<TreeProps>({ activeThreadId: '', search: '', now: Date.now(), conversationRows: [], ...p });
  let exposed: TreeExposed | null = null;
  app = createApp({
    setup() {
      return () =>
        h(FolderProjectTree, {
          ...props,
          ref: (el: unknown) => {
            exposed = el as TreeExposed | null;
          }
        });
    }
  });
  mount();
  return { props, exposed: (): TreeExposed => exposed as TreeExposed };
}

const projectRows = () => Array.from(document.querySelectorAll<HTMLElement>('.fpr'));
const taskRows = () => Array.from(document.querySelectorAll<HTMLElement>('.ftr'));
const taskSlotClass = (index: number) => taskRows()[index]?.querySelector('.ftr-slot')?.className ?? '';
const treeText = () => document.querySelector('.fpt')?.textContent ?? '';
const errorRows = () => Array.from(document.querySelectorAll<HTMLElement>('.fpt-err'));
const moreButtons = () => Array.from(document.querySelectorAll<HTMLButtonElement>('.fpt-more'));

/** 点第一个项目行的主区域 = 展开它（首次展开会拉第一页任务） */
async function expandFirstProject(): Promise<void> {
  (document.querySelector<HTMLElement>('.fpr-main') as HTMLElement).click();
  await flush();
}

beforeEach(() => {
  // 只接管 Date：相对时间 / 已读时间要可控，Vue 的微任务调度照常
  vi.useFakeTimers({ toFake: ['Date'] });
  vi.setSystemTime(T0);
  localStorage.clear();
  vi.mocked(listFolderTasks).mockReset();
});

afterEach(() => {
  app?.unmount();
  app = null;
  host?.remove();
  host = null;
  document.body.innerHTML = '';
  localStorage.clear();
  vi.useRealTimers();
});

describe('已读时间：什么时候记', () => {
  it('离开任务时记已读：看着的时候来的回复，切走后不显示未读', async () => {
    folderWorkspace.folders = [F1];
    vi.mocked(listFolderTasks).mockResolvedValue([task('t1', wall(T0 - 60_000)), task('t2', wall(T0 - 120_000))]);
    const t = mountTree({ activeThreadId: 't1' });
    await expandFirstProject();
    expect(readTaskReadAt('t1')).toBe(T0);

    // 用户正看着 t1；一条回复在 T0+30s 落库，随后任务列表静默刷新
    vi.setSystemTime(T0 + 60_000);
    vi.mocked(listFolderTasks).mockResolvedValue([task('t1', wall(T0 + 30_000)), task('t2', wall(T0 - 120_000))]);
    t.exposed().invalidateTasks();
    await flush();
    expect(taskSlotClass(0)).toBe('ftr-slot is-none');

    // 切到 t2
    t.props.activeThreadId = 't2';
    await flush();
    expect(readTaskReadAt('t1')).toBe(T0 + 60_000);
    expect(taskSlotClass(0)).toBe('ftr-slot is-none');
    expect(taskSlotClass(1)).toBe('ftr-slot is-none');
  });

  it('看着任务时关掉 / 刷新页面也算已读（页面隐藏那一刻补记一次）', async () => {
    folderWorkspace.folders = [F1];
    vi.mocked(listFolderTasks).mockResolvedValue([task('t1', wall(T0 - 60_000))]);
    mountTree({ activeThreadId: 't1' });
    await expandFirstProject();
    vi.setSystemTime(T0 + 90_000);
    window.dispatchEvent(new Event('pagehide'));
    expect(readTaskReadAt('t1')).toBe(T0 + 90_000);
  });

  it('对照：打开后没切走、没关页面，别的任务的未读点照常显示', async () => {
    localStorage.setItem(taskReadAtKey('t2'), String(T0 - 600_000));
    folderWorkspace.folders = [F1];
    vi.mocked(listFolderTasks).mockResolvedValue([task('t1', wall(T0 - 60_000)), task('t2', wall(T0 - 30_000))]);
    mountTree({ activeThreadId: 't1' });
    await expandFirstProject();
    expect(taskSlotClass(1)).toBe('ftr-slot is-unread');
  });
});

describe('折叠项目的未读点', () => {
  it('没展开加载过的项目：用会话列表兜底判断；没有已读基线 / 已归档的不画点', async () => {
    localStorage.setItem(taskReadAtKey('t9'), String(T0));
    localStorage.setItem(taskReadAtKey('t8'), String(T0));
    folderWorkspace.folders = [F1, F2];
    mountTree({
      now: T0 + 60_000,
      conversationRows: [
        { threadId: 't9', folderId: F1.id, title: '有新回复', lastMessageTime: wall(T0 + 5_000), status: 'ACTIVE' },
        { threadId: 't7', folderId: F2.id, title: '没有已读基线', lastMessageTime: wall(T0 + 5_000), status: 'ACTIVE' },
        { threadId: 't8', folderId: F2.id, title: '任务已归档', lastMessageTime: wall(T0 + 5_000), status: 'ARCHIVED' }
      ]
    });
    await flush();
    expect(listFolderTasks).not.toHaveBeenCalled();
    const rows = projectRows();
    expect(rows).toHaveLength(2);
    expect(rows[0].querySelector('.fpr-unread')).not.toBeNull();
    expect(rows[1].querySelector('.fpr-unread')).toBeNull();
  });

  it('展开过的项目以任务缓存为准，不再看会话列表', async () => {
    localStorage.setItem(taskReadAtKey('t9'), String(T0));
    folderWorkspace.folders = [F1];
    vi.mocked(listFolderTasks).mockResolvedValue([task('t9', wall(T0 - 5_000))]);
    const t = mountTree({
      now: T0 + 60_000,
      conversationRows: [{ threadId: 't9', folderId: F1.id, title: '有新回复', lastMessageTime: wall(T0 + 5_000), status: 'ACTIVE' }]
    });
    await flush();
    expect(projectRows()[0].querySelector('.fpr-unread')).not.toBeNull();
    await expandFirstProject();
    await expandFirstProject(); // 再点一次 = 折叠（不会重拉）
    expect(listFolderTasks).toHaveBeenCalledTimes(1);
    // 缓存里 t9 的消息时间早于已读时间 → 没有未读；会话列表里的旧快照不再参与
    expect(projectRows()[0].querySelector('.fpr-unread')).toBeNull();
  });
});

describe('任务缓存作废', () => {
  it('改名 / 置顶 / 改图标后不重拉任务，任务行不消失', async () => {
    folderWorkspace.folders = [F1];
    vi.mocked(listFolderTasks).mockResolvedValue([task('t1', wall(T0 - 60_000)), task('t2', wall(T0 - 120_000))]);
    mountTree();
    await expandFirstProject();
    expect(listFolderTasks).toHaveBeenCalledTimes(1);
    expect(taskRows()).toHaveLength(2);

    folderWorkspace.folders = [{ ...F1, name: '新名字', pinned: true, icon: '🚀' } as AssistantFolderVo];
    await flush();
    expect(listFolderTasks).toHaveBeenCalledTimes(1);
    expect(taskRows()).toHaveLength(2);
    expect(treeText()).not.toContain('正在读取任务');
    expect(projectRows()[0].querySelector('.fpr-name')?.textContent).toBe('新名字');
  });

  it('刷新是静默的：旧任务留在屏上，新数据回来才替换', async () => {
    folderWorkspace.folders = [F1];
    vi.mocked(listFolderTasks).mockResolvedValue([task('t1', wall(T0 - 60_000)), task('t2', wall(T0 - 120_000))]);
    const t = mountTree();
    await expandFirstProject();
    expect(taskRows()).toHaveLength(2);

    let resolveNext: (rows: AssistantFolderTaskVo[]) => void = () => {};
    vi.mocked(listFolderTasks).mockReturnValue(
      new Promise<AssistantFolderTaskVo[]>((resolve) => {
        resolveNext = resolve;
      })
    );
    t.exposed().invalidateTasks();
    await flush();
    expect(taskRows()).toHaveLength(2);
    expect(treeText()).not.toContain('正在读取任务');

    resolveNext([task('t1', wall(T0 - 60_000)), task('t3', wall(T0 - 30_000)), task('t4', wall(T0 - 20_000))]);
    await flush();
    expect(taskRows()).toHaveLength(3);
  });

  it('单个项目作废同样静默；没加载过的项目不因作废而发请求', async () => {
    folderWorkspace.folders = [F1, F2];
    vi.mocked(listFolderTasks).mockResolvedValue([task('t1', wall(T0 - 60_000))]);
    const t = mountTree();
    await expandFirstProject();
    expect(listFolderTasks).toHaveBeenCalledTimes(1);

    t.exposed().invalidateFolder(F2.id);
    await flush();
    expect(listFolderTasks).toHaveBeenCalledTimes(1);

    let resolveNext: (rows: AssistantFolderTaskVo[]) => void = () => {};
    vi.mocked(listFolderTasks).mockReturnValue(
      new Promise<AssistantFolderTaskVo[]>((resolve) => {
        resolveNext = resolve;
      })
    );
    t.exposed().invalidateFolder(F1.id);
    await flush();
    expect(taskRows()).toHaveLength(1);
    expect(treeText()).not.toContain('正在读取任务');

    resolveNext([task('t1', wall(T0 - 60_000)), task('t2', wall(T0 - 30_000))]);
    await flush();
    expect(listFolderTasks).toHaveBeenCalledTimes(2);
    expect(taskRows()).toHaveLength(2);
  });

  it('切账号（项目列表清空）后丢弃旧项目缓存，不再为它发请求', async () => {
    folderWorkspace.folders = [F1];
    vi.mocked(listFolderTasks).mockResolvedValue([task('t1', wall(T0 - 60_000))]);
    const t = mountTree();
    await expandFirstProject();
    expect(listFolderTasks).toHaveBeenCalledTimes(1);

    folderWorkspace.folders = [];
    await flush();
    t.exposed().invalidateTasks();
    await flush();
    expect(listFolderTasks).toHaveBeenCalledTimes(1);
    expect(taskRows()).toHaveLength(0);
  });

  it('首次展开仍在加载时显示「正在读取任务…」（对照，避免把加载态一并藏掉）', async () => {
    folderWorkspace.folders = [F1];
    vi.mocked(listFolderTasks).mockResolvedValue([]);
    mountTree();
    (document.querySelector<HTMLElement>('.fpr-main') as HTMLElement).click();
    await nextTick();
    expect(treeText()).toContain('正在读取任务');
    await flush();
    expect(treeText()).not.toContain('正在读取任务');
    expect(treeText()).toContain('这个项目还没有任务');
  });
});

describe('「显示更多」加载失败：不静默、可重试', () => {
  const page1 = Array.from({ length: 5 }, (_, i) => task(`p${i + 1}`, wall(T0 - (i + 1) * 60_000)));
  const page2 = Array.from({ length: 5 }, (_, i) => task(`n${i + 1}`, wall(T0 - (i + 6) * 60_000)));

  it('失败后保留错误行与「显示更多」；再点重试成功：错误行消失、任务追加、按钮按是否还有更多恢复', async () => {
    folderWorkspace.folders = [F1];
    vi.mocked(listFolderTasks)
      .mockResolvedValueOnce(page1)
      .mockRejectedValueOnce(new BusinessError(500, '网络开小差了'))
      .mockResolvedValueOnce(page2);
    mountTree();
    await expandFirstProject();
    expect(taskRows()).toHaveLength(5);
    expect(errorRows()).toHaveLength(0);
    expect(moreButtons()).toHaveLength(1);

    moreButtons()[0].click();
    await flush();
    expect(taskRows()).toHaveLength(5);
    // 后端给了人话就照实显示
    expect(treeText()).toContain('网络开小差了');
    expect(errorRows()).toHaveLength(1);
    // 失败后按钮不能消失：保持可见、可再点（重试）
    expect(moreButtons()).toHaveLength(1);

    moreButtons()[0].click();
    await flush();
    expect(listFolderTasks).toHaveBeenCalledTimes(3);
    expect(vi.mocked(listFolderTasks).mock.calls[1]).toEqual([F1.id, 5, 5]);
    expect(vi.mocked(listFolderTasks).mock.calls[2]).toEqual([F1.id, 5, 5]);
    expect(treeText()).not.toContain('网络开小差了');
    expect(errorRows()).toHaveLength(0);
    expect(taskRows()).toHaveLength(10);
    // 第二页满 5 条 → 可能还有更多，按钮仍显示
    expect(moreButtons()).toHaveLength(1);
  });

  it('失败后重试返回不足一页（2 条）→ 没有更多了，按钮按原规则收起', async () => {
    folderWorkspace.folders = [F1];
    vi.mocked(listFolderTasks)
      .mockResolvedValueOnce(page1)
      .mockRejectedValueOnce(new BusinessError(500, '网络开小差了'))
      .mockResolvedValueOnce(page1.slice(0, 2).map((t, i) => task(`e${i + 1}`, t.lastMessageTime ?? wall(T0))));
    mountTree();
    await expandFirstProject();
    moreButtons()[0].click();
    await flush();
    expect(errorRows()).toHaveLength(1);
    expect(moreButtons()).toHaveLength(1);

    moreButtons()[0].click();
    await flush();
    expect(errorRows()).toHaveLength(0);
    expect(taskRows()).toHaveLength(7);
    expect(moreButtons()).toHaveLength(0);
  });

  it('对照：首次展开就失败（一条都没有）原有行为不变：显示错误、没有按钮、不误报「还没有任务」', async () => {
    folderWorkspace.folders = [F1];
    vi.mocked(listFolderTasks).mockRejectedValueOnce(new BusinessError(500, '首次失败'));
    mountTree();
    await expandFirstProject();
    expect(taskRows()).toHaveLength(0);
    expect(treeText()).toContain('首次失败');
    expect(errorRows()).toHaveLength(1);
    expect(moreButtons()).toHaveLength(0);
    expect(treeText()).not.toContain('这个项目还没有任务');
  });

  it('同类场景：静默重拉失败时不再静默，旧任务仍在并显示错误行', async () => {
    folderWorkspace.folders = [F1];
    vi.mocked(listFolderTasks)
      .mockResolvedValueOnce(page1)
      .mockRejectedValueOnce(new BusinessError(500, '刷新失败'));
    const t = mountTree();
    await expandFirstProject();
    expect(taskRows()).toHaveLength(5);

    t.exposed().invalidateTasks();
    await flush();
    expect(taskRows()).toHaveLength(5);
    expect(treeText()).toContain('刷新失败');
    expect(errorRows()).toHaveLength(1);
    expect(moreButtons()).toHaveLength(1);
  });

  it('断网这类没有后端原话的失败：显示兜底的「任务读取失败」，不把英文技术词（Network Error）给用户看', async () => {
    folderWorkspace.folders = [F1];
    // 请求库断网时抛的就是这种：name 是 AxiosError、message 是英文
    const netErr = Object.assign(new Error('Network Error'), { name: 'AxiosError', isAxiosError: true });
    vi.mocked(listFolderTasks).mockResolvedValueOnce(page1).mockRejectedValueOnce(netErr);
    mountTree();
    await expandFirstProject();
    moreButtons()[0].click();
    await flush();
    expect(errorRows()).toHaveLength(1);
    expect(treeText()).toContain('任务读取失败');
    expect(treeText()).not.toContain('Network Error');
    // 兜底文案照样能重试
    expect(moreButtons()).toHaveLength(1);
  });
});

describe('「显示更多」：首页混入归档任务', () => {
  it('首页 5 条原始行含 2 条归档 + 3 条活动：仍显示「显示更多」，点开后能看到更早的活动任务', async () => {
    folderWorkspace.folders = [F1];
    const page1 = [
      task('a1', wall(T0 - 60_000), { archived: true }),
      task('a2', wall(T0 - 120_000), { archived: true }),
      task('t3', wall(T0 - 180_000)),
      task('t4', wall(T0 - 240_000)),
      task('t5', wall(T0 - 300_000))
    ];
    const page2 = [task('t6', wall(T0 - 360_000)), task('t7', wall(T0 - 420_000))];
    vi.mocked(listFolderTasks).mockResolvedValueOnce(page1).mockResolvedValueOnce(page2);
    mountTree();
    await expandFirstProject();
    // 归档任务不进项目树
    expect(taskRows()).toHaveLength(3);
    expect(taskRows().map((r) => r.querySelector('.ftr-title')?.textContent)).toEqual(['任务 t3', '任务 t4', '任务 t5']);
    // 但原始已加载 5 条顶到上限、后端可能还有下一页 → 按钮必须在（过滤后的 3 条不能拿来判）
    expect(moreButtons()).toHaveLength(1);

    moreButtons()[0].click();
    await flush();
    expect(vi.mocked(listFolderTasks).mock.calls[1]).toEqual([F1.id, 5, 5]);
    expect(taskRows()).toHaveLength(5);
    expect(taskRows().map((r) => r.querySelector('.ftr-title')?.textContent)).toEqual([
      '任务 t3',
      '任务 t4',
      '任务 t5',
      '任务 t6',
      '任务 t7'
    ]);
    // 第二页不足 5 条 → 没有更多了
    expect(moreButtons()).toHaveLength(0);
  });

  it('对照：首页 5 条全是活动任务且满页 → 按钮照常显示；全加载完（不足一页）→ 收起', async () => {
    folderWorkspace.folders = [F1];
    const page1 = Array.from({ length: 5 }, (_, i) => task(`p${i + 1}`, wall(T0 - (i + 1) * 60_000)));
    const page2 = [task('n1', wall(T0 - 400_000))];
    vi.mocked(listFolderTasks).mockResolvedValueOnce(page1).mockResolvedValueOnce(page2);
    mountTree();
    await expandFirstProject();
    expect(taskRows()).toHaveLength(5);
    expect(moreButtons()).toHaveLength(1);
    moreButtons()[0].click();
    await flush();
    expect(taskRows()).toHaveLength(6);
    expect(moreButtons()).toHaveLength(0);
  });
});

describe('FolderProjectRow：归档项目行', () => {
  interface RowEmitted {
    toggle: Mock<() => void>;
    newTask: Mock<(folder: AssistantFolderVo) => void>;
    uploadFolder: Mock<(folder: AssistantFolderVo) => void>;
    setArchived: Mock<(folder: AssistantFolderVo, archived: boolean) => void>;
  }
  function mountRow(folder: AssistantFolderVo): RowEmitted {
    const emitted: RowEmitted = {
      toggle: vi.fn<() => void>(),
      newTask: vi.fn<(folder: AssistantFolderVo) => void>(),
      uploadFolder: vi.fn<(folder: AssistantFolderVo) => void>(),
      setArchived: vi.fn<(folder: AssistantFolderVo, archived: boolean) => void>()
    };
    app = createApp({
      setup() {
        return () =>
          h(FolderProjectRow, {
            folder,
            onToggle: emitted.toggle,
            onNewTask: emitted.newTask,
            onUploadFolder: emitted.uploadFolder,
            onSetArchived: emitted.setArchived
          });
      }
    });
    mount();
    return emitted;
  }
  const opByTitle = (part: string) =>
    Array.from(document.querySelectorAll<HTMLElement>('.fpr-op')).find((b) => (b.getAttribute('title') ?? '').includes(part));
  async function openMenu(): Promise<HTMLElement[]> {
    (document.querySelector<HTMLElement>('.fpr-op[title="更多"]') as HTMLElement).click();
    await flush();
    return Array.from(document.querySelectorAll<HTMLElement>('.fpr-menu [role="menuitem"]'));
  }
  const ARCHIVED = { id: '9200000000000001008', name: '已归档项目', icon: null, pinned: false, archived: true } as AssistantFolderVo;

  it('归档项目行不再放「恢复」文字按钮（恢复走「…」菜单）', async () => {
    mountRow(ARCHIVED);
    await flush();
    expect(document.querySelector('.fpr-restore')).toBeNull();
    const items = await openMenu();
    expect(items.map((b) => b.textContent?.trim())).toEqual(['更改项目图标', '重命名', '上传文件夹', '置顶', '恢复']);
  });

  it('归档项目行：「新建任务」点了不新开任务，并说明原因', async () => {
    const emitted = mountRow(ARCHIVED);
    await flush();
    const btn = opByTitle('新建任务') as HTMLElement;
    expect(btn.getAttribute('aria-disabled')).toBe('true');
    expect(btn.getAttribute('title')).toContain('已归档');
    btn.click();
    await flush();
    expect(emitted.newTask).not.toHaveBeenCalled();
  });

  it('归档项目行：菜单里的「上传文件夹」点了不上传，并说明原因', async () => {
    const emitted = mountRow(ARCHIVED);
    await flush();
    const upload = (await openMenu()).find((b) => b.textContent?.trim() === '上传文件夹') as HTMLElement;
    expect(upload.getAttribute('aria-disabled')).toBe('true');
    expect(upload.getAttribute('title')).toContain('已归档');
    upload.click();
    await flush();
    expect(emitted.uploadFolder).not.toHaveBeenCalled();
  });

  it('对照：未归档项目行上这两个入口照常可用', async () => {
    const emitted = mountRow(F1);
    await flush();
    const btn = opByTitle('新建任务') as HTMLElement;
    expect(btn.getAttribute('aria-disabled')).toBeNull();
    btn.click();
    const upload = (await openMenu()).find((b) => b.textContent?.trim() === '上传文件夹') as HTMLElement;
    expect(upload.getAttribute('aria-disabled')).toBeNull();
    upload.click();
    await flush();
    expect(emitted.newTask).toHaveBeenCalledWith(F1);
    expect(emitted.uploadFolder).toHaveBeenCalledWith(F1);
  });

  it('「…」菜单里的「恢复」仍能把归档项目恢复', async () => {
    const emitted = mountRow(ARCHIVED);
    await flush();
    const restore = (await openMenu()).find((b) => b.textContent?.trim() === '恢复') as HTMLElement;
    restore.click();
    await flush();
    expect(emitted.setArchived).toHaveBeenCalledWith(ARCHIVED, false);
  });
});

describe('项目信息卡：不遮挡输入区（计划 F3「不遮挡任务文字 / 输入区」）', () => {
  /** jsdom 没有 matchMedia：假装这是有鼠标的设备（触屏不弹信息卡） */
  function pretendHoverDevice(): () => void {
    const before = Object.getOwnPropertyDescriptor(window, 'matchMedia');
    Object.defineProperty(window, 'matchMedia', {
      configurable: true,
      writable: true,
      value: vi.fn().mockReturnValue({ matches: true })
    });
    return () => {
      if (before) {
        Object.defineProperty(window, 'matchMedia', before);
      } else {
        delete (window as { matchMedia?: unknown }).matchMedia;
      }
    };
  }
  /** 悬停 300ms 才弹（计时器是真的，只接管了 Date） */
  const wait = (ms: number) => new Promise<void>((r) => setTimeout(r, ms));
  const COMPOSER: CardAnchor = { left: 300, top: 560, right: 1000, bottom: 680 };
  const infoCard = () => document.querySelector<HTMLElement>('.fic');
  const cardTop = () => Number.parseInt(infoCard()?.style.top ?? '', 10);
  /** 把项目行的屏幕位置钉死（jsdom 量不出真实布局），再让鼠标移上去 */
  function hoverRow(top: number) {
    const row = projectRows()[0];
    row.getBoundingClientRect = () =>
      ({ left: 8, top, right: 256, bottom: top + 32, width: 248, height: 32, x: 8, y: top, toJSON: () => ({}) }) as DOMRect;
    row.dispatchEvent(new MouseEvent('mouseenter'));
  }

  it('默认位置压到输入框 → 卡片改放到输入框上方（下方放不下）', async () => {
    const restore = pretendHoverDevice();
    try {
      folderWorkspace.folders = [F1];
      mountTree({ infoAvoid: () => COMPOSER });
      await flush();
      // 项目行在 y=500：默认卡片 500..690 压到输入框 560..680；上方 560-8-190=362 放得下，下方 680+8 再加 190 超出 768
      hoverRow(500);
      await wait(360);
      await flush();
      expect(infoCard()).not.toBeNull();
      expect(cardTop()).toBe(362);
      expect(cardTop() + 190 <= COMPOSER.top || cardTop() >= COMPOSER.bottom).toBe(true);
    } finally {
      restore();
    }
  });

  it('上 / 下都放得下时取离项目行近的一侧', async () => {
    const restore = pretendHoverDevice();
    try {
      folderWorkspace.folders = [F1, F2];
      // 输入框挪到屏幕中段 300..400：上方候选 102、下方候选 408
      const mid: CardAnchor = { left: 300, top: 300, right: 1000, bottom: 400 };
      mountTree({ infoAvoid: () => mid });
      await flush();
      // 行在 150：离上方 102 更近 → 102
      hoverRow(150);
      await wait(360);
      await flush();
      expect(cardTop()).toBe(102);

      // 换到第二行（320）：离下方 408 更近 → 408
      const row = projectRows()[1];
      row.getBoundingClientRect = () =>
        ({ left: 8, top: 320, right: 256, bottom: 352, width: 248, height: 32, x: 8, y: 320, toJSON: () => ({}) }) as DOMRect;
      row.dispatchEvent(new MouseEvent('mouseenter'));
      await wait(360);
      await flush();
      expect(cardTop()).toBe(408);
    } finally {
      restore();
    }
  });

  it('输入框收起（拿不到位置）或卡片本来就压不到 → 保持贴项目行的默认位置', async () => {
    const restore = pretendHoverDevice();
    try {
      folderWorkspace.folders = [F1];
      const t = mountTree({ infoAvoid: () => null });
      await flush();
      hoverRow(500);
      await wait(360);
      await flush();
      expect(cardTop()).toBe(500);

      projectRows()[0].dispatchEvent(new MouseEvent('mouseleave'));
      await wait(200);
      await flush();
      expect(infoCard()).toBeNull();

      // 输入框在别处（100..200），默认位置 500..690 压不到 → 不挪
      (t.props as { infoAvoid?: () => CardAnchor | null }).infoAvoid = () => ({ left: 300, top: 100, right: 1000, bottom: 200 });
      hoverRow(500);
      await wait(360);
      await flush();
      expect(cardTop()).toBe(500);
    } finally {
      restore();
    }
  });

  it('Q5-1 D16：焦点在菜单首项时按 Esc，最内层关菜单并把焦点还给「更多」按钮，不传到页面 Esc 分层', async () => {
    folderWorkspace.folders = [F1];
    mountTree();
    await flush();
    const more = document.querySelector<HTMLButtonElement>('.fpr-op[aria-label="更多项目操作"]') as HTMLButtonElement;
    more.click();
    await flush();
    expect(document.querySelector('.fpr-menu')).not.toBeNull();
    const first = document.querySelector<HTMLButtonElement>('.fpr-menu [role="menuitem"]') as HTMLButtonElement;
    expect(document.activeElement).toBe(first);
    let pageEsc = 0;
    const onDoc = (e: KeyboardEvent) => {
      if (e.key === 'Escape') pageEsc += 1;
    };
    document.addEventListener('keydown', onDoc);
    try {
      // 真实按键派发在焦点元素（菜单项）上，沿冒泡会到菜单 div 与 document
      first.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }));
      await flush();
    } finally {
      document.removeEventListener('keydown', onDoc);
    }
    expect(document.querySelector('.fpr-menu')).toBeNull();
    expect(document.activeElement).toBe(more);
    // 页面级 Esc 分层（document 冒泡）不应收到，避免顺带关别的层或停流
    expect(pageEsc).toBe(0);
  });

  it('打开「…」菜单时信息卡关掉；菜单开着时指针回到行上也不再弹卡（两层浮层不叠在一起）', async () => {
    const restore = pretendHoverDevice();
    try {
      folderWorkspace.folders = [F1];
      mountTree();
      await flush();
      hoverRow(300);
      await wait(360);
      await flush();
      expect(infoCard()).not.toBeNull();

      (document.querySelector<HTMLButtonElement>('.fpr-op[title="更多"]') as HTMLButtonElement).click();
      await flush();
      expect(document.querySelector('.fpr-menu')).not.toBeNull();
      expect(infoCard()).toBeNull();

      // 指针从菜单移回行上（先 leave 再 enter）：菜单还开着 → 不弹卡
      const row = projectRows()[0];
      row.dispatchEvent(new MouseEvent('mouseleave'));
      row.dispatchEvent(new MouseEvent('mouseenter'));
      await wait(360);
      await flush();
      expect(infoCard()).toBeNull();

      // 关掉菜单后再悬停：卡片照常弹
      document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
      await flush();
      expect(document.querySelector('.fpr-menu')).toBeNull();
      row.dispatchEvent(new MouseEvent('mouseleave'));
      row.dispatchEvent(new MouseEvent('mouseenter'));
      await wait(360);
      await flush();
      expect(infoCard()).not.toBeNull();
    } finally {
      restore();
    }
  });

  it('量到卡片真实高度后按真实高度避让（不再按保守的 190 高把卡片多挪 100px）', async () => {
    const restore = pretendHoverDevice();
    const store = folderWorkspace as unknown as { infoCache: Record<string, unknown> };
    try {
      folderWorkspace.folders = [F1];
      mountTree({ infoAvoid: () => COMPOSER });
      await flush();
      hoverRow(520);
      await wait(360);
      await flush();
      // jsdom 量不出高度（offsetHeight 恒为 0）→ 先按保守值 190：上方候选 560-8-190=362
      expect(cardTop()).toBe(362);
      // 浏览器里这张卡真实高 90：把量到的值喂给卡片元素，再改一下数据触发重新量
      const el = infoCard() as HTMLElement;
      Object.defineProperty(el, 'offsetHeight', { configurable: true, get: () => 90 });
      store.infoCache = {
        [F1.id]: {
          info: { id: F1.id, name: '周会材料', icon: null, locationLabel: '项目文件夹', fileCount: 3, totalBytes: 1024, updatedAt: wall(T0 - 60_000) },
          at: T0
        }
      };
      await flush();
      await flush();
      expect(cardTop()).toBe(560 - 8 - 90);
    } finally {
      store.infoCache = {};
      restore();
    }
  });
});

describe('归档项目下的任务行', () => {
  it('标题照常显示并带时间；每一行不放「项目已归档」标签和「恢复项目」按钮', async () => {
    const archived = { id: '9200000000000001008', name: '已归档的旧项目', icon: null, pinned: false, archived: true } as AssistantFolderVo;
    folderWorkspace.folders = [archived];
    vi.mocked(listFolderTasks).mockResolvedValue([
      task('a1', wall(T0 - 3_600_000), { title: '旧项目任务一' }),
      task('a2', wall(T0 - 7_200_000), { title: '旧项目任务二' })
    ]);
    mountTree();
    await flush();
    (document.querySelector<HTMLElement>('.fpt-arch-hd') as HTMLElement).click();
    await flush();
    (document.querySelector<HTMLElement>('.fpr.is-archived .fpr-main') as HTMLElement).click();
    await flush();
    const rows = taskRows();
    expect(rows.length).toBe(2);
    expect(rows.every((r) => r.classList.contains('is-archived'))).toBe(true);
    expect(rows.map((r) => r.querySelector('.ftr-title')?.textContent)).toEqual(['旧项目任务一', '旧项目任务二']);
    expect(rows.every((r) => !!r.querySelector('.ftr-time')?.textContent)).toBe(true);
    expect(document.querySelector('.ftr-archived')).toBeNull();
    expect(document.querySelector('.ftr-restore')).toBeNull();
    expect(document.body.textContent).not.toContain('恢复项目');
  });
});

describe('可见元素来源对账（板上文字没写的不落地）', () => {
  it('项目行不带原生 title 提示（信息卡已显示完整项目名，不再叠一层系统提示）', () => {
    const main = rowSrc.slice(rowSrc.indexOf('class="fpr-main"'), rowSrc.indexOf('<span class="fpr-name">'));
    expect(main.length).toBeGreaterThan(0);
    expect(main).not.toContain(':title=');
  });

  it('置顶项目：悬停时行首图标换成图钉；行尾图钉默认不显示、只在触屏常显', () => {
    expect(rowSrc).toContain('class="fpr-ico-pin"');
    const style = rowSrc.slice(rowSrc.indexOf('<style lang="scss" scoped>'), rowSrc.indexOf('<style lang="scss">'));
    expect(style).toContain('&.is-pinned:hover');
    expect(style).toMatch(/\.fpr-ico-main\s*\{[^}]*opacity:\s*0;/);
    const pinBlock = style.slice(style.indexOf('.fpr-pin {'), style.indexOf('.fpr-upbar {'));
    expect(pinBlock).toContain('display: none;');
    const touch = style.slice(style.indexOf('@media (hover: none)'));
    expect(touch).toContain('display: inline-flex;');
  });

  it('「项目」分组标题右侧不放项目计数（模拟图有、板上文字没写）', () => {
    expect(treeSrc).not.toContain('fpt-count');
  });
});
