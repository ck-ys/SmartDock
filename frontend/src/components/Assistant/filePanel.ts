/**
 * 右侧文件栏的开关逻辑（写文件拍板板 Q11-1 / Q12-1，2026-12-04）。
 *
 * 纯状态机，不 import axios：清单怎么拉由宿主注入（{@link registerLoaders}）。
 * 三条入口——确认卡「查看全部内容」/ 文件卡「预览」「历史版本」/ 标题栏「▤ 文件」；
 * 同一个文件重复点只聚焦（focusTick+1），关掉不自动再开（写入完成只刷新清单），
 * 切换会话清空（不显示上一个会话的文件）。
 */
import { reactive } from 'vue';
import type { InjectionKey } from 'vue';
import { fileErrorMessage } from '@/api/smartdock/assistant/fileErrorMessage';
import type { WorkspaceFileVo } from '@/api/smartdock/assistant/workspaceFile';
import type { SandboxMemberStatusVo } from '@/api/smartdock/assistant/runtime';

export type FilePanelMode = 'pending' | 'saved' | 'list';

export interface FilePanelPending {
  path: string;
  /** write＝整份将要说写入的全文；edit＝确认卡带来的差异行（− 原来的 / + 改成的），右栏原样显示 */
  action: 'write' | 'edit';
  content: string;
  /** 这份预览来自哪张确认卡：卡收尾（取消 / 写入失败）时文件栏据此收起（{@link FilePanelApi.settleIfUnwritten}） */
  interruptId?: string;
  /** 写文件总板 v1.2 Q6-1（2026-12-06）：文档工具箱的「待生成」预览——文档没有全文，
   *  只有一句说明和前几行（由确认卡先看一遍算出来），右栏同步显示 */
  kind?: 'text' | 'doc';
  docSummary?: string;
  docPreview?: string[];
  docNote?: string;
  /** 原件路径（新文件是从哪份原件另存的；只作说明，不改它） */
  docSource?: string;
}

export interface FilePanelLoaders {
  list: (threadId: string) => Promise<WorkspaceFileVo[]>;
}

export interface FilePanelState {
  threadId: string | null;
  open: boolean;
  mode: FilePanelMode | null;
  path: string | null;
  pending: FilePanelPending | null;
  /** 指定的历史版本（null=当前版） */
  version: number | null;
  files: WorkspaceFileVo[];
  listLoaded: boolean;
  /** 清单没加载出来的原因（空串=没失败过 / 已加载）。面板显示它——「没加载出来」不能说成「还没有文件」 */
  listError: string;
  /** 重复点同一个文件：只发聚焦信号，让面板滚到顶 / 闪一下 */
  focusTick: number;
  /** 文件栏正停着的文件又被写了一次：宿主据此重拉内容（同一个文件、版本号也可能没变，光看 mode/path/version 看不出来） */
  contentTick: number;
  /** 真正打开过几次（重复点同一文件不递增） */
  openCount: number;
  /** 当前页面里有没有文件栏宿主（工作台常驻栏 / 抽屉）；壳层抽屉里没有 → 预览退化成下载 */
  hosted: boolean;
  /** 右栏宽度（写文件总板 v1.2 Q9-1：可拖宽、记住；手机抽屉不用它） */
  width: number;
  /** 正在拖宽：让位带的过渡动画这时要停（否则跟着手走会显得发飘） */
  resizing: boolean;
  /** 被整理过的原路径 → 人话原因（沙箱板 Q1-1 / 契约 §1.1：对应回合的「撤回」由 FE-CARD 据此置灰） */
  blockedPaths: Record<string, string>;
  /** 每调一次 openReview() 递增；FilePanel watch 它切到审查页签（契约 §1.1） */
  reviewTick: number;
}

