/**
 * 知识库设置分节纯函数（二期之二 WP4A；2026-12-23 重构 Q1-1..Q6-1）。
 *
 * 只做界面推导与前端预检（类型 / 大小 / 状态文案 / 轮询判定 / 未保存判断），不替代后端三重校验与权限；
 * 所有文案与状态按知识库重构板 Q1-1 / Q2-1 / Q3-1 / Q4-1 / Q5-1 / Q6-1 的口径。
 */
import type {
  KbCallLogStatus,
  KbCallLogSummaryVo,
  KbCallLogVo,
  KbConnectionVo,
  KbDocumentListVo,
  KbDocumentOrigin,
  KbDocumentStatus,
  KbDocumentVo,
  KbKnowledgeBaseVo,
  KbProviderVo,
  KbTestResultVo,
  KbTestStatus
} from '@/api/smartdock/assistant/knowledge';

const NO_CAPS = { available: false, search: false, upload: false, delete: false, autoSync: false, write: false };

/** 5 家固定顺序（与后端 AssistantKbProviderRegistry 一致）：只有 WeKnora 可用，其余即将支持 */
export const KB_PROVIDER_FALLBACK: readonly KbProviderVo[] = [
  {
    type: 'WEKNORA',
    displayName: 'WeKnora',
    available: true,
    availabilityText: '已适配',
    capabilities: { available: true, search: true, upload: true, delete: true, autoSync: false, write: false }
  },
  { type: 'RAGFLOW', displayName: 'RAGFlow', available: false, availabilityText: '即将支持', capabilities: { ...NO_CAPS } },
  { type: 'MAXKB', displayName: 'MaxKB', available: false, availabilityText: '即将支持', capabilities: { ...NO_CAPS } },
  {
    type: 'LANGCHAIN_CHATCHAT',
    displayName: 'Langchain-Chatchat',
    available: false,
    availabilityText: '即将支持',
    capabilities: { ...NO_CAPS }
  },
  {
    type: 'QANYTHING',
    displayName: 'QAnything',
    available: false,
    availabilityText: '即将支持',
    capabilities: { ...NO_CAPS }
  }
];

/** 远端清单以固定 5 家为准合并；远端多出的家不展示，缺失的家用静态回落 */
export function mergeKbProviders(remote?: readonly KbProviderVo[] | null): KbProviderVo[] {
  const list = Array.isArray(remote) ? remote : [];
  return KB_PROVIDER_FALLBACK.map((base) => {
    const hit = list.find((p) => String(p.type ?? '').toUpperCase() === base.type);
    return hit ? { ...base, ...hit, capabilities: hit.capabilities ?? base.capabilities } : { ...base };
  });
}

/** 类型下拉下方提示：可切换：WeKnora（已适配）· RAGFlow · MaxKB · Langchain-Chatchat · QAnything（即将支持） */
export function providerSwitchHint(providers: readonly KbProviderVo[]): string {
  const ready = providers.filter((p) => p.available).map((p) => `${p.displayName}（${p.availabilityText || '已适配'}）`);
  const soon = providers.filter((p) => !p.available).map((p) => p.displayName);
  if (!soon.length) return `可切换：${ready.join(' · ')}`;
  if (!ready.length) return `可切换：${soon.join(' · ')}（即将支持）`;
  return `可切换：${ready.join(' · ')}· ${soon.join(' · ')}（即将支持）`;
}

export type KbConnectionUiStatus =
  | 'unconfigured'
  | 'testing'
  | 'connected'
  | 'failed'
  | 'unauthorized'
  | 'untested'
  | 'dirty'
  | 'save-failed';

export function testResultStatus(status: KbTestStatus): KbConnectionUiStatus {
  if (status === 'CONNECTED') return 'connected';
  if (status === 'UNAUTHORIZED') return 'unauthorized';
  if (status === 'UNCONFIGURED') return 'unconfigured';
  return 'failed';
}

