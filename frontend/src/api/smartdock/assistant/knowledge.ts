/**
 * 外接知识库 API 客户端（二期之二 WP4A；后端契约 WP2 `AssistantKnowledgeController`）。
 *
 * 路径前缀 `/assistant/knowledge`；统一走 `@/utils/request`，全部带 `custom.silent`（错误由知识库面板自己显示人话）。
 * 类型字段与后端 VO / BO 逐字一致：KbProviderVo / KbConnectionVo / KbTestResultVo / KbKnowledgeBaseVo /
 * KbDocumentVo / KbBinding / KbConnectionBo。凭据只回掩码（credentialMask），前端不持有明文与密文。
 */
import request from '@/utils/request';
import { getBusinessErrorCode } from '@/utils/businessError';

const ROOT = '/assistant/knowledge';

export interface KbProviderCapabilities {
  available: boolean;
  search: boolean;
  upload: boolean;
  delete: boolean;
  autoSync: boolean;
  write: boolean;
}

export interface KbProviderVo {
  type: string;
  displayName: string;
  available: boolean;
  availabilityText: string;
  capabilities: KbProviderCapabilities;
}

export type KbTestStatus = 'CONNECTED' | 'UNAUTHORIZED' | 'FAILED' | 'UNCONFIGURED';

export interface KbTestResultVo {
  status: KbTestStatus;
  message: string;
  durationMs: number | null;
  /** 测试通过后的短期凭据（5 分钟有效）；保存连接时原样带回，后端校验后才保留「连接正常」 */
  testTicket?: string | null;
}

export interface KbConnectionVo {
  configured: boolean;
  id: string | number | null;
  provider: string;
  providerDisplayName: string;
  displayName: string;
  baseUrl: string;
  workspaceRef: string;
  authType: string;
  credentialMask: string | null;
  allowedKbIds: string[];
  kbNames: Record<string, string>;
  timeoutMs: number | null;
  enabled: boolean;
  allowPrivateNetwork: boolean;
  lastTestStatus: KbTestStatus | null;
  lastTestAt: string | null;
  lastTestMessage: string | null;
}

export interface KbKnowledgeBaseVo {
  id: string;
  name: string;
  documentCount: number | null;
}

export type KbDocumentStatus = 'UPLOADING' | 'PARSING' | 'READY' | 'FAILED';

export type KbDocumentOrigin = 'LOCAL' | 'EXTERNAL';

export interface KbDocumentVo {
  /** 外部上传的只读行 id 为 null（不代表本系统台账主键） */
  id: string | number | null;
  connectionId: string | number | null;
  kbId: string | null;
  externalDocId: string | null;
  fileName: string;
  mimeType: string | null;
  sizeBytes: number | null;
  uploadStatus: KbDocumentStatus;
  errorMessage: string | null;
  createTime: string | null;
  updateTime: string | null;
  /** LOCAL=经本系统上传；EXTERNAL=知识库服务里已有的外部文档（只读） */
  origin: KbDocumentOrigin;
  readOnly: boolean;
}

/** 知识库文档列表新响应（GET /assistant/knowledge/documents）：外部文档与本地台账同源合并 */
export interface KbDocumentListVo {
  items: KbDocumentVo[];
  externalUnavailable: boolean;
  externalMessage: string | null;
}

/** 专家知识来源绑定（与后端 `KbBinding` 同构；默认 topK=5 / scoreThreshold=0.3 / DEGRADE / enabled=true） */
export interface KbBinding {
  connectionId: string | number | null;
  kbIds: string[];
  topK: number;
  scoreThreshold: number;
  failurePolicy: 'DEGRADE' | 'BLOCK';
  enabled: boolean;
}

