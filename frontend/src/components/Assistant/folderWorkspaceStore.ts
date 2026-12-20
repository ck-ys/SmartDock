/**
 * 项目（文件工作区）共享状态（项目工作区契约 v1.1 §5，2026-12-20）。
 *
 * 一份状态给三处读：左栏项目树（AssistantWorkspace / FolderProjectTree）、输入区顶行
 * （Composer / ComposerFolderBar）、右侧文件面板（FilePanel）。这里只放状态与接口编排，
 * 不拼界面文案；界面文案由各组件按契约 §5.4 写死。
 *
 * 谁写谁读：
 * - 项目列表 folders：工作台加载；任何一次写操作（改名 / 置顶 / 归档 / 图标）成功后整体重拉，
 *   顺序以后端为准（置顶优先 → 更新时间倒序），前端不自己排序。
 * - 当前上下文（threadId / threadFolderId）：工作台在打开会话、新建任务时写；
 *   draftFolderId：Composer 的「选择项目」菜单、项目行「新建任务」、继承都会写。
 * - 信息卡缓存：按需请求 + 30 秒缓存，项目行悬停信息卡与输入区顶行「N 个文件」共用。
 * - 草稿保护：Composer 注册处理函数；工作台在切换 / 新建前调 confirmDraftChange。
 */
import { computed, reactive } from 'vue';
import { organizeErrorMessage } from './fileOrganize';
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

/** 雪花 id 超出 JS 安全整数范围，后端按字符串下发；前端一律按字符串比较 */
export type FolderId = string;

/** 信息卡缓存有效期（计划 F3-5：按需请求 + 30s 缓存） */
export const FOLDER_INFO_TTL_MS = 30_000;

/** 草稿保护的触发场景：new = 点新任务；switch = 打开旧任务；folder = 草稿换项目 */
export type DraftChangeKind = 'new' | 'switch' | 'folder';

/** 返回 false = 不许切（用户点了取消）；处理函数自己出错也按不切处理——宁可不动也不丢草稿 */
export type DraftGuard = (kind: DraftChangeKind) => Promise<boolean> | boolean;

export interface FolderInfoEntry {
  info: AssistantFolderInfoVo;
  at: number;
}

export interface FolderWorkspaceStore {
  /* ---- 项目列表 ---- */
  folders: AssistantFolderVo[];
  /** 至少成功拉过一次 */
  loaded: boolean;
  loading: boolean;
  /** 最近一次读取失败的人话原因（成功后清空） */
  error: string | null;
  /** 拉项目列表（含归档项目，界面自己按 archived 分组）；进行中时复用同一个请求，force=true 强制重拉 */
  load(force?: boolean): Promise<void>;
  folderById(id: FolderId | null | undefined): AssistantFolderVo | undefined;
  /* ---- 当前上下文 ---- */
  /** 已打开的真实会话号；null = 新任务草稿（第一句发出才落库） */
  threadId: string | null;
  /** 该会话所属项目；普通任务 = null */
  threadFolderId: FolderId | null;
  /** 该会话本身已归档（只读回放） */
  threadArchived: boolean;
  /** 新任务草稿选的项目；null = 不在项目中工作 */
  draftFolderId: FolderId | null;
  /** 是否新任务草稿（threadId 为空） */
  draftMode: boolean;
  /** 当前生效的项目：草稿取 draftFolderId，已打开会话取 threadFolderId */
  currentFolderId: FolderId | null;
  /** 当前项目在列表里的那一行（列表没加载到时为 null，界面按默认文件夹图标画） */
  currentFolder: AssistantFolderVo | null;
  /** 只读回放：会话已归档，或它所属的项目已归档（发送 / 写文件由后端 403，前端只做提示） */
  readonly: boolean;
  /** 打开已有会话（工作台调） */
  enterConversation(threadId: string, folderId: FolderId | null, opts?: { archived?: boolean }): void;
  /** 开始一条新任务草稿；folderId 非空 = 在该项目里新开任务（工作台 / Composer 调） */
  startDraft(folderId?: FolderId | null): void;
  /** 草稿换项目；只在草稿态生效，返回是否真的变了 */
  setDraftFolder(folderId: FolderId | null): boolean;
  /* ---- 写操作（任何界面触发；成功后重拉列表，失败把接口错误原样抛给调用方） ---- */
  rename(id: FolderId, name: string): Promise<AssistantFolderVo>;
  setPinned(id: FolderId, pinned: boolean): Promise<void>;
  setArchived(id: FolderId, archived: boolean): Promise<void>;
  setIcon(id: FolderId, icon: string | null): Promise<AssistantFolderVo>;
  /* ---- 信息卡缓存 ---- */
  infoCache: Record<string, FolderInfoEntry>;
  infoLoading: Record<string, boolean>;
  infoError: Record<string, string | null>;
  /** 同步看缓存里有没有新鲜的信息（不发请求） */
  peekInfo(id: FolderId): AssistantFolderInfoVo | null;
  /** 取项目信息：缓存新鲜直接给；否则发请求（同项目并发只发一次）；失败返回 null 并写 infoError */
  getInfo(id: FolderId, opts?: { force?: boolean }): Promise<AssistantFolderInfoVo | null>;
  /** 缓存作废（上传完成 / 追加文件后调）；不传 id = 全部作废 */
  invalidateInfo(id?: FolderId): void;
  /* ---- 草稿保护 ---- */
  /** Composer 挂载时注册，返回注销函数 */
  registerDraftGuard(guard: DraftGuard): () => void;
  /** 切换 / 新建前问一句：true = 可以切 */
  confirmDraftChange(kind: DraftChangeKind): Promise<boolean>;
  /* ---- 换账号 / 换作用域 / 工作台卸载 ---- */
  reset(): void;
}