export interface FilePanelApi {
  state: FilePanelState;
  setThread: (threadId: string | null | undefined, opts?: { eagerList?: boolean }) => void;
  openPending: (pending: FilePanelPending) => void;
  openSaved: (target: { path: string; version?: number | null }) => void;
  /** 只打开清单页；force=true 时即使已加载过也重拉（上传 / 追加后不显示旧清单） */
  openList: (opts?: { force?: boolean }) => void;
  close: () => void;
  clear: () => void;
  /** 写入完成（刚写完的 / 历史回合里的）：刷新清单；文件栏正停在它的「即将写入」上就换成落盘版。清单拉完才 resolve */
  onFileWritten: (file: WorkspaceFileVo) => Promise<void>;
  /** 收尾卡撤回了一次自动改文件（恢复成改之前那一版 / 拿掉这次新建的）：撤回也算一次写入——
   *  文件栏正停在这个文件上就回到当前版、让宿主重拉内容；清单重拉一遍。清单拉完才 resolve
   *  （写文件总板 v1.2 Q7-1，2026-12-06） */
  onFileUndone: (path: string) => Promise<void>;
  /** 确认卡收尾（点「取消」/ 写入失败）而文件栏还停在它的「即将写入」上：收起。传进来的是已收尾的卡编号 */
  settleIfUnwritten: (doneInterruptIds: string[]) => void;
  setFiles: (files: WorkspaceFileVo[]) => void;
  registerLoaders: (loaders: Partial<FilePanelLoaders>) => void;
  /** 宿主挂载 / 卸载时标一下（没有宿主的壳层抽屉里，「预览」退化成「下载」） */
  setHosted: (hosted: boolean) => void;
  /** 拖宽：拖动中只改内存；松手时 persist=true 写 localStorage（Q9-1「宽度会记住」） */
  setWidth: (px: number, persist?: boolean) => void;
  setResizing: (resizing: boolean) => void;
  /** 重拉清单；force=true 时不等在途请求、另发一次（旧在途结果作废），上传完成后用 */
  refreshList: (opts?: { force?: boolean }) => Promise<void>;
  /** 文件被改名/移动：原路径记一笔「无法回滚」原因；切会话/清空时清掉（契约 §1.1） */
  markFileRelocated: (oldPath: string, newPath: string, action: 'rename' | 'move') => void;
  /** 文件被删除（回收站）：原路径记一笔「无法回滚」原因 */
  markFileDeleted: (path: string) => void;
  /** 回合卡片「审查」直达：打开文件栏（必要时落到清单）并递增 reviewTick */
  openReview: () => void;
}

/** 当前这棵组件树里有没有文件栏宿主：工作台 provide(true)，壳层抽屉 provide(false)。
 *  抽屉可能开在会话页上面——页面底下挂着宿主，光看全局 hosted 会把面板开到抽屉底下。没人 provide 时看全局。 */
export const FILE_PANEL_HOST: InjectionKey<boolean> = Symbol('filePanelHost');

/** 右栏宽度的持久化键（Q9-1：拖宽后记住；存 localStorage 就够，不跟着用户档案走） */
export const FILE_PANEL_WIDTH_KEY = 'smartdock.assistant.filePanelWidth';
export const FP_WIDTH_DEFAULT = 400;
export const FP_WIDTH_MIN = 240;
export const FP_WIDTH_MAX = 720;

/** 宽度夹到合法区间：最小 240（ZCode 同款下限），最大不超过窗口的 60%（给对话留地方） */
export function clampPanelWidth(px: number, viewportWidth = typeof window === 'undefined' ? 1440 : window.innerWidth): number {
  const max = Math.max(FP_WIDTH_MIN, Math.min(FP_WIDTH_MAX, Math.round(Math.max(viewportWidth, 480) * 0.6)));
  const value = Number.isFinite(px) ? px : FP_WIDTH_DEFAULT;
  return Math.min(max, Math.max(FP_WIDTH_MIN, Math.round(value)));
}

function readStoredWidth(): number {
  try {
    const raw = typeof localStorage === 'undefined' ? null : localStorage.getItem(FILE_PANEL_WIDTH_KEY);
    return clampPanelWidth(raw == null || raw === '' ? FP_WIDTH_DEFAULT : Number(raw));
  } catch {
    return FP_WIDTH_DEFAULT;
  }
}

