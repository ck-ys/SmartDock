/**
 * Q13（2026-12-15 拍板）输入区上方附件胶囊状态机 + 上传错误人话归类。
 * 不写 localStorage（未发送附件只活在内存）；纯函数便于单测，Composer 负责网络与渲染。
 */
export const ATTACH_SUFFIXES = ['docx', 'xlsx', 'pptx', 'pdf', 'txt'] as const;
export const ATTACH_ACCEPT = ATTACH_SUFFIXES.map((s) => `.${s}`).join(',');
export const ATTACH_MAX_BYTES = 10 * 1024 * 1024;

export type UploadPhase = 'waiting-session' | 'uploading' | 'ready' | 'failed';
export type UploadErrorKind = 'draft' | 'unauthorized' | 'oversize' | 'type' | 'network' | 'unknown';

export interface UploadCapsule {
  id: string;
  name: string;
  size: number;
  /** attachment=会话附件；folder=会话文件夹副本 */
  kind: 'attachment' | 'folder';
  phase: UploadPhase;
  progress: number;
  error?: string;
  errorKind?: UploadErrorKind;
  /** 原文件仅保存在内存供重试/发送使用，不落 localStorage */
  file?: File;
  attachmentId?: number | string;
  workspacePath?: string;
  /** 是否已占用附件挂载名额（批量选择时逐个领取，避免把同批未领取的兄弟算进去） */
  slotClaimed?: boolean;
}

let capSeq = 0;

export function validateAttachmentFile(file: { name: string; size: number }):
  | { ok: true }
  | { ok: false; kind: 'type' | 'oversize'; message: string } {
  const suffix = (file.name.split('.').pop() ?? '').toLowerCase();
  if (!ATTACH_SUFFIXES.includes(suffix as (typeof ATTACH_SUFFIXES)[number])) {
    return {
      ok: false,
      kind: 'type',
      message: `不支持 .${suffix || '无扩展名'}，可上传 ${ATTACH_SUFFIXES.join('/')}`
    };
  }
  if (file.size > ATTACH_MAX_BYTES) {
    return { ok: false, kind: 'oversize', message: '文件超过 10MB 上限，请压缩或拆分后再传' };
  }
  return { ok: true };
}

export function createCapsules(
  files: Array<{ name: string; size: number; file?: File }>,
  kind: UploadCapsule['kind'],
  opts: { needSession: boolean }
): UploadCapsule[] {
  return files.map((f, i) => ({
    id: `cap-${Date.now().toString(36)}-${++capSeq}-${i}`,
    name: f.name,
    size: f.size,
    kind,
    phase: opts.needSession ? 'waiting-session' : 'uploading',
    progress: 0,
    file: f.file
  }));
}

export function patchCapsule(list: UploadCapsule[], id: string, patch: Partial<UploadCapsule>): UploadCapsule[] {
  return list.map((c) => (c.id === id ? { ...c, ...patch } : c));
}

export function capsuleStatusText(c: UploadCapsule): string {
  switch (c.phase) {
    case 'waiting-session':
      return '等待会话创建…';
    case 'uploading':
      return `上传中 ${Math.max(0, Math.min(100, Math.round(c.progress)))}%`;
    case 'ready':
      return '已就绪';
    case 'failed':
      return `失败：${c.error || '上传失败'}（点此重试）`;
  }
}

export function isUploadsBusy(list: UploadCapsule[]): boolean {
  return list.some((c) => c.phase === 'waiting-session' || c.phase === 'uploading');
}

/** 已占用的附件名额：已有会话附件 + 已领取名额且未失败的胶囊（失败的胶囊不占名额） */
export function countActiveAttachmentSlots(attachmentsCount: number, capsules: UploadCapsule[], excludeId?: string): number {
  return (
    attachmentsCount +
    capsules.filter(
      (x) => x.id !== excludeId && x.kind === 'attachment' && x.phase !== 'failed' && x.slotClaimed === true
    ).length
  );
}

/**
 * 为附件胶囊领取一个挂载名额（Q13 多选修复）：
 * 一次选多个时逐个领取，前 N 个受理、第 N+1 个起标记超限，不再把同批兄弟算进去导致整批误判。
 */
export function claimAttachmentSlot(
  list: UploadCapsule[],
  id: string,
  existingAttachments: number,
  max: number
): { ok: boolean; list: UploadCapsule[] } {
  const current = list.find((x) => x.id === id);
  if (!current) {
    return { ok: false, list };
  }
  if (countActiveAttachmentSlots(existingAttachments, list, id) >= max) {
    return { ok: false, list };
  }
  return { ok: true, list: patchCapsule(list, id, { slotClaimed: true }) };
}

export const UPLOAD_TIMEOUT_MS = 120_000;

export interface XhrUploadOptions {
  url: string;
  headers: Record<string, string>;
  body: FormData;
  timeoutMs?: number;
  signal?: AbortSignal;
  onProgress?: (pct: number) => void;
}

export interface XhrUploadResult {
  status: number;
  responseText: string;
}

/**
 * 带进度、明确超时与取消能力的 XHR 上传（fetch 拿不到上传进度）。
 * 超时/取消都会 reject，由调用方统一走 classifyUploadError 归因。
 */
