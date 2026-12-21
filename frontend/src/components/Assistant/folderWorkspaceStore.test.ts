/**
 * 项目工作区共享状态（folderWorkspaceStore，契约 §5）：左栏项目树 / 输入区顶行 / 文件面板
 * 共用的那份状态的守卫。纯状态机 + 注入时钟（接口全 mock，不碰网络）。
 * 守：列表加载去重 / 旧响应不覆盖 / 失败保留旧列表；草稿与已打开会话的上下文口径；
 * 写操作成功后重拉、归档清草稿归属；信息卡 30s 缓存 / 并发合并 / 失败不回假 0；
 * 草稿保护注册与注销；换作用域 reset。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { BusinessError } from '@/utils/businessError';

vi.mock('@/api/smartdock/assistant/folder', () => ({
  listFolders: vi.fn(),
  getFolderInfo: vi.fn(),
  renameFolder: vi.fn(),
  pinFolder: vi.fn(),
  archiveFolder: vi.fn(),
  updateFolderIcon: vi.fn()
}));

import {
  archiveFolder,
  getFolderInfo,
  listFolders,
  pinFolder,
  renameFolder,
  updateFolderIcon,
  type AssistantFolderInfoVo,
  type AssistantFolderVo
} from '@/api/smartdock/assistant/folder';
import { FOLDER_INFO_TTL_MS, createFolderWorkspaceStore, folderKey } from './folderWorkspaceStore';

function folder(id: number | string, over: Partial<AssistantFolderVo> = {}): AssistantFolderVo {
  return { id, name: `项目${id}`, icon: null, pinned: false, archived: false, taskCount: 2, updatedAt: '2026-12-20 10:00:00', ...over };
}

function info(id: number | string, fileCount = 3): AssistantFolderInfoVo {
  return { id, name: `项目${id}`, icon: null, locationLabel: '项目文件夹', fileCount, totalBytes: 1234, updatedAt: '2026-12-20 10:00:00' };
}

function deferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (reason?: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

/** 等微任务队列排空（store 里 then/finally 链有 2–3 跳） */
async function settle() {
  for (let i = 0; i < 6; i++) {
    await Promise.resolve();
  }
}

const api = { listFolders, getFolderInfo, renameFolder, pinFolder, archiveFolder, updateFolderIcon };

beforeEach(() => {
  vi.clearAllMocks();
  vi.mocked(listFolders).mockResolvedValue([]);
  vi.mocked(getFolderInfo).mockResolvedValue(info('1'));
  vi.mocked(renameFolder).mockResolvedValue(folder('1', { name: '新名' }));
  vi.mocked(updateFolderIcon).mockResolvedValue(folder('1', { icon: '🚀' }));
  vi.mocked(pinFolder).mockResolvedValue(undefined);
  vi.mocked(archiveFolder).mockResolvedValue(undefined);
});