/** 保存 / 测试连接入参（对应后端 KbConnectionBo；apiKey 留空表示沿用已有密文） */
export interface KbConnectionInput {
  provider: string;
  displayName?: string | null;
  baseUrl: string;
  workspaceRef?: string | null;
  apiKey?: string | null;
  allowPrivateNetwork?: boolean;
  timeoutMs?: number | null;
  enabled?: boolean;
  /** null / undefined = 不改范围；空数组 = 清空 */
  allowedKbIds?: readonly string[] | null;
  kbNames?: Record<string, string> | null;
  /** 测试通过后拿到的短期凭据（不传则后端按未测试处理） */
  testTicket?: string | null;
}

export interface KbConnectionPayload {
  provider: string;
  displayName?: string;
  baseUrl: string;
  workspaceRef?: string;
  apiKey?: string;
  allowPrivateNetwork: boolean;
  timeoutMs?: number;
  enabled?: boolean;
  allowedKbIds?: string[];
  kbNames?: Record<string, string>;
  testTicket?: string;
}

export interface KbTestInput {
  provider: string;
  baseUrl: string;
  workspaceRef?: string | null;
  apiKey?: string | null;
  allowPrivateNetwork?: boolean;
}

export interface KbTestPayload {
  provider: string;
  baseUrl: string;
  workspaceRef?: string;
  allowPrivateNetwork: boolean;
  apiKey?: string;
}

/* ---------- 检索日志（GET /call-logs，管理员 smartdock:assistant:config 权限；字段与后端 KbCallLogPageVo 逐字一致） ---------- */

export type KbCallLogStatus = 'OK' | 'EMPTY' | 'DEGRADED' | 'BLOCKED' | 'ERROR';

export interface KbCallLogVo {
  id: string | number;
  connectionId: string | number | null;
  connectionName: string | null;
  expertId: string | number | null;
  queryText: string | null;
  queryHash: string | null;
  hitCount: number;
  durationMs: number | null;
  status: KbCallLogStatus;
  errorType: string | null;
  /** 触发方式：SYSTEM=系统先查，TOOL=模型自查；旧行 null（2026-12-31 Q1） */
  triggerType: string | null;
  createTime: string | null;
}

export interface KbCallLogSummaryVo {
  totalCalls: number;
  citationHitCount: number;
  citationHitRate: number | null;
  acceptancePassed: number | null;
  acceptanceTotal: number | null;
  acceptanceCheckedAt: string | null;
  acceptanceMethod: string | null;
}

export interface KbCallLogPageVo {
  total: number;
  pageNum: number;
  pageSize: number;
  retentionDays: number;
  items: KbCallLogVo[];
  summary: KbCallLogSummaryVo;
}

/** 查询入参：pageNum 默认 1、pageSize 默认 20 上限 100；其余筛选项可选（status 取值 OK/EMPTY/DEGRADED/BLOCKED/ERROR，非法值不发送） */
export interface KbCallLogQuery {
  pageNum?: number;
  pageSize?: number;
  status?: string | null;
  connectionId?: string | number | null;
  keyword?: string | null;
  from?: string | null;
  to?: string | null;
}

/* ---------- 解包与归一（兼容 R 包装 / AxiosResponse 套 R / 裸对象） ---------- */

function asRecord(raw: unknown): Record<string, unknown> | null {
  return raw && typeof raw === 'object' && !Array.isArray(raw) ? (raw as Record<string, unknown>) : null;
}

function unwrapEnvelope(raw: unknown): unknown {
  let cur: unknown = raw;
  for (let i = 0; i < 5; i++) {
    if (Array.isArray(cur)) return cur;
    const obj = asRecord(cur);
    if (!obj) return cur;
    if ('data' in obj) {
      cur = obj.data;
      continue;
    }
    return cur;
  }
  return cur;
}

function toArrayPayload(raw: unknown): unknown[] {
  let cur: unknown = unwrapEnvelope(raw);
  for (let i = 0; i < 4; i++) {
    if (Array.isArray(cur)) return cur;
    const obj = asRecord(cur);
    if (!obj) return [];
    if (Array.isArray(obj.items)) return obj.items;
    if (Array.isArray(obj.list)) return obj.list;
    if (Array.isArray(obj.data)) return obj.data;
    if (obj.data !== undefined) {
      cur = obj.data;
      continue;
    }
    return [];
  }
  return [];
}