export function createFilePanelState(loaders?: Partial<FilePanelLoaders>): FilePanelApi {
  const state = reactive<FilePanelState>({
    threadId: null,
    open: false,
    mode: null,
    path: null,
    pending: null,
    version: null,
    files: [],
    listLoaded: false,
    listError: '',
    focusTick: 0,
    contentTick: 0,
    openCount: 0,
    hosted: false,
    width: readStoredWidth(),
    resizing: false,
    blockedPaths: {},
    reviewTick: 0
  });
  let source: Partial<FilePanelLoaders> = loaders ?? {};
  /** 在途的清单请求（按会话记）：同一个会话重复的请求合并成一次——历史回合逐条回放时
   *  onFileWritten 会连着叫很多次；切了会话则各发各的，旧会话的结果进来也不收。
   *  written：这个请求在路上的时候又写完了哪些文件——清单是请求发出那一刻的样子，比它们旧（多审二轮第 2 席 S2-4） */
  let inFlight: InFlight | null = null;

  function clear(): void {
    state.open = false;
    state.mode = null;
    state.path = null;
    state.pending = null;
    state.version = null;
    state.files = [];
    state.listLoaded = false;
    state.listError = '';
    // 切会话 / 清空：上一个会话的「无法回滚」记录不留到新会话（契约 §1.1）
    state.blockedPaths = {};
  }

  async function refreshList(opts?: { force?: boolean }): Promise<void> {
    const threadId = state.threadId;
    if (!threadId || !source.list) {
      state.listLoaded = false;
      return;
    }
    if (!opts?.force && inFlight && inFlight.threadId === threadId) {
      return inFlight.done;
    }
    // 强制刷新（上传 / 追加后）：不等在途请求，另发一次；旧在途请求的结果作废，不能盖掉新清单
    const mine: InFlight = { threadId, written: new Map<string, WorkspaceFileVo>(), superseded: false, done: Promise.resolve() };
    if (inFlight && inFlight.threadId === threadId) {
      inFlight.superseded = true;
    }
    mine.done = (async () => {
      try {
        const files = await source.list!(threadId);
        // 拉的过程中切了会话或已被更新的强制刷新顶掉：结果作废，别把旧清单塞进来
        if (state.threadId !== threadId || mine.superseded) {
          return;
        }
        state.files = overlayWritten(files ?? [], mine.written);
        state.listLoaded = true;
        state.listError = '';
      } catch (e) {
        if (state.threadId === threadId && !mine.superseded) {
          state.listLoaded = false;
          state.listError = await fileErrorMessage(e, '文件清单没加载出来，请稍后再试');
        }
      } finally {
        if (inFlight === mine) {
          inFlight = null;
        }
      }
    })();
    inFlight = mine;
    return mine.done;
  }

  function setThread(threadId: string | null | undefined, opts?: { eagerList?: boolean }): void {
    const next = threadId || null;
    if (state.threadId === next) {
      // 同一会话：上次若在发送中跳过了清单，发送结束后补一次
      //（2026-12-11 批2 审查 P2-1：首句发送时 draftMode 先翻 false，会话行还没落库，
      //  立刻按客户端 uuid 拉清单必 404；等 sending 结束再拉，后端 ensureConversation 已落库）
      if (next && opts?.eagerList !== false && !state.listLoaded) {
        void refreshList();
      }
      return;
    }
    clear();
    state.threadId = next;
    if (next && opts?.eagerList !== false) {
      void refreshList();
    }
  }

  function openPending(p: FilePanelPending): void {
    if (!state.threadId) {
      return;
    }
    state.pending = p;
    state.mode = 'pending';
    state.path = p.path;
    state.version = null;
    state.open = true;
    state.openCount++;
  }

  function openSaved(target: { path: string; version?: number | null }): void {
    if (!state.threadId) {
      return;
    }
    const version = target.version ?? null;
    if (state.open && state.mode === 'saved' && state.path === target.path && state.version === version) {
      state.focusTick++;
      return;
    }
    state.mode = 'saved';
    state.path = target.path;
    state.version = version;
    state.pending = null;
    state.open = true;
    state.openCount++;
    if (!state.listLoaded) {
      void refreshList();
    }
  }

  function openList(opts?: { force?: boolean }): void {
    if (!state.threadId) {
      return;
    }
    state.mode = 'list';
    state.path = null;
    state.pending = null;
    state.version = null;
    state.open = true;
    state.openCount++;
    if (opts?.force) {
      void refreshList({ force: true });
    } else if (!state.listLoaded) {
      void refreshList();
    }
  }

  function close(): void {
    state.open = false;
    state.mode = null;
    state.path = null;
    state.pending = null;
    state.version = null;
  }

  /** 写入完成：不打开文件栏（Q12：关掉不自动再开）。
   *  清单以接口为准——磁盘才是真值（恢复过、30 天清理过之后，工具返回里的版本号就旧了）；
   *  接口回来之前先把这份工具返回顶上去，别让刚写完的文件在清单里缺席。
   *  文件栏正停在「即将写入」的这个文件上：换成真落盘的当前版（底栏这时才有历史版本 / 下载）。 */
  async function onFileWritten(file: WorkspaceFileVo): Promise<void> {
    // 同一个文件按路径比、不分大小写：盘上已有 report.md 时模型写 Report.md，工具返回的是盘上的拼写，
    // 确认卡记的是模型入参——严格比会不相等，面板就停在「即将写入」、随后被当成没写成收起
    //（多审二轮第 4 席 P2-9）
    const sameFile = (other: string | null | undefined): boolean => !!other && other.toLowerCase() === file.path.toLowerCase();
    if (state.mode === 'pending' && sameFile(state.pending?.path)) {
      state.mode = 'saved';
      state.pending = null;
      state.path = file.path; // 换成盘上的拼写：之后拉内容、列版本都用它
      state.version = null;
    } else if (state.open && state.mode === 'saved' && sameFile(state.path)) {
      state.contentTick++;
    }
    const next = state.files.filter((f) => f.path !== file.path);
    next.push(file);
    next.sort((a, b) => a.path.localeCompare(b.path));
    state.files = next;
    const threadId = state.threadId;
    // 写入之前就已经在路上的那次清单：它回来时是写入之前的样子，记一笔，回来时把这份文件盖上去（S2-4）
    const earlier = threadId && inFlight && inFlight.threadId === threadId ? inFlight : null;
    const request = refreshList();
    if (earlier) {
      earlier.written.set(file.path, file);
    }
    await request;
  }

  /** 收尾卡撤回（恢复上一版 / 拿掉新建的）：文件栏正停在这个文件的当前版或某一版历史上，都回到当前版——
   *  撤回是一次新写入，停着的那个版本号对不上号了；宿主看 contentTick 重拉内容。不打开文件栏（同 onFileWritten） */
  async function onFileUndone(path: string): Promise<void> {
    const sameFile = (other: string | null | undefined): boolean => !!other && other.toLowerCase() === path.toLowerCase();
    if (state.open && state.mode === 'saved' && sameFile(state.path)) {
      state.version = null;
      state.contentTick++;
    }
    await refreshList();
  }

  /** 写入成功的话 onFileWritten 已经把面板换成落盘版；走到这里还停在「即将写入」= 这张卡没写成
   *  （点了取消 / 写入失败）——收起，别留一句「点确认写入才会写」叫人去找已经不在的按钮 */
  function settleIfUnwritten(doneInterruptIds: string[]): void {
    if (state.mode === 'pending' && state.pending?.interruptId && doneInterruptIds.includes(state.pending.interruptId)) {
      close();
    }
  }

  function setFiles(files: WorkspaceFileVo[]): void {
    state.files = files ?? [];
    state.listLoaded = true;
    state.listError = '';
  }

  function registerLoaders(next: Partial<FilePanelLoaders>): void {
    source = { ...source, ...next };
  }

  function setHosted(hosted: boolean): void {
    state.hosted = hosted;
  }

  function setWidth(px: number, persist = false): void {
    state.width = clampPanelWidth(px);
    if (!persist) {
      return;
    }
    try {
      localStorage.setItem(FILE_PANEL_WIDTH_KEY, String(state.width));
    } catch {
      // 存不进去（隐私模式）就只记这一页，不影响拖动
    }
  }

  function setResizing(resizing: boolean): void {
    state.resizing = resizing;
  }

  function markFileRelocated(oldPath: string, newPath: string, action: 'rename' | 'move'): void {
    if (!oldPath) {
      return;
    }
    const reason = action === 'rename' ? `已改名为 ${newPath}，无法回滚` : `已移动到 ${newPath}，无法回滚`;
    state.blockedPaths = { ...state.blockedPaths, [oldPath]: reason };
  }

  function markFileDeleted(path: string): void {
    if (!path) {
      return;
    }
    state.blockedPaths = { ...state.blockedPaths, [path]: '已删除（回收站），无法回滚' };
  }

  function openReview(): void {
    state.open = true;
    if (state.mode == null) {
      state.mode = 'list';
    }
    state.reviewTick++;
  }

  return {
    state,
    setThread,
    openPending,
    openSaved,
    openList,
    close,
    clear,
    onFileWritten,
    onFileUndone,
    settleIfUnwritten,
    setFiles,
    registerLoaders,
    setHosted,
    setWidth,
    setResizing,
    refreshList,
    markFileRelocated,
    markFileDeleted,
    openReview
  };
}