/** 已保存连接的状态推导：测试中优先；看 lastTestStatus；没测过是未测试 */
export function connectionStatusFromConn(conn: KbConnectionVo | null | undefined, testing = false): KbConnectionUiStatus {
  if (testing) return 'testing';
  if (!conn) return 'unconfigured';
  if (conn.lastTestStatus === 'CONNECTED') return 'connected';
  if (conn.lastTestStatus === 'UNAUTHORIZED') return 'unauthorized';
  if (conn.lastTestStatus === 'FAILED') return 'failed';
  if (conn.lastTestStatus === 'UNCONFIGURED') return 'unconfigured';
  return 'untested';
}

export interface KbConnectionDraft {
  provider: string;
  displayName: string;
  baseUrl: string;
  workspaceRef: string;
  apiKey: string;
  allowPrivateNetwork: boolean;
}

function trim(v: unknown): string {
  return String(v ?? '').trim();
}

function normalizeIds(ids: readonly string[] | null | undefined): string[] {
  return Array.from(new Set((ids ?? []).map((x) => trim(x)).filter(Boolean))).sort();
}

/** 连接测试参数指纹：只含会改变「测通结论」的字段（不含连接名称 / 允许范围） */
export function connectionFingerprint(draft: KbConnectionDraft): string {
  return JSON.stringify([
    trim(draft.provider).toUpperCase(),
    trim(draft.baseUrl),
    trim(draft.workspaceRef),
    trim(draft.apiKey),
    draft.allowPrivateNetwork === true ? '1' : '0'
  ]);
}

/** 已保存连接的参数指纹（密钥已存服务端，前端不再持有明文，按空串计） */
export function savedConnectionFingerprint(conn: KbConnectionVo | null | undefined): string {
  if (!conn) return '';
  return connectionFingerprint({
    provider: conn.provider,
    displayName: conn.displayName,
    baseUrl: conn.baseUrl,
    workspaceRef: conn.workspaceRef,
    apiKey: '',
    allowPrivateNetwork: conn.allowPrivateNetwork
  });
}

/** 会改变测试结论的输入项是否相对已保存连接发生变化 */
export function isTestAffectingDirty(conn: KbConnectionVo | null | undefined, draft: KbConnectionDraft): boolean {
  if (!conn) {
    return !!(trim(draft.baseUrl) || trim(draft.apiKey) || trim(draft.workspaceRef) || trim(draft.displayName));
  }
  return (
    trim(draft.provider).toUpperCase() !== trim(conn.provider).toUpperCase() ||
    trim(draft.baseUrl) !== trim(conn.baseUrl) ||
    trim(draft.workspaceRef) !== trim(conn.workspaceRef) ||
    trim(draft.apiKey) !== '' ||
    draft.allowPrivateNetwork !== conn.allowPrivateNetwork
  );
}

/** 连接表单（含连接名称）是否相对已保存连接有未保存修改 */
export function isConnectionFormDirty(conn: KbConnectionVo | null | undefined, draft: KbConnectionDraft): boolean {
  if (!conn) {
    return !!(
      trim(draft.provider) ||
      trim(draft.displayName) ||
      trim(draft.baseUrl) ||
      trim(draft.workspaceRef) ||
      trim(draft.apiKey)
    );
  }
  return isTestAffectingDirty(conn, draft) || trim(draft.displayName) !== trim(conn.displayName);
}

/** 允许专家使用的知识库勾选是否相对已保存连接有未保存修改 */
export function isAllowedDirty(conn: KbConnectionVo | null | undefined, allowedIds: readonly string[]): boolean {
  if (!conn) return false;
  const saved = normalizeIds(conn.allowedKbIds);
  const next = normalizeIds(allowedIds);
  return saved.length !== next.length || saved.some((id, i) => id !== next[i]);
}

export interface KbDirtyState {
  formDirty: boolean;
  testInvalidated: boolean;
  allowedDirty: boolean;
}

export function connectionDirtyState(
  conn: KbConnectionVo | null | undefined,
  draft: KbConnectionDraft,
  allowedIds: readonly string[]
): KbDirtyState {
  const testInvalidated = isTestAffectingDirty(conn, draft);
  return {
    formDirty: isConnectionFormDirty(conn, draft),
    testInvalidated,
    allowedDirty: isAllowedDirty(conn, allowedIds)
  };
}

export function hasAnyDirty(dirty: KbDirtyState): boolean {
  return dirty.formDirty || dirty.testInvalidated || dirty.allowedDirty;
}

