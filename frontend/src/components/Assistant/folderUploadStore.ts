/**
 * 项目文件夹上传状态机（项目工作区 F1，契约 §5.2）。
 *
 * 单一状态源：顶行项目栏 / 左栏项目行 / 右栏文件面板都从这里读同一批次的状态。
 * 纯 TypeScript + Vue reactive：不碰 DOM、不直接碰网络（上传函数可注入，测试不碰网络）。
 * 默认上传走 workspaceFile.uploadWorkspaceFileWithProgress（复用 attachmentQueue.xhrUpload 与
 * classifyUploadError，不另写一套 XHR / 超时 / 错误分类）。
 *
 * 批次键控：有 folderId 按 `f:<folderId>`（同一项目同一时间只有一个批次，同项目多条任务共用；
 * 上一批还在传时又发起的排在它后面，不掐掉上一批）；
 * 没有 folderId 按 `t:<threadId>`（普通会话）。不同项目各自一个批次。
 */
import { reactive } from 'vue';
import { classifyUploadError } from './attachmentQueue';
import {
  asFlatFile,
  flattenName,
  planFolderUpload,
  SESSION_MAX_BYTES,
  type PickedEntry
} from './sessionFolderUpload';

export type FolderUploadStatus = 'queued' | 'uploading' | 'done' | 'failed';

export interface FolderUploadFailure {
  name: string;
  reason: string;
}

export interface FolderUploadSkipped {
  name: string;
  reason: string;
}

/** 上传前挑选的候选文件（相对路径 / 字节数 / 原始 File 对象） */
export interface FolderUploadEntry extends PickedEntry {
  file: File;
}

/** 一个项目 / 任务的批次状态（字段与契约 §5.2 对齐） */
export interface FolderUploadBatch {
  status: FolderUploadStatus;
  total: number;
  done: number;
  failed: number;
  skipped: number;
  currentName: string;
  bytesTotal: number;
  bytesDone: number;
  percent: number;
  failures: FolderUploadFailure[];
  skippedList: FolderUploadSkipped[];
  minimized: boolean;
  folderId: number | string | null;
  folderName: string;
  threadId: string;
}

/** 交给注入上传函数的单文件任务 */
export interface FolderUploadJob {
  threadId: string;
  folderId: number | string | null;
  file: File;
  name: string;
  /** 0-100（与 xhrUpload.onProgress 同口径；未完成时事件进度封顶 99） */
  onProgress: (percent: number) => void;
  signal: AbortSignal;
}

export type FolderUploadTransport = (job: FolderUploadJob) => Promise<unknown>;

export interface StartFolderUploadOptions {
  folderId?: number | string | null;
  folderName?: string;
  threadId: string;
  files: FolderUploadEntry[];
  /** 这个会话 / 项目还能放多少字节（默认整项目 50 MB；真实上限后端会再核） */
  limitBytes?: number;
  /** 本次上传全部结束（成功 / 部分失败）后回调一次：用于刷新文件面板与项目列表；重试后再次触发 */
  onSettled?: (batch: FolderUploadBatch) => void;
  /**
   * 同一项目上一批还在传时，这一批排在它后面等；等的过程中本函数返回 true（比如用户换了账号 / 作用域）
   * 就不再开始：不建批次、不传、不结算
   */
  abandoned?: () => boolean;
}

export interface FolderUploadStore {
  /** 按批次键索引的响应式状态表 */
  readonly batches: Record<string, FolderUploadBatch>;
  /** 最近启动 / 操作的批次键；没有批次时为 null */
  readonly activeKey: string | null;
  /** 当前（最近）批次状态；没有批次时为 null */
  readonly current: FolderUploadBatch | null;
  startUpload: (opts: StartFolderUploadOptions) => Promise<FolderUploadBatch>;
  /** 按项目 / 任务取批次（有 folderId 按项目键，否则按 threadId 键） */
  getBatch: (folderId?: number | string | null, threadId?: string | null) => FolderUploadBatch | undefined;
  minimize: (key?: string) => void;
  restore: (key?: string) => void;
  /** 只重传失败的文件（成功文件不重传）；不传 key 时作用于当前批次 */
  retryFailed: (key?: string) => Promise<FolderUploadBatch | null>;
  /** 关闭 / 取消该批次：中止在途上传并从状态表移除；不传 key 时作用于当前批次 */
  dismiss: (key?: string) => void;
  /** 所有批次一并作废（换账号 / 切作用域 / 退出登录时用）：在途的中止、没轮到的不传、状态表清空 */
  dismissAll: () => void;
  /**
   * 还有批次在传（排队 / 上传中）且是最小化的：把它设为当前批次并返回 true（关掉别的弹框后回到它的进度胶囊）；
   * 没有就返回 false，不动当前批次
   */
  resumeMinimizedInflight: () => boolean;
}