describe('项目列表', () => {
  it('load 成功：写入 folders / loaded 并清 error；始终连归档项目一起要', async () => {
    const s = createFolderWorkspaceStore();
    vi.mocked(listFolders).mockResolvedValue([folder('1'), folder('2', { archived: true })]);
    await s.load();
    expect(listFolders).toHaveBeenCalledWith(true);
    expect(s.folders.map((f) => folderKey(f.id))).toEqual(['1', '2']);
    expect(s.loaded).toBe(true);
    expect(s.loading).toBe(false);
    expect(s.error).toBeNull();
  });

  it('load 失败：error 给人话并保留上一次列表；一次都没拉成时 loaded 仍是 false', async () => {
    const s = createFolderWorkspaceStore();
    vi.mocked(listFolders).mockResolvedValueOnce([folder('1')]);
    await s.load();
    vi.mocked(listFolders).mockRejectedValueOnce(new BusinessError(500, '网络断了'));
    await s.load(true);
    expect(s.error).toBe('网络断了');
    expect(s.folders).toHaveLength(1);
    expect(s.loaded).toBe(true);

    const fresh = createFolderWorkspaceStore();
    vi.mocked(listFolders).mockRejectedValueOnce({ msg: '没有权限' });
    await fresh.load();
    expect(fresh.error).toBe('没有权限');
    expect(fresh.loaded).toBe(false);
    vi.mocked(listFolders).mockRejectedValueOnce('boom');
    await fresh.load(true);
    expect(fresh.error).toBe('项目列表读取失败');
    // 普通错误（断网 / 超时时浏览器给的英文原话）不直接给用户看，一律用兜底人话
    vi.mocked(listFolders).mockRejectedValueOnce(new Error('Network Error'));
    await fresh.load(true);
    expect(fresh.error).toBe('项目列表读取失败');
  });

  it('load 并发去重：进行中再调复用同一个请求；force=true 另起一个', async () => {
    const s = createFolderWorkspaceStore();
    const first = deferred<AssistantFolderVo[]>();
    vi.mocked(listFolders).mockReturnValueOnce(first.promise);
    const p1 = s.load();
    const p2 = s.load();
    expect(listFolders).toHaveBeenCalledTimes(1);
    expect(p1).toBe(p2);
    expect(s.loading).toBe(true);

    const second = deferred<AssistantFolderVo[]>();
    vi.mocked(listFolders).mockReturnValueOnce(second.promise);
    const p3 = s.load(true);
    expect(listFolders).toHaveBeenCalledTimes(2);

    second.resolve([folder('2')]);
    await settle();
    first.resolve([folder('1')]);
    await Promise.all([p1, p3]);
    // 先发的旧请求晚归：不能把新结果盖回去
    expect(s.folders.map((f) => folderKey(f.id))).toEqual(['2']);
    expect(s.loading).toBe(false);
  });

  it('folderById / folderKey：数字与字符串 id 归一成同一个键；空值归 null', async () => {
    const s = createFolderWorkspaceStore();
    vi.mocked(listFolders).mockResolvedValueOnce([folder('910000000000000001')]);
    await s.load();
    expect(folderKey(undefined)).toBeNull();
    expect(folderKey('')).toBeNull();
    expect(folderKey(12)).toBe('12');
    // 雪花 id 按字符串原样比较：一旦被转成数字就已经丢精度（…001 变成 …000），所以全链路只认字符串
    expect(folderKey(910000000000000001)).toBe('910000000000000000');
    expect(s.folderById(910000000000000001 as unknown as string)).toBeUndefined();
    expect(s.folderById('910000000000000001')?.name).toBe('项目910000000000000001');
    expect(s.folderById('404')).toBeUndefined();
    expect(s.folderById(null)).toBeUndefined();
  });
});