/** 一次在途的清单请求 */
interface InFlight {
  threadId: string;
  /** 这个请求在路上的时候又写完了哪些文件（按路径；清单是请求发出那一刻的样子，比它们旧） */
  written: Map<string, WorkspaceFileVo>;
  /** 被后发的强制刷新顶掉了：结果回来也不写状态 */
  superseded: boolean;
  done: Promise<void>;
}

/** 清单回来时，把「它在路上的时候写完的文件」盖上去：同一个路径以写入结果为准（它比这份清单新），清单里没有的就补上。
 *  不盖的话，刚写完的文件会从清单里消失一下、或者显示成旧的版本号，直到下一次刷新（多审二轮第 2 席 S2-4） */
function overlayWritten(files: WorkspaceFileVo[], written: Map<string, WorkspaceFileVo>): WorkspaceFileVo[] {
  if (written.size === 0) {
    return files;
  }
  const out = files.filter((f) => !written.has(f.path));
  for (const f of written.values()) {
    out.push(f);
  }
  out.sort((a, b) => a.path.localeCompare(b.path));
  return out;
}

export type SandboxLineTone = 'ok' | 'off';

export interface SandboxLineModel {
  tone: SandboxLineTone;
  /** 行内文字：READY 且 canRunScripts → 「现在可以运行脚本」；否则「现在不能运行脚本：{title}」 */
  text: string;
  /** 悬停 title：后端 message 完整说明 */
  title: string;
}