/** 批次键：有 folderId 按项目（同一项目只留一个批次），否则按 threadId */
export function folderUploadKey(folderId?: number | string | null, threadId?: string | null): string {
  const fid = folderId == null ? '' : String(folderId).trim();
  if (fid) {
    return `f:${fid}`;
  }
  return `t:${String(threadId ?? '').trim()}`;
}

/** 失败原因归一成人话：复用 attachmentQueue.classifyUploadError（网络 / 413 / 500 / 后端 msg） */
export function folderUploadFailureReason(err: unknown): string {
  return classifyUploadError(err).message || '上传失败，请稍后重试';
}

/** 默认上传：走 workspaceFile 的带进度封装（动态引入，纯状态机单测不会拉起请求封装） */
const defaultUpload: FolderUploadTransport = async (job) => {
  const mod = await import('@/api/smartdock/assistant/workspaceFile');
  return mod.uploadWorkspaceFileWithProgress(job.threadId, job.file, job.onProgress, job.signal, job.folderId);
};

interface BatchRuntime {
  failedEntries: FolderUploadEntry[];
  succeededBytes: number;
  controller: AbortController | null;
  onSettled?: (batch: FolderUploadBatch) => void;
  /** 同一项目排在后面的批次：这一批结束（传完 / 被中止 / 被丢弃）时逐个放行 */
  followers: Array<() => void>;
}

/** 还在传：排队等轮到，或正在上传 */
function isInFlight(batch: FolderUploadBatch | undefined): boolean {
  return !!batch && (batch.status === 'queued' || batch.status === 'uploading');
}

function computePercent(batch: FolderUploadBatch): number {
  if (batch.status === 'done' && batch.total > 0) {
    return 100;
  }
  if (batch.total <= 0) {
    return 0;
  }
  if (batch.bytesTotal > 0) {
    return Math.max(0, Math.min(99, Math.floor((batch.bytesDone / batch.bytesTotal) * 100)));
  }
  // 全是零字节文件时按完成个数估算，结束前仍封顶 99
  return Math.max(0, Math.min(99, Math.floor(((batch.done + batch.failed) / batch.total) * 100)));
}

/** 没开始的批次（0 个文件、已结束的样子）：startUpload 在「排队期间这一轮已作废」时返回它，只为满足返回类型；宿主不读它 */
function notStartedBatch(opts: StartFolderUploadOptions): FolderUploadBatch {
  return {
    status: 'done',
    total: 0,
    done: 0,
    failed: 0,
    skipped: 0,
    currentName: '',
    bytesTotal: 0,
    bytesDone: 0,
    percent: 0,
    failures: [],
    skippedList: [],
    minimized: false,
    folderId: opts.folderId ?? null,
    folderName: opts.folderName ?? '',
    threadId: opts.threadId
  };
}