function str(v: unknown): string {
  return typeof v === 'string' ? v.trim() : v === null || v === undefined ? '' : String(v).trim();
}

function nullableStr(v: unknown): string | null {
  const s = str(v);
  return s ? s : null;
}

function num(v: unknown): number | null {
  if (typeof v === 'number' && Number.isFinite(v)) return v;
  if (typeof v === 'string' && v.trim() !== '' && Number.isFinite(Number(v))) return Number(v);
  return null;
}

function dedupeIds(list: unknown): string[] {
  if (!Array.isArray(list)) return [];
  const out: string[] = [];
  for (const item of list) {
    const id = str(item);
    if (id && !out.includes(id)) out.push(id);
  }
  return out;
}

function cleanNames(raw: unknown): Record<string, string> {
  const out: Record<string, string> = {};
  const obj = asRecord(raw);
  if (!obj) return out;
  for (const [k, v] of Object.entries(obj)) {
    const key = k.trim();
    const value = str(v);
    if (key && value) out[key] = value;
  }
  return out;
}

const PROVIDER_NAMES: Record<string, string> = {
  WEKNORA: 'WeKnora',
  RAGFLOW: 'RAGFlow',
  MAXKB: 'MaxKB',
  LANGCHAIN_CHATCHAT: 'Langchain-Chatchat',
  QANYTHING: 'QAnything'
};

const TEST_STATUSES: readonly KbTestStatus[] = ['CONNECTED', 'UNAUTHORIZED', 'FAILED', 'UNCONFIGURED'];

function normalizeTestStatus(raw: unknown): KbTestStatus | null {
  const s = str(raw).toUpperCase();
  return (TEST_STATUSES as readonly string[]).includes(s) ? (s as KbTestStatus) : null;
}

function normalizeDocStatus(raw: unknown): KbDocumentStatus {
  const s = str(raw).toLowerCase();
  if (s === 'uploading') return 'UPLOADING';
  if (s === 'parsing' || s === 'pending' || s === 'processing' || s === 'queued' || s === 'running') return 'PARSING';
  if (s === 'ready' || s === 'completed' || s === 'success') return 'READY';
  return 'FAILED';
}

function defaultCapabilities(type: string, available: boolean): KbProviderCapabilities {
  if (available && type === 'WEKNORA') {
    return { available: true, search: true, upload: true, delete: true, autoSync: false, write: false };
  }
  return { available: false, search: false, upload: false, delete: false, autoSync: false, write: false };
}

function normalizeProvider(raw: unknown): KbProviderVo | null {
  const obj = asRecord(raw);
  if (!obj) return null;
  const type = str(obj.type).toUpperCase();
  if (!type) return null;
  const available = obj.available === true;
  const capObj = asRecord(obj.capabilities);
  const caps = defaultCapabilities(type, available);
  const capabilities: KbProviderCapabilities = capObj
    ? {
        available: capObj.available === true,
        search: capObj.search === true,
        upload: capObj.upload === true,
        delete: capObj.delete === true,
        autoSync: capObj.autoSync === true,
        write: capObj.write === true
      }
    : caps;
  const displayName = str(obj.displayName) || PROVIDER_NAMES[type] || type;
  const availabilityText = str(obj.availabilityText) || (available ? '已适配' : '即将支持');
  return { type, displayName, available, availabilityText, capabilities };
}

export function unwrapKbProviders(raw: unknown): KbProviderVo[] {
  const out: KbProviderVo[] = [];
  for (const item of toArrayPayload(raw)) {
    const p = normalizeProvider(item);
    if (p) out.push(p);
  }
  return out;
}