/**
 * Q5-3 文件栏顶部小字（沙箱板 Q5 ★ 案 3，2026-12-17）：文案与数据同源，
 * 只认后端返回的 state / canRunScripts / title / message，不自己编状态。
 * 空值或未知状态返回 null（调用方不渲染；2026-12-28 Q1 起展示在右侧面板顶部 .sp-sandbox，文件面板不再渲染状态行）；加载中由组件保持 null，不闪假状态。
 */
export function sandboxLineModel(
  status: SandboxMemberStatusVo | null | undefined
): SandboxLineModel | null {
  if (!status || typeof status !== 'object') {
    return null;
  }
  if (status.state !== 'READY' && status.state !== 'NOT_READY' && status.state !== 'ABNORMAL') {
    return null;
  }
  const title = typeof status.title === 'string' ? status.title.trim() : '';
  const message = typeof status.message === 'string' ? status.message.trim() : '';
  if (status.state === 'READY' && status.canRunScripts === true) {
    return { tone: 'ok', text: '现在可以运行脚本', title: message || title };
  }
  return {
    tone: 'off',
    text: title ? `现在不能运行脚本：${title}` : '现在不能运行脚本',
    title: message || title
  };
}

export interface SandboxBadgeModel {
  tone: SandboxLineTone;
  /** 页签栏紧凑标签文字：「沙箱可用」/「沙箱不可用」 */
  text: string;
  /** 悬停 title：后端 message / title（都为空时回落状态说明） */
  title: string;
  /** 不可用时提供「去设置」入口 */
  showSettings: boolean;
}

/**
 * 2026-12-28 拍板 Q1 案 1：右栏页签栏紧凑状态标签。
 * 复用 sandboxLineModel 的 tone 判定（不改口径），只把整行文案压成短标签。
 * 空值 / 未知状态仍返回 null（加载中不渲染，不闪假状态）。
 */
export function sandboxBadgeModel(
  status: SandboxMemberStatusVo | null | undefined
): SandboxBadgeModel | null {
  const line = sandboxLineModel(status);
  if (!line) {
    return null;
  }
  return {
    tone: line.tone,
    text: line.tone === 'ok' ? '沙箱可用' : '沙箱不可用',
    title: line.title || line.text,
    showSettings: line.tone === 'off'
  };
}

/** 全局单例：确认卡 / 文件卡 / 文件栏 / 工作台共用同一个（宿主负责 registerLoaders 与 setThread） */
export const filePanel: FilePanelApi = createFilePanelState();