export function createFolderUploadStore(deps: { upload?: FolderUploadTransport } = {}): FolderUploadStore {
  const upload = deps.upload ?? defaultUpload;
  const state = reactive<{ batches: Record<string, FolderUploadBatch>; activeKey: string | null }>({
    batches: {},
    activeKey: null
  });
  const runtime = new Map<string, BatchRuntime>();

  /** 全局串行队列：同一时间只有一个批次在传（后启动的项目先是 queued，轮到了再 uploading） */
  interface QueuedRun {
    key: string;
    rt: BatchRuntime;
    entries: FolderUploadEntry[];
    done: () => void;
  }
  const pendingRuns: QueuedRun[] = [];
  let pumpRunning = false;

  function enqueueRun(key: string, rt: BatchRuntime, entries: FolderUploadEntry[]): Promise<void> {
    return new Promise<void>((done) => {
      pendingRuns.push({ key, rt, entries, done });
      if (pumpRunning) {
        return;
      }
      pumpRunning = true;
      void (async () => {
        // 整个泵用 try/finally 兜底：单批次意外抛错也要放行队列、复位 pumpRunning，
        // 否则后面所有批次永远停在 queued（界面一直「等待中」，没有任何报错）
        try {
          while (pendingRuns.length > 0) {
            const job = pendingRuns.shift()!;
            try {
              if (runtime.get(job.key) === job.rt) {
                await runEntries(job.key, job.rt, job.entries);
              }
            } catch (err) {
              const batch = state.batches[job.key];
              if (batch && runtime.get(job.key) === job.rt) {
                batch.status = 'failed';
                batch.currentName = '';
                batch.failures = [...batch.failures, { name: '', reason: folderUploadFailureReason(err) }];
              }
            } finally {
              job.done();
            }
          }
        } finally {
          pumpRunning = false;
        }
      })();
    });
  }

  function dropQueued(key: string, rt: BatchRuntime): void {
    for (let i = pendingRuns.length - 1; i >= 0; i--) {
      if (pendingRuns[i].key === key && pendingRuns[i].rt === rt) {
        const [job] = pendingRuns.splice(i, 1);
        job.done();
      }
    }
  }

  function batchFor(key?: string): FolderUploadBatch | undefined {
    const k = key ?? state.activeKey;
    return k ? state.batches[k] : undefined;
  }

  function isCurrent(key: string, rt: BatchRuntime, controller: AbortController): boolean {
    return runtime.get(key) === rt && rt.controller === controller && !controller.signal.aborted && !!state.batches[key];
  }

  /** 放行排在 rt 后面的同项目批次 */
  function releaseFollowers(rt: BatchRuntime): void {
    for (const release of rt.followers.splice(0)) {
      release();
    }
  }

  async function runEntries(key: string, rt: BatchRuntime, entries: FolderUploadEntry[]): Promise<void> {
    try {
      await runEntriesOnce(key, rt, entries);
    } finally {
      // 这一批到此为止（传完 / 被中止 / 中途不再是当前批次 / 意外抛错）：排在它后面的同项目批次接着上
      releaseFollowers(rt);
    }
  }

  async function runEntriesOnce(key: string, rt: BatchRuntime, entries: FolderUploadEntry[]): Promise<void> {
    const initial = state.batches[key];
    if (!initial) {
      return;
    }
    initial.status = 'uploading';
    initial.currentName = '';
    initial.bytesDone = Math.min(initial.bytesTotal, rt.succeededBytes);
    initial.percent = computePercent(initial);

    const controller = new AbortController();
    rt.controller = controller;
    const failedNow: FolderUploadEntry[] = [];

    for (const entry of entries) {
      if (!isCurrent(key, rt, controller)) {
        return;
      }
      const batch = state.batches[key];
      const name = flattenName(entry.relPath || entry.file?.name || '');
      const size = Math.max(0, Number.isFinite(entry.size) ? entry.size : entry.file?.size || 0);
      batch.currentName = name;

      try {
        const file = asFlatFile(entry.file, entry.relPath);
        await upload({
          threadId: batch.threadId,
          folderId: batch.folderId,
          file,
          name,
          signal: controller.signal,
          onProgress: (pct) => {
            if (!isCurrent(key, rt, controller)) {
              return;
            }
            const cur = state.batches[key];
            const clamped = Math.max(0, Math.min(100, Number.isFinite(pct) ? pct : 0));
            const currentBytes = Math.round((size * clamped) / 100);
            cur.bytesDone = Math.min(cur.bytesTotal, rt.succeededBytes + currentBytes);
            cur.percent = computePercent(cur);
          }
        });
        if (!isCurrent(key, rt, controller)) {
          return;
        }
        const done = state.batches[key];
        rt.succeededBytes += size;
        done.done += 1;
        done.bytesDone = Math.min(done.bytesTotal, rt.succeededBytes);
        done.currentName = '';
        done.percent = computePercent(done);
      } catch (err) {
        if (!isCurrent(key, rt, controller)) {
          return;
        }
        const fail = state.batches[key];
        fail.failed += 1;
        fail.failures = [...fail.failures, { name, reason: folderUploadFailureReason(err) }];
        fail.bytesDone = Math.min(fail.bytesTotal, rt.succeededBytes);
        fail.currentName = '';
        fail.percent = computePercent(fail);
        failedNow.push(entry);
      }
    }

    if (!isCurrent(key, rt, controller)) {
      return;
    }
    const final = state.batches[key];
    final.currentName = '';
    rt.failedEntries = failedNow;
    if (failedNow.length > 0) {
      final.status = 'failed';
      final.percent = computePercent(final);
    } else {
      final.status = 'done';
      final.bytesDone = final.bytesTotal;
      final.percent = computePercent(final);
    }
    // 回调负责刷新展示：同步抛错吞掉；宿主常写 async 回调，返回的 Promise 被拒也要接住，
    // 否则变成未处理的 rejection（控制台报错，门禁要求 0 报错）
    try {
      void Promise.resolve(rt.onSettled?.(final)).catch(() => {
        /* 回调负责刷新展示，抛错不影响状态机 */
      });
    } catch {
      /* 同上 */
    }
  }

  async function startUpload(opts: StartFolderUploadOptions): Promise<FolderUploadBatch> {
    const key = folderUploadKey(opts.folderId, opts.threadId);
    let previous = runtime.get(key);
    while (previous && isInFlight(state.batches[key])) {
      // 同一项目上一批还在传：这一批排在它后面等它传完，不掐掉它——它照常传完、照常结算提示。
      // 2026-12-20 审查查出：原先直接中止上一批，它没传完的文件既不再传也不提示，等于悄悄少传了
      const waiting = previous;
      await new Promise<void>((release) => {
        waiting.followers.push(release);
      });
      if (opts.abandoned?.()) {
        // 等的这一会儿这一轮已作废（换了账号 / 作用域）：不建批次、不传、不结算
        return notStartedBatch(opts);
      }
      // 上一批结束了；同项目若还有更早排上队的批次已经在传，接着等它
      previous = runtime.get(key);
    }
    // 带项目编号 = 放进项目：万一这里又筛掉文件，原因里要说「项目」
    const plan = planFolderUpload(opts.files ?? [], opts.limitBytes ?? SESSION_MAX_BYTES, opts.folderId ? '项目' : '会话');
    const skippedList: FolderUploadSkipped[] = plan.rejected.map((r) => ({
      name: flattenName(r.relPath) || r.relPath,
      reason: r.reason
    }));
    state.batches[key] = {
      status: 'queued',
      total: plan.accepted.length,
      done: 0,
      failed: 0,
      skipped: skippedList.length,
      currentName: '',
      bytesTotal: plan.totalBytes,
      bytesDone: 0,
      percent: 0,
      failures: [],
      skippedList,
      minimized: false,
      folderId: opts.folderId ?? null,
      folderName: opts.folderName ?? '',
      threadId: opts.threadId
    };
    const rt: BatchRuntime = {
      failedEntries: [],
      succeededBytes: 0,
      controller: null,
      onSettled: opts.onSettled,
      followers: []
    };
    const created = state.batches[key];
    runtime.set(key, rt);
    state.activeKey = key;

    if (plan.accepted.length === 0) {
      created.status = 'done';
      return created;
    }
    await enqueueRun(key, rt, plan.accepted.slice());
    return state.batches[key] ?? created;
  }

  async function retryFailed(key?: string): Promise<FolderUploadBatch | null> {
    const k = key ?? state.activeKey;
    if (!k) {
      return null;
    }
    const batch = state.batches[k];
    const rt = runtime.get(k);
    if (!batch || !rt) {
      return null;
    }
    if (batch.status === 'queued' || batch.status === 'uploading') {
      return batch;
    }
    const entries = rt.failedEntries.slice();
    if (entries.length === 0) {
      return batch;
    }
    rt.failedEntries = [];
    batch.failures = [];
    batch.failed = 0;
    batch.status = 'queued';
    batch.percent = computePercent(batch);
    await enqueueRun(k, rt, entries);
    return state.batches[k] ?? null;
  }

  function minimize(key?: string): void {
    const batch = batchFor(key);
    if (batch) {
      batch.minimized = true;
    }
  }

  function restore(key?: string): void {
    const batch = batchFor(key);
    if (batch) {
      batch.minimized = false;
    }
  }

  function dismiss(key?: string): void {
    const k = key ?? state.activeKey;
    if (!k) {
      return;
    }
    const rt = runtime.get(k);
    if (rt?.controller) {
      try {
        rt.controller.abort();
      } catch {
        /* ignore */
      }
    }
    if (rt) {
      dropQueued(k, rt);
      // 排在它后面的同项目批次：它不会再传完了（在途的被中止、没轮到的被丢弃），直接放行
      releaseFollowers(rt);
    }
    runtime.delete(k);
    delete state.batches[k];
    if (state.activeKey === k) {
      const rest = Object.keys(state.batches);
      state.activeKey = rest.length ? rest[rest.length - 1] : null;
    }
  }

  function dismissAll(): void {
    // 先把键抄一份：dismiss 会改状态表，不能边遍历边删
    for (const k of Object.keys(state.batches)) {
      dismiss(k);
    }
  }

  function resumeMinimizedInflight(): boolean {
    const waiting = Object.keys(state.batches).filter((k) => {
      const b = state.batches[k];
      return isInFlight(b) && b.minimized;
    });
    const last = waiting[waiting.length - 1];
    if (!last) {
      return false;
    }
    state.activeKey = last;
    return true;
  }

  return {
    get batches() {
      return state.batches;
    },
    get activeKey() {
      return state.activeKey;
    },
    get current() {
      return state.activeKey ? state.batches[state.activeKey] ?? null : null;
    },
    startUpload,
    getBatch(folderId?: number | string | null, threadId?: string | null) {
      return state.batches[folderUploadKey(folderId, threadId)];
    },
    minimize,
    restore,
    retryFailed,
    dismiss,
    dismissAll,
    resumeMinimizedInflight
  };
}

/** 全局单例：顶行项目栏 / 左栏项目行 / 右栏文件面板共用同一状态源 */
export const folderUploadStore: FolderUploadStore = createFolderUploadStore();