export function unwrapKbConnection(raw: unknown): KbConnectionVo | null {
  const obj = asRecord(unwrapEnvelope(raw));
  if (!obj) return null;
  if (obj.configured === false) return null;
  const id = obj.id ?? obj.connectionId;
  if (id === null || id === undefined || String(id).trim() === '') return null;
  const provider = str(obj.provider).toUpperCase();
  return {
    configured: true,
    id: typeof id === 'number' ? id : String(id),
    provider,
    providerDisplayName: str(obj.providerDisplayName) || PROVIDER_NAMES[provider] || provider,
    displayName: str(obj.displayName),
    baseUrl: str(obj.baseUrl),
    workspaceRef: str(obj.workspaceRef),
    authType: str(obj.authType) || 'API_KEY',
    credentialMask: nullableStr(obj.credentialMask),
    allowedKbIds: dedupeIds(obj.allowedKbIds),
    kbNames: cleanNames(obj.kbNames),
    timeoutMs: num(obj.timeoutMs),
    enabled: obj.enabled !== false,
    allowPrivateNetwork: obj.allowPrivateNetwork === true,
    lastTestStatus: normalizeTestStatus(obj.lastTestStatus),
    lastTestAt: nullableStr(obj.lastTestAt),
    lastTestMessage: nullableStr(obj.lastTestMessage)
  };
}

export function unwrapKbTestResult(raw: unknown): KbTestResultVo {
  const obj = asRecord(unwrapEnvelope(raw));
  if (!obj) return { status: 'FAILED', message: '连接测试失败', durationMs: null };
  const status = normalizeTestStatus(obj.status) ?? 'FAILED';
  return {
    status,
    message: str(obj.message),
    durationMs: num(obj.durationMs ?? obj.latencyMs),
    testTicket: nullableStr(obj.testTicket ?? obj.test_ticket)
  };
}

export function unwrapKbKnowledgeBases(raw: unknown): KbKnowledgeBaseVo[] {
  const out: KbKnowledgeBaseVo[] = [];
  for (const item of toArrayPayload(raw)) {
    const obj = asRecord(item);
    if (!obj) continue;
    const id = str(obj.id ?? obj.kbId ?? obj.kb_id);
    if (!id) continue;
    out.push({
      id,
      name: str(obj.name ?? obj.kbName ?? obj.kb_name) || id,
      documentCount: num(obj.documentCount ?? obj.document_count)
    });
  }
  return out;
}

function normalizeDocOrigin(raw: unknown): KbDocumentOrigin {
  return str(raw).toUpperCase() === 'EXTERNAL' ? 'EXTERNAL' : 'LOCAL';
}

export function unwrapKbDocument(raw: unknown): KbDocumentVo | null {
  const obj = asRecord(unwrapEnvelope(raw));
  if (!obj) return null;
  const fileName = str(obj.fileName ?? obj.file_name) || '未命名文档';
  const externalDocId = nullableStr(obj.externalDocId ?? obj.external_doc_id);
  const origin = normalizeDocOrigin(obj.origin);
  const rawId = obj.id;
  let id: string | number | null;
  if (origin === 'EXTERNAL') {
    // 外部上传行不属本地台账：缺省 / null 一律保持 null，不回退到外部编号
    id = rawId === undefined || rawId === null || String(rawId).trim() === '' ? null : typeof rawId === 'number' ? rawId : String(rawId);
  } else if (rawId === undefined || rawId === null || String(rawId).trim() === '') {
    // 旧上传 / 重试响应可能不回传 id，保留原有兜底
    id = externalDocId ?? fileName;
  } else {
    id = typeof rawId === 'number' ? rawId : String(rawId);
  }
  const connectionId = obj.connectionId ?? obj.connection_id ?? null;
  return {
    id,
    connectionId: typeof connectionId === 'number' ? connectionId : nullableStr(connectionId),
    kbId: nullableStr(obj.kbId ?? obj.kb_id),
    externalDocId,
    fileName,
    mimeType: nullableStr(obj.mimeType ?? obj.mime_type),
    sizeBytes: num(obj.sizeBytes ?? obj.size_bytes),
    uploadStatus: normalizeDocStatus(obj.uploadStatus ?? obj.upload_status ?? obj.parse_status),
    errorMessage: nullableStr(obj.errorMessage ?? obj.error_message),
    createTime: nullableStr(obj.createTime ?? obj.create_time),
    updateTime: nullableStr(obj.updateTime ?? obj.update_time),
    origin,
    readOnly: origin === 'EXTERNAL' || obj.readOnly === true
  };
}