describe('当前上下文', () => {
  it('初始是空白草稿：draftMode / 无项目 / 非只读', () => {
    const s = createFolderWorkspaceStore();
    expect(s.draftMode).toBe(true);
    expect(s.currentFolderId).toBeNull();
    expect(s.currentFolder).toBeNull();
    expect(s.readonly).toBe(false);
  });

  it('enterConversation：离开草稿态，currentFolderId 取会话的项目；普通任务仍为 null', async () => {
    const s = createFolderWorkspaceStore();
    s.startDraft('9');
    vi.mocked(listFolders).mockResolvedValueOnce([folder('1')]);
    await s.load();
    s.enterConversation('t-1', '1');
    expect(s.draftMode).toBe(false);
    expect(s.threadId).toBe('t-1');
    expect(s.currentFolderId).toBe('1');
    expect(s.currentFolder?.name).toBe('项目1');
    // 草稿里原先选的项目不影响已打开的会话
    expect(s.draftFolderId).toBe('9');
    s.enterConversation('t-2', null);
    expect(s.currentFolderId).toBeNull();
    expect(s.currentFolder).toBeNull();
  });

  it('startDraft(folderId)：新任务草稿归属该项目；startDraft() 不继承任何项目', async () => {
    const s = createFolderWorkspaceStore();
    s.enterConversation('t-1', '5', { archived: true });
    s.startDraft('5');
    expect(s.draftMode).toBe(true);
    expect(s.threadId).toBeNull();
    expect(s.currentFolderId).toBe('5');
    expect(s.readonly).toBe(false);
    s.startDraft();
    expect(s.currentFolderId).toBeNull();
  });

  it('setDraftFolder：只在草稿态生效，相同值返回 false', () => {
    const s = createFolderWorkspaceStore();
    expect(s.setDraftFolder('3')).toBe(true);
    expect(s.draftFolderId).toBe('3');
    // 运行时兼容数字 id（folderKey 统一转字符串）：同一个项目换数字写法也算「相同值」
    expect(s.setDraftFolder(3 as unknown as string)).toBe(false);
    expect(s.setDraftFolder(null)).toBe(true);
    expect(s.draftFolderId).toBeNull();
    s.enterConversation('t-1', null);
    expect(s.setDraftFolder('4')).toBe(false);
    expect(s.draftFolderId).toBeNull();
  });

  it('只读回放：会话已归档、或它所属的项目已归档；草稿永远不算只读', async () => {
    const s = createFolderWorkspaceStore();
    vi.mocked(listFolders).mockResolvedValueOnce([folder('1', { archived: true }), folder('2')]);
    await s.load();
    s.enterConversation('t-1', '1');
    expect(s.readonly).toBe(true);
    s.enterConversation('t-2', '2');
    expect(s.readonly).toBe(false);
    s.enterConversation('t-3', '2', { archived: true });
    expect(s.readonly).toBe(true);
    s.startDraft('1');
    expect(s.readonly).toBe(false);
    // 项目行不在列表里（没加载到 / 已删）时不瞎判只读，由后端 403 兜底
    s.enterConversation('t-4', '404');
    expect(s.readonly).toBe(false);
    expect(s.currentFolder).toBeNull();
  });
});

describe('写操作', () => {
  it('rename / setIcon：调接口 → 重拉列表 → 返回接口结果', async () => {
    const s = createFolderWorkspaceStore();
    vi.mocked(listFolders).mockResolvedValue([folder('1')]);
    await s.load();
    expect(await s.rename('1', '新名')).toEqual(folder('1', { name: '新名' }));
    expect(renameFolder).toHaveBeenCalledWith('1', '新名');
    expect(listFolders).toHaveBeenCalledTimes(2);
    expect(await s.setIcon('1', '🚀')).toEqual(folder('1', { icon: '🚀' }));
    expect(updateFolderIcon).toHaveBeenCalledWith('1', '🚀');
    expect(listFolders).toHaveBeenCalledTimes(3);
  });

  it('setPinned / setArchived：调接口 → 重拉列表', async () => {
    const s = createFolderWorkspaceStore();
    vi.mocked(listFolders).mockResolvedValue([]);
    await s.setPinned('1', true);
    expect(pinFolder).toHaveBeenCalledWith('1', true);
    expect(listFolders).toHaveBeenCalledTimes(1);
    await s.setArchived('1', false);
    expect(archiveFolder).toHaveBeenCalledWith('1', false);
    expect(listFolders).toHaveBeenCalledTimes(2);
  });

  it('归档草稿所在的项目：draftFolderId 清空（新任务不再继承）；恢复归档不动上下文', async () => {
    const s = createFolderWorkspaceStore();
    vi.mocked(listFolders).mockResolvedValue([]);
    s.startDraft('7');
    await s.setArchived('8', true);
    expect(s.draftFolderId).toBe('7');
    await s.setArchived('7', true);
    expect(s.draftFolderId).toBeNull();
    s.startDraft('7');
    await s.setArchived('7', false);
    expect(s.draftFolderId).toBe('7');
  });

  it('reset 之后晚归的写操作不重拉列表、不改新作用域的草稿归属', async () => {
    const s = createFolderWorkspaceStore();
    const renameReq = deferred<AssistantFolderVo>();
    vi.mocked(renameFolder).mockReturnValueOnce(renameReq.promise);
    const pRename = s.rename('1', '新名');
    s.reset();
    renameReq.resolve(folder('1', { name: '新名' }));
    await expect(pRename).resolves.toEqual(folder('1', { name: '新名' }));
    await settle();
    expect(listFolders).not.toHaveBeenCalled();
    expect(s.loaded).toBe(false);

    const pinReq = deferred<void>();
    vi.mocked(pinFolder).mockReturnValueOnce(pinReq.promise);
    const pPin = s.setPinned('2', true);
    s.reset();
    pinReq.resolve();
    await pPin;
    await settle();
    expect(listFolders).not.toHaveBeenCalled();

    const iconReq = deferred<AssistantFolderVo>();
    vi.mocked(updateFolderIcon).mockReturnValueOnce(iconReq.promise);
    const pIcon = s.setIcon('3', '🚀');
    s.reset();
    iconReq.resolve(folder('3', { icon: '🚀' }));
    await expect(pIcon).resolves.toEqual(folder('3', { icon: '🚀' }));
    await settle();
    expect(listFolders).not.toHaveBeenCalled();

    const archiveReq = deferred<void>();
    vi.mocked(archiveFolder).mockReturnValueOnce(archiveReq.promise);
    const pArchive = s.setArchived('7', true);
    s.reset();
    s.startDraft('7');
    archiveReq.resolve();
    await pArchive;
    await settle();
    expect(listFolders).not.toHaveBeenCalled();
    expect(s.draftFolderId).toBe('7');
  });

  it('接口失败：错误原样抛给调用方，不重拉列表', async () => {
    const s = createFolderWorkspaceStore();
    const boom = new Error('项目名称须为 1-60 个字');
    vi.mocked(renameFolder).mockRejectedValueOnce(boom);
    await expect(s.rename('1', '')).rejects.toBe(boom);
    vi.mocked(archiveFolder).mockRejectedValueOnce(boom);
    await expect(s.setArchived('1', true)).rejects.toBe(boom);
    expect(listFolders).not.toHaveBeenCalled();
  });
});