export function xhrUpload(opts: XhrUploadOptions): Promise<XhrUploadResult> {
  if (opts.signal?.aborted) {
    return Promise.reject({ code: 'ABORT_ERR', msg: '上传已取消' });
  }
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    let settled = false;
    const cleanup = () => {
      opts.signal?.removeEventListener('abort', onAbortSignal);
    };
    const settle = (fn: () => void) => {
      if (settled) {
        return;
      }
      settled = true;
      cleanup();
      fn();
    };
    const onAbortSignal = () => {
      try {
        xhr.abort();
      } catch {
        /* ignore */
      }
      settle(() => reject({ code: 'ABORT_ERR', msg: '上传已取消' }));
    };
    xhr.open('POST', opts.url);
    Object.entries(opts.headers).forEach(([k, v]) => {
      if (v) {
        xhr.setRequestHeader(k, v);
      }
    });
    xhr.timeout = opts.timeoutMs ?? UPLOAD_TIMEOUT_MS;
    if (xhr.upload) {
      xhr.upload.onprogress = (e) => {
        if (e.lengthComputable && e.total > 0) {
          opts.onProgress?.(Math.min(99, Math.round((e.loaded / e.total) * 100)));
        }
      };
    }
    xhr.onerror = () => settle(() => reject(new TypeError('Network Error')));
    xhr.ontimeout = () => settle(() => reject({ code: 'ETIMEDOUT', msg: '上传超时' }));
    xhr.onabort = () => settle(() => reject({ code: 'ABORT_ERR', msg: '上传已取消' }));
    xhr.onload = () => settle(() => resolve({ status: xhr.status, responseText: xhr.responseText || '' }));
    opts.signal?.addEventListener('abort', onAbortSignal, { once: true });
    try {
      xhr.send(opts.body);
    } catch (err) {
      settle(() => reject(err));
    }
  });
}

/**
 * 草稿会话创建响应是否真的落了一条会话行（Q13 修复）：
 * code:200 但 data 为空/缺 threadId+id 时不算成功，不得置 draftCreated。
 */
export function draftConversationSucceeded(res: unknown, threadId: string): boolean {
  if (!res || typeof res !== 'object') {
    return false;
  }
  const r = res as { code?: unknown; data?: unknown };
  if (r.code != null && Number(r.code) !== 200) {
    return false;
  }
  const data = (r.data ?? res) as { threadId?: unknown; id?: unknown } | null;
  if (!data || typeof data !== 'object') {
    return false;
  }
  return data.threadId === threadId || data.id != null;
}

export interface UploadErrorInfo {
  kind: UploadErrorKind;
  message: string;
}

const KIND_MESSAGE: Record<UploadErrorKind, string> = {
  draft: '新会话还没准备好，请稍后重试',
  unauthorized: '无权访问这个会话，请重新打开或新建会话',
  oversize: '文件超过大小限制',
  type: '文件类型不支持',
  network: '网络异常，请检查网络后重试',
  unknown: '上传失败，请稍后重试'
};

function rawMessage(err: unknown): string {
  if (!err || typeof err !== 'object') {
    return typeof err === 'string' ? err : '';
  }
  const e = err as Record<string, unknown>;
  const response = e.response as { data?: Record<string, unknown>; status?: number } | undefined;
  return String(
    e.msg ?? e.message ?? response?.data?.msg ?? response?.data?.message ?? (e as { statusText?: string }).statusText ?? ''
  );
}

function rawStatus(err: unknown): number | undefined {
  if (!err || typeof err !== 'object') {
    return undefined;
  }
  const e = err as Record<string, unknown>;
  const response = e.response as { status?: number } | undefined;
  const s = e.status ?? response?.status;
  return typeof s === 'number' ? s : typeof s === 'string' && s ? Number(s) : undefined;
}

/** 把 HTTP/网络/业务错误归为人话，突出草稿与越权不是一回事 */
export function classifyUploadError(err: unknown, fallbackStatus?: number): UploadErrorInfo {
  const status = rawStatus(err) ?? fallbackStatus;
  const msg = rawMessage(err);
  const lower = msg.toLowerCase();
  if (
    status === 413 ||
    /超过|超限|payload too large|request entity too large|entity too large|file too large/.test(lower)
  ) {
    return { kind: 'oversize', message: kindMessage('oversize', msg) };
  }
  if (/草稿|draft/.test(lower) && (status === 404 || status === 400 || status === undefined || status === 409)) {
    return { kind: 'draft', message: kindMessage('draft', msg) };
  }
  if (status === 401 || status === 403 || /无权|无权限|forbidden|unauthorized|不存在或无权/.test(lower)) {
    return { kind: 'unauthorized', message: kindMessage('unauthorized', msg) };
  }
  if (/类型|扩展名|不支持|suffix|extension/.test(lower) && !/网络/.test(lower)) {
    return { kind: 'type', message: kindMessage('type', msg) };
  }
  if (
    /network|failed to fetch|timeout|timed out|econn|offline|断网/.test(lower) ||
    (err instanceof TypeError && /fetch/.test(msg)) ||
    (typeof status === 'number' && status === 0)
  ) {
    return { kind: 'network', message: kindMessage('network', msg) };
  }
  return { kind: 'unknown', message: msg || kindMessage('unknown', msg) };
}

function kindMessage(kind: UploadErrorKind, original: string): string {
  // 后端已有明确人话（如「会话不存在或无权访问」）时保留细节，避免过度笼统
  if (kind === 'oversize' && original) return original;
  if (kind === 'type' && original) return original;
  return KIND_MESSAGE[kind];
}

export function failCapsule(list: UploadCapsule[], id: string, err: unknown): UploadCapsule[] {
  const info = classifyUploadError(err);
  return patchCapsule(list, id, { phase: 'failed', error: info.message, errorKind: info.kind });
}