/** 旧接口（数组）兼容提取：等价于 unwrapKbDocumentList(raw).items */
export function unwrapKbDocuments(raw: unknown): KbDocumentVo[] {
  return unwrapKbDocumentList(raw).items;
}

/**
 * 解包文档列表：新响应 `{ items, externalUnavailable, externalMessage }`；
 * 兼容旧响应（裸数组 / data 数组）→ 全 LOCAL、externalUnavailable=false，不崩。
 */
export function unwrapKbDocumentList(raw: unknown): KbDocumentListVo {
  const empty: KbDocumentListVo = { items: [], externalUnavailable: false, externalMessage: null };
  const cur = unwrapEnvelope(raw);
  if (Array.isArray(cur)) {
    const items: KbDocumentVo[] = [];
    for (const item of cur) {
      const d = unwrapKbDocument(item);
      if (d) items.push(d);
    }
    return { items, externalUnavailable: false, externalMessage: null };
  }
  const obj = asRecord(cur);
  if (!obj) return empty;
  const rawItems = Array.isArray(obj.items)
    ? obj.items
    : Array.isArray(obj.list)
      ? obj.list
      : Array.isArray(obj.data)
        ? obj.data
        : [];
  const items: KbDocumentVo[] = [];
  for (const item of rawItems) {
    const d = unwrapKbDocument(item);
    if (d) items.push(d);
  }
  const externalUnavailable = obj.externalUnavailable === true || obj.external_unavailable === true;
  const externalMessage = nullableStr(obj.externalMessage ?? obj.external_message);
  return { items, externalUnavailable, externalMessage };
}

/* ---------- 检索日志解包（camelCase 为主，兼容 snake_case 旧壳） ---------- */

const CALL_LOG_STATUSES: readonly KbCallLogStatus[] = ['OK', 'EMPTY', 'DEGRADED', 'BLOCKED', 'ERROR'];

function pickField(obj: Record<string, unknown>, camel: string, snake: string): unknown {
  return obj[camel] !== undefined ? obj[camel] : obj[snake];
}

function idValue(v: unknown): string | number | null {
  if (typeof v === 'number' && Number.isFinite(v)) return v;
  const s = str(v);
  return s ? s : null;
}

function intOrNull(v: unknown): number | null {
  const n = num(v);
  return n === null ? null : Math.trunc(n);
}

function normalizeCallLogStatus(raw: unknown): KbCallLogStatus {
  const s = str(raw).toUpperCase();
  return (CALL_LOG_STATUSES as readonly string[]).includes(s) ? (s as KbCallLogStatus) : 'ERROR';
}

function normalizeCallLogItem(raw: unknown): KbCallLogVo | null {
  const obj = asRecord(raw);
  if (!obj) return null;
  const hit = num(pickField(obj, 'hitCount', 'hit_count'));
  const dur = num(pickField(obj, 'durationMs', 'duration_ms'));
  return {
    id: idValue(obj.id) ?? '',
    connectionId: idValue(pickField(obj, 'connectionId', 'connection_id')),
    connectionName: nullableStr(pickField(obj, 'connectionName', 'connection_name')),
    expertId: idValue(pickField(obj, 'expertId', 'expert_id')),
    queryText: nullableStr(pickField(obj, 'queryText', 'query_text')),
    queryHash: nullableStr(pickField(obj, 'queryHash', 'query_hash')),
    hitCount: hit === null ? 0 : Math.max(0, Math.trunc(hit)),
    durationMs: dur === null ? null : Math.max(0, Math.round(dur)),
    status: normalizeCallLogStatus(obj.status),
    errorType: nullableStr(pickField(obj, 'errorType', 'error_type')),
    triggerType: nullableStr(pickField(obj, 'triggerType', 'trigger_type')),
    createTime: nullableStr(pickField(obj, 'createTime', 'create_time'))
  };
}