describe('信息卡缓存', () => {
  it('首次发接口并写缓存；30 秒内再要不再发', async () => {
    let clock = 1_000_000;
    const s = createFolderWorkspaceStore({ now: () => clock });
    expect(s.peekInfo('1')).toBeNull();
    expect(await s.getInfo('1')).toEqual(info('1'));
    expect(getFolderInfo).toHaveBeenCalledTimes(1);
    expect(s.peekInfo('1')).toEqual(info('1'));
    clock += FOLDER_INFO_TTL_MS - 1;
    expect(await s.getInfo('1')).toEqual(info('1'));
    expect(getFolderInfo).toHaveBeenCalledTimes(1);
  });

  it('超过 30 秒缓存过期重新请求；force=true 跳过缓存', async () => {
    let clock = 1_000_000;
    const s = createFolderWorkspaceStore({ now: () => clock });
    await s.getInfo('1');
    vi.mocked(getFolderInfo).mockResolvedValueOnce(info('1', 9));
    clock += FOLDER_INFO_TTL_MS;
    expect(s.peekInfo('1')).toBeNull();
    expect((await s.getInfo('1'))?.fileCount).toBe(9);
    expect(getFolderInfo).toHaveBeenCalledTimes(2);
    vi.mocked(getFolderInfo).mockResolvedValueOnce(info('1', 12));
    expect((await s.getInfo('1', { force: true }))?.fileCount).toBe(12);
    expect(getFolderInfo).toHaveBeenCalledTimes(3);
  });

  it('同项目并发请求只发一次，拿到同一份', async () => {
    const s = createFolderWorkspaceStore();
    const d = deferred<AssistantFolderInfoVo>();
    vi.mocked(getFolderInfo).mockReturnValueOnce(d.promise);
    const p1 = s.getInfo('1');
    const p2 = s.getInfo('1');
    expect(getFolderInfo).toHaveBeenCalledTimes(1);
    expect(s.infoLoading['1']).toBe(true);
    d.resolve(info('1', 4));
    const [a, b] = await Promise.all([p1, p2]);
    expect(a).toEqual(b);
    expect(a?.fileCount).toBe(4);
    expect(s.infoLoading['1']).toBe(false);
    vi.mocked(getFolderInfo).mockResolvedValueOnce(info('2'));
    await s.getInfo('2');
    expect(getFolderInfo).toHaveBeenCalledTimes(2);
  });

  it('读取失败：返回 null、infoError 给原因、不写假 0；旧缓存保留但过期后照样失败', async () => {
    let clock = 1_000_000;
    const s = createFolderWorkspaceStore({ now: () => clock });
    vi.mocked(getFolderInfo).mockRejectedValueOnce({ msg: '项目不存在' });
    expect(await s.getInfo('1')).toBeNull();
    expect(s.infoError['1']).toBe('项目不存在');
    expect(s.infoCache['1']).toBeUndefined();
    expect(s.peekInfo('1')).toBeNull();

    vi.mocked(getFolderInfo).mockResolvedValueOnce(info('1'));
    expect(await s.getInfo('1')).toEqual(info('1'));
    expect(s.infoError['1']).toBeNull();
    clock += FOLDER_INFO_TTL_MS + 1;
    vi.mocked(getFolderInfo).mockRejectedValueOnce('boom');
    expect(await s.getInfo('1')).toBeNull();
    expect(s.infoError['1']).toBe('读取失败');
    expect(s.peekInfo('1')).toBeNull();
  });

  it('reset 之后晚归的成功响应不落账：返回 null、不写 infoCache / infoError', async () => {
    const s = createFolderWorkspaceStore();
    const d = deferred<AssistantFolderInfoVo>();
    vi.mocked(getFolderInfo).mockReturnValueOnce(d.promise);
    const p = s.getInfo('9007199254740993');
    s.reset();
    d.resolve(info('9007199254740993', 7));
    await expect(p).resolves.toBeNull();
    await settle();
    expect(s.infoCache).toEqual({});
    expect(s.infoError).toEqual({});
    expect(s.infoLoading).toEqual({});
    expect(s.peekInfo('9007199254740993')).toBeNull();
  });

  it('reset 之后晚归的失败响应不污染新作用域的 infoError：返回 null', async () => {
    const s = createFolderWorkspaceStore();
    const d = deferred<AssistantFolderInfoVo>();
    vi.mocked(getFolderInfo).mockReturnValueOnce(d.promise);
    const p = s.getInfo('1');
    s.reset();
    d.reject({ msg: '旧账号项目不存在' });
    await expect(p).resolves.toBeNull();
    await settle();
    expect(s.infoError).toEqual({});
    expect(s.infoLoading).toEqual({});
    expect(s.infoCache).toEqual({});
  });

  it('load 刷新列表不会把在途 getInfo 判成过期（代数只在 reset 递增）', async () => {
    const s = createFolderWorkspaceStore();
    const d = deferred<AssistantFolderInfoVo>();
    vi.mocked(getFolderInfo).mockReturnValueOnce(d.promise);
    const p = s.getInfo('1');
    vi.mocked(listFolders).mockResolvedValueOnce([folder('1')]);
    await s.load(true);
    d.resolve(info('1', 6));
    await expect(p).resolves.toEqual(info('1', 6));
    await settle();
    expect(s.infoCache['1']?.info).toEqual(info('1', 6));
    expect(s.infoError['1']).toBeNull();
  });

  it('reset 后新作用域重新请求同项目：正常落账；旧请求晚归不覆盖、不误删新在途项', async () => {
    const s = createFolderWorkspaceStore();
    const oldReq = deferred<AssistantFolderInfoVo>();
    const newReq = deferred<AssistantFolderInfoVo>();
    vi.mocked(getFolderInfo).mockReturnValueOnce(oldReq.promise).mockReturnValueOnce(newReq.promise);
    const oldP = s.getInfo('1');
    s.reset();
    const newP = s.getInfo('1');
    expect(getFolderInfo).toHaveBeenCalledTimes(2);
    expect(s.infoLoading['1']).toBe(true);

    oldReq.resolve(info('1', 3));
    await expect(oldP).resolves.toBeNull();
    await settle();
    // 旧请求的 finally 不能把新请求的在途标记 / 在途项清掉
    expect(s.infoLoading['1']).toBe(true);
    expect(s.infoCache['1']).toBeUndefined();
    expect(s.infoError['1']).toBeNull();

    newReq.resolve(info('1', 8));
    await expect(newP).resolves.toEqual(info('1', 8));
    expect(s.peekInfo('1')).toEqual(info('1', 8));
    expect(s.infoLoading['1']).toBe(false);
  });

  it('invalidateInfo：单个作废 / 全部作废', async () => {
    let clock = 1_000_000;
    const s = createFolderWorkspaceStore({ now: () => clock });
    await s.getInfo('1');
    await s.getInfo('2');
    s.invalidateInfo('1');
    expect(s.peekInfo('1')).toBeNull();
    expect(s.peekInfo('2')).not.toBeNull();
    s.invalidateInfo();
    expect(s.peekInfo('2')).toBeNull();
    clock += 1;
    await s.getInfo('1');
    expect(getFolderInfo).toHaveBeenCalledTimes(3);
  });
});