/** 任意 id 归一成字符串键；空值归一成 null */
export function folderKey(id: number | string | null | undefined): FolderId | null {
  if (id === null || id === undefined || id === '') {
    return null;
  }
  return String(id);
}

/** 错误文字统一走 organizeErrorMessage：后端人话 → 业务错误自带的话 → 中文兜底（断网 / 网关出错时不把英文给用户看） */
function errText(e: unknown, fallback: string): string {
  return organizeErrorMessage(e, fallback);
}

function fresh(entry: FolderInfoEntry | undefined, at: number): boolean {
  return !!entry && at - entry.at < FOLDER_INFO_TTL_MS;
}

export function createFolderWorkspaceStore(deps: { now?: () => number } = {}): FolderWorkspaceStore {
  const now = deps.now ?? (() => Date.now());
  let clock = 0;
  // getInfo / 写操作的作用域代数：只在 reset() 递增（load() 的 clock 每次刷新列表都涨，不能共用）
  let scopeEpoch = 0;
  let inflightLoad: Promise<void> | null = null;
  const inflightInfo = new Map<FolderId, Promise<AssistantFolderInfoVo | null>>();
  let draftGuard: DraftGuard | null = null;

  const draftMode = computed(() => store.threadId === null);
  const currentFolderId = computed(() => (draftMode.value ? store.draftFolderId : store.threadFolderId));
  const currentFolder = computed(() => {
    const id = currentFolderId.value;
    return id === null ? null : (store.folders.find((f) => folderKey(f.id) === id) ?? null);
  });
  const readonly = computed(() => {
    if (draftMode.value) {
      return false;
    }
    if (store.threadArchived) {
      return true;
    }
    return folderById(store.threadFolderId)?.archived === true;
  });

  function folderById(id: FolderId | null | undefined): AssistantFolderVo | undefined {
    const key = folderKey(id);
    return key === null ? undefined : store.folders.find((f) => folderKey(f.id) === key);
  }

  function load(force = false): Promise<void> {
    if (inflightLoad && !force) {
      return inflightLoad;
    }
    const seq = ++clock;
    store.loading = true;
    inflightLoad = listFolders(true)
      .then((rows) => {
        // 旧请求晚归不覆盖新结果（重置作用域 / 强制重拉之后到达的一律丢弃）
        if (seq !== clock) {
          return;
        }
        store.folders = Array.isArray(rows) ? rows : [];
        store.loaded = true;
        store.error = null;
      })
      .catch((e: unknown) => {
        if (seq !== clock) {
          return;
        }
        // 读取失败保留上一次的列表；没拉过就是空列表，界面按 error 提示
        store.error = errText(e, '项目列表读取失败');
      })
      .finally(() => {
        if (seq === clock) {
          store.loading = false;
          inflightLoad = null;
        }
      });
    return inflightLoad;
  }

  function enterConversation(threadId: string, folderId: FolderId | null, opts: { archived?: boolean } = {}): void {
    store.threadId = threadId;
    store.threadFolderId = folderKey(folderId);
    store.threadArchived = opts.archived === true;
  }

  function startDraft(folderId?: FolderId | null): void {
    store.threadId = null;
    store.threadFolderId = null;
    store.threadArchived = false;
    store.draftFolderId = folderKey(folderId);
  }

  function setDraftFolder(folderId: FolderId | null): boolean {
    if (!draftMode.value) {
      return false;
    }
    const next = folderKey(folderId);
    if (next === store.draftFolderId) {
      return false;
    }
    store.draftFolderId = next;
    return true;
  }

  async function rename(id: FolderId, name: string): Promise<AssistantFolderVo> {
    const epoch = scopeEpoch;
    const row = await renameFolder(id, name);
    if (epoch !== scopeEpoch) {
      return row;
    }
    await load(true);
    return row;
  }

  async function setPinned(id: FolderId, pinned: boolean): Promise<void> {
    const epoch = scopeEpoch;
    await pinFolder(id, pinned);
    if (epoch !== scopeEpoch) {
      return;
    }
    await load(true);
  }

  async function setArchived(id: FolderId, archived: boolean): Promise<void> {
    const epoch = scopeEpoch;
    await archiveFolder(id, archived);
    if (epoch !== scopeEpoch) {
      return;
    }
    await load(true);
    // 归档后新任务不再继承它（计划 F6）；已打开的任务留在原地只读回放
    if (archived && store.draftFolderId === id) {
      store.draftFolderId = null;
    }
  }

  async function setIcon(id: FolderId, icon: string | null): Promise<AssistantFolderVo> {
    const epoch = scopeEpoch;
    const row = await updateFolderIcon(id, icon);
    if (epoch !== scopeEpoch) {
      return row;
    }
    await load(true);
    return row;
  }

  function peekInfo(id: FolderId): AssistantFolderInfoVo | null {
    const entry = store.infoCache[id];
    return fresh(entry, now()) ? entry.info : null;
  }

  function getInfo(id: FolderId, opts: { force?: boolean } = {}): Promise<AssistantFolderInfoVo | null> {
    if (!opts.force) {
      const hit = peekInfo(id);
      if (hit) {
        return Promise.resolve(hit);
      }
    }
    const running = inflightInfo.get(id);
    if (running) {
      return running;
    }
    const epoch = scopeEpoch;
    store.infoLoading[id] = true;
    store.infoError[id] = null;
    const p = getFolderInfo(id)
      .then((info) => {
        // 旧代数的请求晚归不写回（reset 之后到达的一律丢弃）
        if (epoch !== scopeEpoch) {
          return null;
        }
        store.infoCache[id] = { info, at: now() };
        store.infoError[id] = null;
        return info;
      })
      .catch((e: unknown) => {
        if (epoch !== scopeEpoch) {
          return null;
        }
        // 失败不回假 0：缓存不动（过期照旧），错误原因给界面
        store.infoError[id] = errText(e, '读取失败');
        return null;
      })
      .finally(() => {
        if (epoch === scopeEpoch) {
          store.infoLoading[id] = false;
          inflightInfo.delete(id);
        }
      });
    inflightInfo.set(id, p);
    return p;
  }

  function invalidateInfo(id?: FolderId): void {
    if (id === undefined) {
      store.infoCache = {};
      return;
    }
    delete store.infoCache[id];
  }

  function registerDraftGuard(guard: DraftGuard): () => void {
    draftGuard = guard;
    return () => {
      if (draftGuard === guard) {
        draftGuard = null;
      }
    };
  }

  async function confirmDraftChange(kind: DraftChangeKind): Promise<boolean> {
    const guard = draftGuard;
    if (!guard) {
      return true;
    }
    try {
      return (await guard(kind)) !== false;
    } catch {
      return false;
    }
  }

  function reset(): void {
    clock += 1;
    scopeEpoch += 1;
    inflightLoad = null;
    // 草稿保护不清：守卫属于挂载它的输入区组件（注销函数由组件卸载时调用）。在这里清掉后，
    // 组件还记着「已注册」，整段会话都装不回来——切一次作用域后草稿保护就失效了。
    inflightInfo.clear();
    store.folders = [];
    store.loaded = false;
    store.loading = false;
    store.error = null;
    store.threadId = null;
    store.threadFolderId = null;
    store.threadArchived = false;
    store.draftFolderId = null;
    store.infoCache = {};
    store.infoLoading = {};
    store.infoError = {};
  }

  const store: FolderWorkspaceStore = reactive({
    folders: [],
    loaded: false,
    loading: false,
    error: null,
    threadId: null,
    threadFolderId: null,
    threadArchived: false,
    draftFolderId: null,
    draftMode,
    currentFolderId,
    currentFolder,
    readonly,
    infoCache: {},
    infoLoading: {},
    infoError: {},
    load,
    folderById,
    enterConversation,
    startDraft,
    setDraftFolder,
    rename,
    setPinned,
    setArchived,
    setIcon,
    peekInfo,
    getInfo,
    invalidateInfo,
    registerDraftGuard,
    confirmDraftChange,
    reset
  });
  return store;
}

/** 工作台全局单例：模块级一份，换账号 / 换作用域由工作台调 reset() */
export const folderWorkspace: FolderWorkspaceStore = createFolderWorkspaceStore();