function normalizeCallLogSummary(raw: unknown): KbCallLogSummaryVo {
  const obj = asRecord(raw) ?? {};
  const total = num(pickField(obj, 'totalCalls', 'total_calls'));
  const citation = num(pickField(obj, 'citationHitCount', 'citation_hit_count'));
  return {
    totalCalls: total === null ? 0 : Math.max(0, Math.trunc(total)),
    citationHitCount: citation === null ? 0 : Math.max(0, Math.trunc(citation)),
    citationHitRate: num(pickField(obj, 'citationHitRate', 'citation_hit_rate')),
    acceptancePassed: intOrNull(pickField(obj, 'acceptancePassed', 'acceptance_passed')),
    acceptanceTotal: intOrNull(pickField(obj, 'acceptanceTotal', 'acceptance_total')),
    acceptanceCheckedAt: nullableStr(pickField(obj, 'acceptanceCheckedAt', 'acceptance_checked_at')),
    acceptanceMethod: nullableStr(pickField(obj, 'acceptanceMethod', 'acceptance_method'))
  };
}

function emptyCallLogPage(): KbCallLogPageVo {
  return {
    total: 0,
    pageNum: 1,
    pageSize: 20,
    retentionDays: 90,
    items: [],
    summary: normalizeCallLogSummary(null)
  };
}

export function unwrapKbCallLogPage(raw: unknown): KbCallLogPageVo {
  const obj = asRecord(unwrapEnvelope(raw));
  if (!obj) return emptyCallLogPage();
  const rawItems = Array.isArray(obj.items)
    ? obj.items
    : Array.isArray(obj.records)
      ? obj.records
      : Array.isArray(obj.list)
        ? obj.list
        : [];
  const items = rawItems.map(normalizeCallLogItem).filter((x): x is KbCallLogVo => x !== null);
  const totalRaw = num(obj.total);
  const total = totalRaw === null ? items.length : Math.max(0, Math.trunc(totalRaw));
  const pageNumRaw = num(pickField(obj, 'pageNum', 'page_num'));
  const pageNum = pageNumRaw !== null && pageNumRaw >= 1 ? Math.trunc(pageNumRaw) : 1;
  const pageSizeRaw = num(pickField(obj, 'pageSize', 'page_size'));
  const pageSize = pageSizeRaw !== null && pageSizeRaw >= 1 ? Math.min(100, Math.trunc(pageSizeRaw)) : 20;
  const retentionRaw = num(pickField(obj, 'retentionDays', 'retention_days'));
  const retentionDays = retentionRaw !== null && retentionRaw > 0 ? Math.trunc(retentionRaw) : 90;
  return {
    total,
    pageNum,
    pageSize,
    retentionDays,
    items,
    summary: normalizeCallLogSummary(obj.summary)
  };
}

/** 查询参数组装：默认 pageNum=1 / pageSize=20（上限 100）；空筛选项不发送，非法状态不发送 */
export function buildKbCallLogParams(query: KbCallLogQuery = {}): Record<string, string | number> {
  const params: Record<string, string | number> = {};
  const pn = num(query.pageNum);
  params.pageNum = pn !== null && pn >= 1 ? Math.trunc(pn) : 1;
  const ps = num(query.pageSize);
  params.pageSize = ps !== null && ps >= 1 ? Math.min(100, Math.trunc(ps)) : 20;
  const status = str(query.status).toUpperCase();
  if ((CALL_LOG_STATUSES as readonly string[]).includes(status)) params.status = status;
  const connectionId = idValue(query.connectionId);
  if (connectionId !== null) params.connectionId = connectionId;
  const keyword = str(query.keyword);
  if (keyword) params.keyword = keyword;
  const from = str(query.from);
  if (from) params.from = from;
  const to = str(query.to);
  if (to) params.to = to;
  return params;
}