describe('草稿保护', () => {
  it('没注册处理函数：直接放行', async () => {
    const s = createFolderWorkspaceStore();
    await expect(s.confirmDraftChange('new')).resolves.toBe(true);
  });

  it('注册后按处理函数的结果走（带上场景）；注销后放行', async () => {
    const s = createFolderWorkspaceStore();
    const guard = vi.fn(async (kind: string) => kind !== 'switch');
    const off = s.registerDraftGuard(guard);
    await expect(s.confirmDraftChange('new')).resolves.toBe(true);
    await expect(s.confirmDraftChange('switch')).resolves.toBe(false);
    expect(guard).toHaveBeenCalledWith('switch');
    // 后注册的覆盖先注册的；先注册的注销函数不动现在生效的那个
    const second = vi.fn(() => false);
    s.registerDraftGuard(second);
    off();
    await expect(s.confirmDraftChange('new')).resolves.toBe(false);
    expect(second).toHaveBeenCalledTimes(1);
  });

  it('处理函数自己出错：按不切处理，不让草稿丢', async () => {
    const s = createFolderWorkspaceStore();
    s.registerDraftGuard(() => {
      throw new Error('弹窗挂了');
    });
    await expect(s.confirmDraftChange('new')).resolves.toBe(false);
  });
});