export interface KbStatusInput {
  conn: KbConnectionVo | null;
  creating: boolean;
  testing: boolean;
  saveError: string;
  testResult: KbTestResultVo | null;
  testedFingerprint: string | null;
  currentFingerprint: string;
  dirty: KbDirtyState;
  /** 测试参数改动过（即使已改回原值）必须重新测试，旧结果不能复活 */
  testStale?: boolean;
}

/**
 * 六态 + 未配置的统一状态规则：
 * 只显示当前输入的测试进度。旧请求未结束时，仍禁用重测按钮。
 * 保存失败 > 连接输入改动过 > 当前指纹匹配的测试结果 > 其他未保存修改 > 已保存连接状态。
 */
export function resolveConnectionUiStatus(input: KbStatusInput): KbConnectionUiStatus {
  if (input.testing && !input.testStale) return 'testing';
  if (input.saveError) return 'save-failed';
  if (input.testStale) return 'dirty';
  const testValid =
    !!input.testResult && input.testedFingerprint !== null && input.testedFingerprint === input.currentFingerprint;
  if (testValid) return testResultStatus(input.testResult!.status);
  if (input.dirty.testInvalidated || input.dirty.formDirty || input.dirty.allowedDirty) return 'dirty';
  if (!input.conn && !input.creating) return 'unconfigured';
  if (!input.conn) return 'untested';
  return connectionStatusFromConn(input.conn, false);
}

/** 未重测直接保存是否需要二次确认：连接测试参数有改动且当前没有匹配的「测试通过」结果 */
export function saveNeedsConfirm(
  conn: KbConnectionVo | null | undefined,
  draft: KbConnectionDraft,
  testResult: KbTestResultVo | null,
  testedFingerprint: string | null,
  currentFingerprint: string
): boolean {
  if (!isTestAffectingDirty(conn, draft)) return false;
  const connected =
    !!testResult &&
    testResult.status === 'CONNECTED' &&
    testedFingerprint !== null &&
    testedFingerprint === currentFingerprint;
  return !connected;
}

export interface KbConnectionBadge {
  text: string;
  tone: 'neutral' | 'info' | 'success' | 'danger' | 'warning';
}

/** 状态徽标用文字标识，不仅靠颜色 */
export function connectionBadge(status: KbConnectionUiStatus): KbConnectionBadge {
  switch (status) {
    case 'testing':
      return { text: '测试中', tone: 'info' };
    case 'connected':
      return { text: '连接正常', tone: 'success' };
    case 'failed':
      return { text: '连接失败', tone: 'danger' };
    case 'unauthorized':
      return { text: '未授权', tone: 'danger' };
    case 'untested':
      return { text: '未测试', tone: 'neutral' };
    case 'dirty':
      return { text: '有未保存修改', tone: 'warning' };
    case 'save-failed':
      return { text: '保存失败', tone: 'danger' };
    default:
      return { text: '未配置', tone: 'neutral' };
  }
}

export interface KbBannerInput {
  status: KbConnectionUiStatus;
  dirty?: KbDirtyState;
  creating?: boolean;
  providerName?: string;
  testResult?: KbTestResultVo | null;
  lastTestMessage?: string | null;
  lastTestAt?: string | null;
  allowedCount?: number | null;
  saveError?: string;
  now?: Date;
}

export interface KbStatusBanner {
  tone: 'info' | 'success' | 'danger' | 'warning' | 'muted';
  icon: string;
  text: string;
  action: 'retry' | 'change-key' | null;
  right: string;
}