/* ---------- 入参组装 ---------- */

export function buildKbConnectionPayload(input: KbConnectionInput): KbConnectionPayload {
  const payload: KbConnectionPayload = {
    provider: str(input.provider),
    baseUrl: str(input.baseUrl),
    allowPrivateNetwork: input.allowPrivateNetwork === true
  };
  const displayName = str(input.displayName);
  if (displayName) payload.displayName = displayName;
  // 显式传入空串 = 清空工作空间（后端 resolveWorkspaceRef 对空串返回 null）；未传字段才沿用旧值
  if (input.workspaceRef !== undefined && input.workspaceRef !== null) {
    payload.workspaceRef = str(input.workspaceRef);
  }
  const apiKey = str(input.apiKey);
  if (apiKey) payload.apiKey = apiKey;
  const timeoutMs = num(input.timeoutMs);
  if (timeoutMs !== null) payload.timeoutMs = timeoutMs;
  if (typeof input.enabled === 'boolean') payload.enabled = input.enabled;
  if (input.allowedKbIds !== undefined && input.allowedKbIds !== null) {
    payload.allowedKbIds = dedupeIds(input.allowedKbIds);
  }
  if (input.kbNames !== undefined && input.kbNames !== null) {
    payload.kbNames = cleanNames(input.kbNames);
  }
  const testTicket = str(input.testTicket);
  if (testTicket) payload.testTicket = testTicket;
  return payload;
}

export function buildKbTestPayload(input: KbTestInput): KbTestPayload {
  const payload: KbTestPayload = {
    provider: str(input.provider),
    baseUrl: str(input.baseUrl),
    allowPrivateNetwork: input.allowPrivateNetwork === true
  };
  if (input.workspaceRef !== undefined && input.workspaceRef !== null) {
    payload.workspaceRef = str(input.workspaceRef);
  }
  const apiKey = str(input.apiKey);
  if (apiKey) payload.apiKey = apiKey;
  return payload;
}

/* ---------- 请求封装 ---------- */

const SILENT = { silent: true } as const;

export async function listKbProviders(): Promise<KbProviderVo[]> {
  const res = await request({ url: `${ROOT}/providers`, method: 'get', custom: { ...SILENT } });
  return unwrapKbProviders(res);
}

export async function getKbConnection(): Promise<KbConnectionVo | null> {
  const res = await request({ url: `${ROOT}/connection`, method: 'get', custom: { ...SILENT } });
  return unwrapKbConnection(res);
}

export async function saveKbConnection(data: KbConnectionInput): Promise<KbConnectionVo | null> {
  const res = await request({
    url: `${ROOT}/connection`,
    method: 'put',
    data: buildKbConnectionPayload(data),
    custom: { ...SILENT }
  });
  return unwrapKbConnection(res);
}

export async function testKbConnection(data: KbTestInput): Promise<KbTestResultVo> {
  const res = await request({
    url: `${ROOT}/connection/test`,
    method: 'post',
    data: buildKbTestPayload(data),
    custom: { ...SILENT }
  });
  return unwrapKbTestResult(res);
}

export async function listKbKnowledgeBases(): Promise<KbKnowledgeBaseVo[]> {
  const res = await request({ url: `${ROOT}/knowledge-bases`, method: 'get', custom: { ...SILENT } });
  return unwrapKbKnowledgeBases(res);
}

export async function listKbDocuments(kbId?: string | null): Promise<KbDocumentListVo> {
  const config: Record<string, unknown> = {
    url: `${ROOT}/documents`,
    method: 'get',
    custom: { ...SILENT }
  };
  const id = str(kbId);
  if (id) config.params = { kbId: id };
  const res = await request(config);
  return unwrapKbDocumentList(res);
}