describe('reset', () => {
  it('清空列表 / 上下文 / 缓存；草稿保护不随 reset 清空（归注册方注销）；reset 前发出的请求晚归不写回', async () => {
    const s = createFolderWorkspaceStore();
    const guard = vi.fn(() => false);
    const off = s.registerDraftGuard(guard);
    vi.mocked(listFolders).mockResolvedValueOnce([folder('1')]);
    await s.load();
    await s.getInfo('1');
    s.enterConversation('t-1', '1', { archived: true });

    const late = deferred<AssistantFolderVo[]>();
    vi.mocked(listFolders).mockReturnValueOnce(late.promise);
    const p = s.load(true);
    s.reset();
    late.resolve([folder('2')]);
    await p;
    expect(s.folders).toEqual([]);
    expect(s.loaded).toBe(false);
    expect(s.loading).toBe(false);
    expect(s.error).toBeNull();
    expect(s.threadId).toBeNull();
    expect(s.draftMode).toBe(true);
    expect(s.currentFolderId).toBeNull();
    expect(s.readonly).toBe(false);
    expect(s.infoCache).toEqual({});
    // 守卫属于挂载它的输入区组件：reset 清掉后组件还记着「已注册」，整段会话再也装不回来 → 切作用域后草稿保护失效
    await expect(s.confirmDraftChange('new')).resolves.toBe(false);
    expect(guard).toHaveBeenCalledWith('new');
    // 只有注册方拿到的注销函数能放行
    off();
    await expect(s.confirmDraftChange('new')).resolves.toBe(true);
  });
});