/** 单状态条：六种状态 + 未授权 + 表单里测试返回未配置 */
export function connectionBannerView(input: KbBannerInput): KbStatusBanner | null {
  const { status, testResult } = input;
  if (status === 'testing') {
    return {
      tone: 'info',
      icon: 'loader-circle',
      text: '正在测试连接…（最多等 3 秒）',
      action: null,
      right: ''
    };
  }
  if (status === 'save-failed') {
    return {
      tone: 'danger',
      icon: 'warn',
      text: `保存失败 · ${input.saveError || '请稍后重试'}`,
      action: null,
      right: ''
    };
  }
  if (status === 'dirty') {
    const dirty = input.dirty;
    if (input.creating) {
      return {
        tone: 'warning',
        icon: 'warn',
        text: '未测试 · 保存前请先测试连接',
        action: null,
        right: '保存前请重新测试'
      };
    }
    if (dirty?.testInvalidated) {
      return {
        tone: 'warning',
        icon: 'warn',
        text: '连接信息已改动，请重新测试。',
        action: null,
        right: ''
      };
    }
    if (dirty?.allowedDirty && !dirty.formDirty) {
      return {
        tone: 'warning',
        icon: 'warn',
        text: '有未保存修改 · 允许专家使用的知识库尚未保存',
        action: null,
        right: '保存后生效'
      };
    }
    return {
      tone: 'warning',
      icon: 'warn',
      text: '有未保存修改 · 尚未保存',
      action: null,
      right: '保存后生效'
    };
  }
  if (status === 'connected') {
    const parts: string[] = [];
    if (input.providerName) parts.push(input.providerName);
    parts.push('连接正常');
    if (testResult && testResult.durationMs !== null && testResult.durationMs !== undefined) {
      parts.push(`检索延迟 ${testResult.durationMs} ms`);
    }
    if (input.allowedCount !== null && input.allowedCount !== undefined) {
      parts.push(`已允许 ${input.allowedCount} 个知识库`);
    }
    const time = formatTestTime(input.lastTestAt, input.now);
    return {
      tone: 'success',
      icon: 'check-circle',
      text: parts.join(' · '),
      action: null,
      right: time ? `最后检查 ${time}` : ''
    };
  }
  if (status === 'untested') {
    return {
      tone: 'muted',
      icon: 'circle',
      text: '未测试 · 上次保存后还没测试',
      action: null,
      right: ''
    };
  }
  if (status === 'failed') {
    const msg = testResult?.message || input.lastTestMessage || '无法访问服务地址（超时或网络不通）';
    return {
      tone: 'danger',
      icon: 'warn',
      text: `连接失败 · ${msg}`,
      action: 'retry',
      right: ''
    };
  }
  if (status === 'unauthorized') {
    const msg = testResult?.message || input.lastTestMessage || '密钥无效或没有检索权限（401）';
    return {
      tone: 'danger',
      icon: 'warn',
      text: `未授权 · ${msg}`,
      action: 'change-key',
      right: ''
    };
  }
  if (status === 'unconfigured' && testResult && testResult.status === 'UNCONFIGURED') {
    return {
      tone: 'danger',
      icon: 'warn',
      text: `未配置 · ${testResult.message || '请先填写服务地址和 API Key'}`,
      action: null,
      right: ''
    };
  }
  return null;
}

function pad2(n: number): string {
  return String(n).padStart(2, '0');
}

/** 最后检查时间：今天 14:20 / 昨天 09:05 / 2026-12-20 08:30；解析不了原样返回 */
export function formatTestTime(raw: string | null | undefined, now: Date = new Date()): string {
  const s = String(raw ?? '').trim();
  if (!s) return '';
  const m = /^(\d{4})-(\d{2})-(\d{2})[ T](\d{2}):(\d{2})/.exec(s);
  if (!m) return s;
  const y = Number(m[1]);
  const mo = Number(m[2]);
  const d = Number(m[3]);
  const hh = m[4];
  const mm = m[5];
  const sameDay = (dt: Date) => dt.getFullYear() === y && dt.getMonth() + 1 === mo && dt.getDate() === d;
  if (sameDay(now)) return `今天 ${hh}:${mm}`;
  const yesterday = new Date(now.getFullYear(), now.getMonth(), now.getDate() - 1);
  if (sameDay(yesterday)) return `昨天 ${hh}:${mm}`;
  return `${y}-${pad2(mo)}-${pad2(d)} ${hh}:${mm}`;
}