export async function uploadKbDocument(
  kbId: string,
  file: File,
  onProgress?: (percent: number) => void
): Promise<KbDocumentVo | null> {
  const form = new FormData();
  form.append('kbId', kbId);
  form.append('file', file);
  const res = await request({
    url: `${ROOT}/documents`,
    method: 'post',
    data: form,
    // FormData 字符串化恒为 {}，不加 repeatSubmit:false 会被 500ms 重复提交闸拦下
    headers: { repeatSubmit: false },
    custom: { ...SILENT },
    onUploadProgress: (evt: { loaded?: number; total?: number }) => {
      if (!onProgress) return;
      const loaded = Number(evt?.loaded ?? 0);
      const total = Number(evt?.total ?? 0);
      if (total > 0) {
        onProgress(Math.max(0, Math.min(100, Math.round((loaded / total) * 100))));
      }
    }
  });
  return unwrapKbDocument(res);
}

export async function retryKbDocument(id: string | number): Promise<KbDocumentVo | null> {
  const res = await request({
    url: `${ROOT}/documents/${encodeURIComponent(String(id))}/retry`,
    method: 'post',
    custom: { ...SILENT }
  });
  return unwrapKbDocument(res);
}

export async function deleteKbDocument(id: string | number): Promise<void> {
  await request({
    url: `${ROOT}/documents/${encodeURIComponent(String(id))}`,
    method: 'delete',
    custom: { ...SILENT }
  });
}

/** 检索日志分页（GET /assistant/knowledge/call-logs；后端权限 smartdock:assistant:config；silent，失败由面板处置） */
export async function listKbCallLogs(query: KbCallLogQuery = {}): Promise<KbCallLogPageVo> {
  const res = await request({
    url: `${ROOT}/call-logs`,
    method: 'get',
    params: buildKbCallLogParams(query),
    custom: { ...SILENT }
  });
  return unwrapKbCallLogPage(res);
}

/* ---------- 错误识别与人话 ---------- */

function collectErrorText(err: unknown): string {
  if (typeof err === 'string') return err;
  const obj = asRecord(err);
  if (!obj) return '';
  const resp = asRecord(obj.response);
  const respData = resp ? asRecord(resp.data) : null;
  const data = asRecord(obj.data);
  const parts = [
    obj.message,
    obj.msg,
    obj.errorCode,
    obj.code,
    respData?.msg,
    respData?.message,
    respData?.errorCode,
    data?.msg,
    data?.message,
    data?.errorCode
  ];
  return parts.filter((p) => typeof p === 'string').join(' | ');
}

export function isPrivateNetworkConfirmRequired(err: unknown): boolean {
  return collectErrorText(err).includes('PRIVATE_NETWORK_CONFIRM_REQUIRED');
}

/** 接口无权（HTTP 403 或业务码 403）：检索日志等管理员接口据此外显无权限占位，不弹通用错误 */
export function isKbForbiddenError(err: unknown): boolean {
  if (getBusinessErrorCode(err) === 403) return true;
  const obj = asRecord(err);
  if (!obj) return false;
  const resp = asRecord(obj.response);
  if (resp && Number(resp.status) === 403) return true;
  return Number(obj.status) === 403;
}

/** 后端原话优先（response.data.msg / msg / message），没有就用兜底人话 */
export function kbErrorMessage(err: unknown, fallback: string): string {
  if (typeof err === 'string' && err.trim()) return err.trim();
  const obj = asRecord(err);
  if (obj) {
    const resp = asRecord(obj.response);
    const respData = resp ? asRecord(resp.data) : null;
    const candidates = [respData?.msg, respData?.message, obj.msg, obj.message];
    for (const c of candidates) {
      if (typeof c === 'string' && c.trim()) return c.trim();
    }
  }
  return fallback;
}

/** 上传错误翻成人话：后端 ServiceException 已带可读中文原话时保留，其余给兜底 */
export function kbUploadErrorMessage(err: unknown): string {
  const message = kbErrorMessage(err, '');
  return message || '上传失败，请稍后重试';
}