/** 表单最小校验：服务地址必填且 http/https；新连接必须填 API Key，已有密钥可留空 */
export function connectionFormError(form: { baseUrl: string; apiKey: string }, hasSavedKey: boolean): string {
  const baseUrl = String(form.baseUrl ?? '').trim();
  if (!baseUrl) return '请填写服务地址';
  if (!/^https?:\/\//i.test(baseUrl)) return '服务地址需以 http:// 或 https:// 开头';
  if (!String(form.apiKey ?? '').trim() && !hasSavedKey) return '请填写 API Key';
  return '';
}

export const KB_MAX_FILE_BYTES = 50 * 1024 * 1024;
export const KB_ACCEPT_EXTENSIONS = ['.pdf', '.docx', '.doc', '.md'] as const;
export const KB_ACCEPT_ATTR =
  '.pdf,.docx,.doc,.md,application/pdf,application/msword,application/vnd.openxmlformats-officedocument.wordprocessingml.document,text/markdown';

/** 前端预检（只做提示，不替代后端扩展名 + MIME + 文件头三重校验与 50 MB 硬限） */
export function validateKbFile(file: { name: string; size: number }): string {
  const name = String(file?.name ?? '').toLowerCase();
  const dot = name.lastIndexOf('.');
  const ext = dot >= 0 ? name.slice(dot) : '';
  if (!(KB_ACCEPT_EXTENSIONS as readonly string[]).includes(ext)) return '仅支持 PDF / Word / Markdown 文件';
  if (Number(file?.size ?? 0) > KB_MAX_FILE_BYTES) return '单个文件不能超过 50 MB';
  return '';
}

export function documentStatusText(status: KbDocumentStatus): string {
  if (status === 'UPLOADING') return '上传中';
  if (status === 'PARSING') return '解析中';
  if (status === 'READY') return '已就绪';
  return '解析失败';
}

export function documentStatusTone(status: KbDocumentStatus): 'info' | 'success' | 'danger' {
  if (status === 'READY') return 'success';
  if (status === 'FAILED') return 'danger';
  return 'info';
}

export function isDocumentInProgress(status: KbDocumentStatus): boolean {
  return status === 'UPLOADING' || status === 'PARSING';
}

/** 只有存在上传中 / 解析中的文档才需要定时刷新；全部就绪或失败就停表 */
export function shouldPollDocuments(docs: readonly Pick<KbDocumentVo, 'uploadStatus'>[]): boolean {
  return docs.some((d) => isDocumentInProgress(d.uploadStatus));
}

export const KB_DOCUMENT_POLL_INTERVAL_MS = 3000;

/* ---------- Q3 同源文档列表（本地台账 + 外部上传只读行） ---------- */

/** 外部上传行操作列提示（非本系统上传，前端不提供删除 / 重试） */
export const KB_EXTERNAL_DOC_HINT = '非本系统上传，请到知识库服务里管理';

/** 知识库服务不可用且后端未给 externalMessage 时的缺省提示 */
export const KB_EXTERNAL_UNAVAILABLE_TEXT = '知识库服务暂不可用，下面只显示本系统上传的文档';

/** origin 判定：只认 EXTERNAL，其余（缺失 / 旧响应 / 乱值）一律按 LOCAL */
export function docOrigin(raw: unknown): KbDocumentOrigin {
  return String(raw ?? '').trim().toUpperCase() === 'EXTERNAL' ? 'EXTERNAL' : 'LOCAL';
}

/** 按 origin 统计本地 / 外部份数（0 也算出来，供副标题展示） */
export function documentOriginCounts(
  items: readonly Pick<KbDocumentVo, 'origin'>[] | null | undefined
): { local: number; external: number } {
  let local = 0;
  let external = 0;
  for (const item of items ?? []) {
    if (docOrigin(item?.origin) === 'EXTERNAL') external++;
    else local++;
  }
  return { local, external };
}

/** 文档区副标题：`其中 N 份经本系统上传，M 份为外部上传（只读）`（0 也显示） */
export function documentOriginSubtitle(items: readonly Pick<KbDocumentVo, 'origin'>[] | null | undefined): string {
  const { local, external } = documentOriginCounts(items);
  return `其中 ${local} 份经本系统上传，${external} 份为外部上传（只读）`;
}

/** 外部服务不可用提示：不可用才出文案；优先 externalMessage，空则缺省文案 */
export function externalUnavailableNotice(
  unavailable: boolean | null | undefined,
  message: string | null | undefined
): string {
  if (unavailable !== true) return '';
  const text = String(message ?? '').trim();
  return text || KB_EXTERNAL_UNAVAILABLE_TEXT;
}

function withDocumentOriginFlags(doc: KbDocumentVo): KbDocumentVo {
  const origin = docOrigin(doc.origin);
  return { ...doc, origin, readOnly: origin === 'EXTERNAL' || doc.readOnly === true };
}

/**
 * 列表结果兼容归一（纯函数，供面板容错）：
 * - 新响应对象：items / externalUnavailable / externalMessage 原样（trim）；
 * - 旧响应数组：按全 LOCAL、externalUnavailable=false；
 * - null / 空对象：安全空结果。
 */
export function normalizeDocumentListResult(
  raw: KbDocumentListVo | readonly KbDocumentVo[] | null | undefined
): KbDocumentListVo {
  if (Array.isArray(raw)) {
    return {
      items: raw.map(withDocumentOriginFlags),
      externalUnavailable: false,
      externalMessage: null
    };
  }
  if (!raw || typeof raw !== 'object') {
    return { items: [], externalUnavailable: false, externalMessage: null };
  }
  const list = raw as KbDocumentListVo;
  const items = Array.isArray(list.items) ? list.items.map(withDocumentOriginFlags) : [];
  const message = typeof list.externalMessage === 'string' ? list.externalMessage.trim() : '';
  return {
    items,
    externalUnavailable: list.externalUnavailable === true,
    externalMessage: message || null
  };
}

/** 失败原因行：有后端原因用原因；外部上传只读行只写解析失败（只读管理提示仅放操作列悬停 title） */
export function failedDocReason(
  doc: Pick<KbDocumentVo, 'errorMessage' | 'externalDocId'> & { origin?: unknown }
): string {
  const reason = String(doc?.errorMessage ?? '').trim() || '文件可能已损坏或格式不受支持';
  if (docOrigin(doc?.origin) === 'EXTERNAL') {
    return `解析失败：${reason}。`;
  }
  if (!String(doc?.externalDocId ?? '').trim()) {
    return `解析失败：${reason}；请删除后重新上传。`;
  }
  return `解析失败：${reason}；点「重试」重新解析，或删除后换一份。`;
}

export function toggleKbId(ids: readonly string[], id: string, checked: boolean): string[] {
  const key = String(id ?? '').trim();
  if (!key) return [...ids];
  if (checked) return ids.includes(key) ? [...ids] : [...ids, key];
  return ids.filter((x) => x !== key);
}

/** 当前查看的知识库：优先保留已选行；否则第一个允许专家使用的库；再否则第一个库 */
export function resolveCurrentKbId(
  kbs: readonly KbKnowledgeBaseVo[],
  preferredId: string | null | undefined,
  allowedIds: readonly string[] = []
): string {
  const preferred = trim(preferredId);
  if (preferred && kbs.some((k) => k.id === preferred)) return preferred;
  for (const id of allowedIds) {
    if (kbs.some((k) => k.id === id)) return id;
  }
  return kbs.length ? kbs[0].id : '';
}

/** 上传目标：只认当前查看的知识库；当前库不在列表里就返回空（不再自动猜第一个库） */
export function uploadTargetKbId(currentKbId: string | null | undefined, kbs: readonly KbKnowledgeBaseVo[]): string {
  const id = trim(currentKbId);
  return id && kbs.some((k) => k.id === id) ? id : '';
}

export function kbNamesFromList(kbs: readonly KbKnowledgeBaseVo[]): Record<string, string> {
  const out: Record<string, string> = {};
  for (const kb of kbs) {
    const id = String(kb.id ?? '').trim();
    const name = String(kb.name ?? '').trim();
    if (id && name) out[id] = name;
  }
  return out;
}

/** 上传返回的文档按 id 合并：已有则替换，没有则放最前；外部只读行 id 为 null，不参与按 id 匹配 */
export function mergeUploadedDocument(list: readonly KbDocumentVo[], doc: KbDocumentVo): KbDocumentVo[] {
  const rawId = doc.id;
  if (rawId === null || rawId === undefined || String(rawId).trim() === '') {
    return [doc, ...list];
  }
  const key = String(rawId);
  const sameId = (d: KbDocumentVo) => d.id !== null && d.id !== undefined && String(d.id).trim() !== '' && String(d.id) === key;
  if (list.some(sameId)) {
    return list.map((d) => (sameId(d) ? doc : d));
  }
  return [doc, ...list];
}

/** 成员只读摘要：按允许的知识库列出名称与文档数（拿不到份数用 —） */
export function memberKbSummary(
  conn: KbConnectionVo | null | undefined,
  counts: Record<string, number | null> = {}
): { names: string; total: number | null; detail: string } {
  if (!conn) return { names: '', total: null, detail: '' };
  const ids = normalizeIds(conn.allowedKbIds);
  const names = ids.map((id) => conn.kbNames?.[id] || id);
  const known = ids.map((id) => counts[id]).filter((n): n is number => typeof n === 'number' && n >= 0);
  const total = known.length === ids.length ? known.reduce((a, b) => a + b, 0) : null;
  const detail = ids
    .map((id, i) => `${names[i]} ${typeof counts[id] === 'number' ? `${counts[id]} 份` : '—'}`)
    .join(' · ');
  return { names: names.join('、'), total, detail };
}

/* ---------- 检索与引用（Q4-1 图面 + 工单口径：检索日志 / 引用命中率 / 检索验收题） ---------- */

export type KbCallLogTone = 'info' | 'success' | 'warning' | 'danger';

const CALL_LOG_STATUS_TEXT: Record<KbCallLogStatus, string> = {
  OK: '成功',
  EMPTY: '无命中',
  DEGRADED: '降级',
  BLOCKED: '被拦截',
  ERROR: '失败'
};

const CALL_LOG_STATUS_TONE: Record<KbCallLogStatus, KbCallLogTone> = {
  OK: 'success',
  EMPTY: 'info',
  DEGRADED: 'warning',
  BLOCKED: 'warning',
  ERROR: 'danger'
};

/** 状态显示人话（文字标识，不只看颜色）；未知状态按失败 */
export function callLogStatusText(status: KbCallLogStatus | string | null | undefined): string {
  const key = String(status ?? '').toUpperCase() as KbCallLogStatus;
  return CALL_LOG_STATUS_TEXT[key] ?? '失败';
}

export function callLogStatusTone(status: KbCallLogStatus | string | null | undefined): KbCallLogTone {
  const key = String(status ?? '').toUpperCase() as KbCallLogStatus;
  return CALL_LOG_STATUS_TONE[key] ?? 'danger';
}

/** 引用命中率口径提示（悬停说明） */
export const KB_CITATION_HIT_RATE_HINT = '回答带出处的比例（近 30 天命中数 ÷ 全部检索）';

/** citationHitRate 为 0–100 的数字；展示为百分比（保留一位小数、去掉多余 .0），异常给 — */
export function formatCitationHitRate(raw: number | string | null | undefined): string {
  if (raw === null || raw === undefined || raw === '') return '—';
  const n = Number(raw);
  if (!Number.isFinite(n)) return '—';
  const clamped = Math.min(100, Math.max(0, n));
  const rounded = Math.round(clamped * 10) / 10;
  const text = Number.isInteger(rounded) ? String(rounded) : rounded.toFixed(1);
  return `${text}%`;
}

/** 旧行 queryText 为空 → 显示「（仅哈希）」 */
export function formatCallLogQueryText(queryText: string | null | undefined): string {
  const s = String(queryText ?? '').trim();
  return s || '（仅哈希）';
}

/** 命中知识库：优先连接名称，缺失回落 connectionId，再缺失给 — */
export function formatCallLogKbName(item: {
  connectionName?: string | null;
  connectionId?: string | number | null;
} | null | undefined): string {
  const name = String(item?.connectionName ?? '').trim();
  if (name) return name;
  const id = String(item?.connectionId ?? '').trim();
  return id || '—';
}

/** 延迟：毫秒整数 + 单位；空值给 — */
export function formatCallLogDuration(durationMs: number | null | undefined): string {
  if (durationMs === null || durationMs === undefined) return '—';
  const n = Number(durationMs);
  if (!Number.isFinite(n)) return '—';
  return `${Math.max(0, Math.round(n))} ms`;
}

/** 日志时间：YYYY-MM-DD HH:mm；空值 —；不是可识别时间原样返回 */
export function formatCallLogTime(raw: string | null | undefined): string {
  const s = String(raw ?? '').trim();
  if (!s) return '—';
  const m = /^(\d{4})-(\d{2})-(\d{2})[ T](\d{2}):(\d{2})/.exec(s);
  if (!m) return s;
  return `${m[1]}-${m[2]}-${m[3]} ${m[4]}:${m[5]}`;
}

export function formatAcceptanceDate(raw: string | null | undefined): string {
  const s = String(raw ?? '').trim();
  if (!s) return '';
  const m = /^(\d{4}-\d{2}-\d{2})/.exec(s);
  return m ? m[1] : s;
}

export interface KbAcceptanceMetricView {
  text: string;
  method: string;
  hasRecord: boolean;
}

/** 检索验收题指标：「检索验收题 10/10 · 日期」+ 方法小字；空 / 0 给「暂无记录」空态 */
export function acceptanceMetricView(summary: KbCallLogSummaryVo | null | undefined): KbAcceptanceMetricView {
  const totalRaw = summary?.acceptanceTotal;
  const passedRaw = summary?.acceptancePassed;
  const total = typeof totalRaw === 'number' && Number.isFinite(totalRaw) ? Math.trunc(totalRaw) : null;
  const passed = typeof passedRaw === 'number' && Number.isFinite(passedRaw) ? Math.trunc(passedRaw) : null;
  if (total === null || total <= 0 || passed === null) {
    return { text: '检索验收题 · 暂无记录', method: '', hasRecord: false };
  }
  const date = formatAcceptanceDate(summary?.acceptanceCheckedAt);
  const method = String(summary?.acceptanceMethod ?? '').trim();
  return {
    text: `检索验收题 ${passed}/${total}${date ? ` · ${date}` : ''}`,
    method,
    hasRecord: true
  };
}

export interface KbCallLogPageMeta {
  total: number;
  pageNum: number;
  pageSize: number;
  totalPages: number;
  hasPrev: boolean;
  hasNext: boolean;
}

/** 分页元信息：按 total 与 pageSize 算总页数，决定上一页 / 下一页可用 */
export function callLogPageMeta(total: number, pageNum: number, pageSize: number): KbCallLogPageMeta {
  const size = Number.isFinite(pageSize) && pageSize > 0 ? Math.trunc(pageSize) : 20;
  const safeTotal = Number.isFinite(total) && total > 0 ? Math.trunc(total) : 0;
  const totalPages = Math.max(1, Math.ceil(safeTotal / size));
  const page = Number.isFinite(pageNum) && pageNum >= 1 ? Math.trunc(pageNum) : 1;
  return {
    total: safeTotal,
    pageNum: page,
    pageSize: size,
    totalPages,
    hasPrev: page > 1,
    hasNext: page < totalPages
  };
}

export interface KbCallLogRowView {
  key: string;
  timeText: string;
  createTimeTitle: string;
  queryText: string;
  queryTitle: string;
  kbName: string;
  hitCountText: string;
  durationText: string;
  statusText: string;
  statusTone: KbCallLogTone;
}

/** 表格行视图：把接口行转成显示文本（旧行 queryText 空 → 「（仅哈希）」） */
export function callLogRows(items: readonly KbCallLogVo[] | null | undefined): KbCallLogRowView[] {
  return (items ?? []).map((item, index) => {
    const queryText = formatCallLogQueryText(item.queryText);
    const hitRaw = Number(item.hitCount);
    const hitCount = Number.isFinite(hitRaw) ? Math.max(0, Math.trunc(hitRaw)) : 0;
    return {
      key: `${String(item.id ?? '')}#${index}`,
      timeText: formatCallLogTime(item.createTime),
      createTimeTitle: String(item.createTime ?? '').trim(),
      queryText,
      queryTitle: String(item.queryText ?? '').trim() || queryText,
      kbName: formatCallLogKbName(item),
      hitCountText: String(hitCount),
      durationText: formatCallLogDuration(item.durationMs),
      statusText: callLogStatusText(item.status),
      statusTone: callLogStatusTone(item.status)
    };
  });
}
