/**
 * 外接知识库（二期之二 WP4-B）：`knowledge_search` 工具结果解析与来源卡纯函数。
 *
 * <p>契约（WP3 冻结）：工具结果 JSON 可含 `tool: "knowledge_search"` / `status`
 * （OK / EMPTY / DEGRADED / BLOCKED 或类似大小写）/ `references: [{index, fileName,
 * snippet, page, kbName, score}]` / `error` / `message`；同 web_search 一样可能是
 * 双层编码字符串，统一走 `parseToolJson` 容错解包。</p>
 *
 * <p>安全边界：`sourceUrl` 只接受 http/https（拒绝 javascript:/data:/相对地址）；
 * snippet / fileName 只做纯文本提取，不解析、不执行 HTML；状态不明或非 OK 时
 * 不伪造引用（由调用方只合并 OK 状态的 references）。</p>
 */
import { parseToolJson } from './toolJson';

export const KNOWLEDGE_TOOL = 'knowledge_search';
/** 来源卡最多展示 10 条（与 KbBindingCodec 的 topK 上限 10 对齐） */
export const KNOWLEDGE_MAX_SOURCES = 10;
export const KNOWLEDGE_UNAVAILABLE_TEXT = '知识库暂不可用';
export const KNOWLEDGE_BLOCKED_TEXT = '知识库不可用，本次未回答，请稍后重试';
export const KNOWLEDGE_EMPTY_TEXT = '知识库里没有找到相关资料';
/** 后端 KbSnippetSanitizer 给模型看的不可信边界标记；来源卡只展示正文，不展示这层标记 */
const SNIPPET_OPEN = '<untrusted_kb_snippet>';
const SNIPPET_CLOSE = '</untrusted_kb_snippet>';

/** 去掉最外层固定的不可信包裹（正文内被转义的 [untrusted_kb_snippet] 保留原样） */
export function cleanSnippetForDisplay(raw: string): string {
  let s = raw.trim();
  if (s.startsWith(SNIPPET_OPEN)) {
    s = s.slice(SNIPPET_OPEN.length);
    if (s.startsWith('\n') || s.startsWith('\r')) {
      s = s.slice(1);
    }
  }
  if (s.endsWith(SNIPPET_CLOSE)) {
    s = s.slice(0, -SNIPPET_CLOSE.length);
    if (s.endsWith('\n') || s.endsWith('\r')) {
      s = s.slice(0, -1);
    }
  }
  return s.trim();
}

export type KnowledgeSearchStatus = 'OK' | 'EMPTY' | 'DEGRADED' | 'BLOCKED';

export interface KnowledgeReference {
  /** 引用编号（工具给出，从 1 开始） */
  index: number;
  fileName: string;
  /** 截断片段（不可信文本，按纯文本展示） */
  snippet: string;
  /** 页码（可空；没有就不显示） */
  page?: number;
  kbName?: string;
  /** 相关度 0–1 */
  score?: number;
  /** 仅 http/https 的外部原文链接 */
  sourceUrl?: string;
}

export interface KnowledgeSearchResult {
  status: KnowledgeSearchStatus;
  degraded: boolean;
  blocked: boolean;
  empty: boolean;
  references: KnowledgeReference[];
  message: string;
  error: string;
}

function asRecord(v: unknown): Record<string, unknown> | null {
  return v && typeof v === 'object' && !Array.isArray(v) ? (v as Record<string, unknown>) : null;
}

function textOf(v: unknown): string {
  if (typeof v === 'string') {
    return v.trim();
  }
  if (typeof v === 'number' && Number.isFinite(v)) {
    return String(v);
  }
  return '';
}

function errorTextOf(v: unknown): string {
  if (typeof v === 'string') {
    return v.trim();
  }
  const o = asRecord(v);
  if (!o) {
    return '';
  }
  return ['code', 'type', 'errorType', 'message', 'msg', 'detail']
    .map((k) => textOf(o[k]))
    .filter(Boolean)
    .join(' ')
    .trim();
}

function positiveInt(v: unknown): number | undefined {
  if (typeof v === 'number') {
    return Number.isInteger(v) && v > 0 ? v : undefined;
  }
  if (typeof v === 'string' && /^\d+$/.test(v.trim())) {
    const n = Number(v.trim());
    return n > 0 ? n : undefined;
  }
  return undefined;
}

function scoreOf(v: unknown): number | undefined {
  const n = typeof v === 'number' ? v : typeof v === 'string' && v.trim() !== '' ? Number(v.trim()) : NaN;
  return Number.isFinite(n) && n >= 0 && n <= 1 ? n : undefined;
}

function truthyFlag(v: unknown): boolean {
  return v === true || v === 1 || v === '1' || (typeof v === 'string' && v.trim().toLowerCase() === 'true');
}

/** 工具名归一：忽略大小写、下划线/连字符差异 */
export function isKnowledgeToolName(name: unknown): boolean {
  if (typeof name !== 'string') {
    return false;
  }
  const n = name.trim().toLowerCase().replace(/[\s-]+/g, '_');
  return n === KNOWLEDGE_TOOL;
}

/** 只放行 http/https 且可被 URL 解析的地址；其余一律丢弃（防 javascript:/data: 等） */
export function safeHttpUrl(raw: unknown): string | undefined {
  if (typeof raw !== 'string') {
    return undefined;
  }
  const s = raw.trim();
  if (!s || /[\u0000-\u001f\u007f\s]/.test(s) || !/^https?:\/\//i.test(s)) {
    return undefined;
  }
  try {
    const u = new URL(s);
    if ((u.protocol !== 'http:' && u.protocol !== 'https:') || !u.hostname) {
      return undefined;
    }
    return s;
  } catch {
    return undefined;
  }
}

/** 解析 references 数组：非法项 / 非法字段安全忽略，未知字段忽略 */
export function parseKnowledgeReferences(raw: unknown): KnowledgeReference[] {
  if (!Array.isArray(raw)) {
    return [];
  }
  const out: KnowledgeReference[] = [];
  for (const item of raw) {
    const o = asRecord(item);
    if (!o) {
      continue;
    }
    const index = positiveInt(o.index);
    const fileName = textOf(o.fileName ?? o.file_name ?? o.filename);
    if (index === undefined || !fileName) {
      continue;
    }
    const ref: KnowledgeReference = {
      index,
      fileName,
      snippet: typeof o.snippet === 'string' ? cleanSnippetForDisplay(o.snippet) : ''
    };
    const page = positiveInt(o.page ?? o.pageNumber ?? o.page_number);
    if (page !== undefined) {
      ref.page = page;
    }
    const kbName = textOf(o.kbName ?? o.kb_name ?? o.knowledgeBaseName);
    if (kbName) {
      ref.kbName = kbName;
    }
    const score = scoreOf(o.score);
    if (score !== undefined) {
      ref.score = score;
    }
    const sourceUrl = safeHttpUrl(o.sourceUrl ?? o.source_url);
    if (sourceUrl) {
      ref.sourceUrl = sourceUrl;
    }
    out.push(ref);
  }
  return out;
}

function normalizeStatus(raw: unknown): { present: boolean; status: KnowledgeSearchStatus | null } {
  if (typeof raw === 'number') {
    if (raw === 200) {
      return { present: true, status: 'OK' };
    }
    return { present: true, status: 'DEGRADED' };
  }
  if (typeof raw !== 'string') {
    return { present: false, status: null };
  }
  const s = raw.trim();
  if (!s) {
    return { present: false, status: null };
  }
  const k = s.toUpperCase().replace(/[\s-]+/g, '_');
  if (['OK', 'SUCCESS', 'SUCCEEDED', 'DONE', 'READY', 'NORMAL', 'COMPLETED'].includes(k)) {
    return { present: true, status: 'OK' };
  }
  if (['EMPTY', 'NO_RESULT', 'NO_RESULTS', 'NO_HIT', 'NO_HITS', 'NOT_FOUND', 'NONE', 'ZERO'].includes(k)) {
    return { present: true, status: 'EMPTY' };
  }
  if (['BLOCKED', 'BLOCK', 'POLICY_BLOCK', 'FAILURE_POLICY_BLOCK', 'KB_BLOCKED', 'KNOWLEDGE_BLOCKED'].includes(k)) {
    return { present: true, status: 'BLOCKED' };
  }
  if (
    ['DEGRADED', 'DEGRADE', 'UNAVAILABLE', 'ERROR', 'FAILED', 'FAIL', 'FAILURE', 'TIMEOUT', 'UPSTREAM_ERROR', 'UNAUTHORIZED', 'FORBIDDEN', 'DISABLED', 'RATE_LIMITED'].includes(
      k
    )
  ) {
    return { present: true, status: 'DEGRADED' };
  }
  if (/BLOCK/.test(k)) {
    return { present: true, status: 'BLOCKED' };
  }
  if (/DEGRAD|UNAVAIL|ERROR|FAIL|TIMEOUT|UNAUTH|FORBID/.test(k)) {
    return { present: true, status: 'DEGRADED' };
  }
  if (/EMPTY|NO_?RESULT|NO_?HIT|NOT_?FOUND/.test(k)) {
    return { present: true, status: 'EMPTY' };
  }
  if (/^OK/.test(k)) {
    return { present: true, status: 'OK' };
  }
  return { present: true, status: null };
}

function knowledgeStatusFromText(text: string): KnowledgeSearchStatus | null {
  if (!text) {
    return null;
  }
  if (/\bBLOCKED\b/i.test(text) || /阻断|本次未回答/.test(text)) {
    return 'BLOCKED';
  }
  if (/知识库暂不可用|知识库不可用|知识库未授权|暂不可用|未授权|不可用|\bDEGRADED\b|\bUNAVAILABLE\b/i.test(text)) {
    return 'DEGRADED';
  }
  return null;
}

function buildResult(
  status: KnowledgeSearchStatus,
  references: KnowledgeReference[],
  message: string,
  error: string
): KnowledgeSearchResult {
  return {
    status,
    degraded: status === 'DEGRADED',
    blocked: status === 'BLOCKED',
    empty: status === 'EMPTY',
    references,
    message,
    error
  };
}

/**
 * 从 `knowledge_search` 工具结果识别并解析。返回 null = 不是知识库结果 / 无法识别
 * （调用方保持既有状态不清空）；返回结果时 status 已归一。
 */
export function parseKnowledgeSearchResult(raw: unknown, toolName?: string): KnowledgeSearchResult | null {
  let payload: Record<string, unknown> | null = null;
  if (typeof raw === 'string') {
    const rawText = raw.trim();
    if (!rawText) {
      return isKnowledgeToolName(toolName) ? buildResult('EMPTY', [], '', '') : null;
    }
    const parsed = parseToolJson(rawText);
    if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
      payload = parsed as unknown as Record<string, unknown>;
    } else {
      // 纯文本兜底：只认明确的降级 / 阻断文案，且必须处在 knowledge_search 工具上下文
      const k = knowledgeStatusFromText(rawText);
      return k && isKnowledgeToolName(toolName) ? buildResult(k, [], rawText, '') : null;
    }
  } else {
    payload = asRecord(raw);
    if (!payload) {
      return null;
    }
  }

  const toolRaw = textOf(payload.tool ?? payload.toolName ?? payload.name);
  if (toolRaw && !isKnowledgeToolName(toolRaw)) {
    return null;
  }
  const hasKnowledgeSignal = isKnowledgeToolName(toolRaw) || isKnowledgeToolName(toolName);
  const refsRaw = Array.isArray(payload.references) ? payload.references : Array.isArray(payload.refs) ? payload.refs : null;
  if (!hasKnowledgeSignal && !refsRaw) {
    return null;
  }

  const references = parseKnowledgeReferences(refsRaw ?? []);
  const norm = normalizeStatus(payload.status ?? payload.state ?? payload.resultStatus);
  const errorText = errorTextOf(payload.error ?? payload.errorMessage ?? payload.errorType);
  const messageText = textOf(payload.message ?? payload.msg ?? payload.reason);
  const blockedFlag = truthyFlag(payload.blocked) || truthyFlag(payload.isBlocked) || truthyFlag(payload.block);
  const degradedFlag = truthyFlag(payload.degraded) || truthyFlag(payload.isDegraded);
  const emptyFlag = truthyFlag(payload.empty) || truthyFlag(payload.isEmpty);
  const rawStatusText = typeof payload.status === 'string' ? payload.status : '';
  const combinedText = `${rawStatusText} ${errorText} ${messageText}`;
  const saysBlocked = /\bBLOCKED\b/i.test(combinedText) || /阻断|本次未回答/.test(combinedText);
  const saysDegraded =
    /知识库暂不可用|知识库不可用|知识库未授权|暂不可用|未授权|不可用|\bDEGRADED\b|\bUNAVAILABLE\b|\bTIMEOUT\b|\bUPSTREAM/i.test(
      combinedText
    );

  let status: KnowledgeSearchStatus;
  if (blockedFlag || norm.status === 'BLOCKED' || saysBlocked) {
    status = 'BLOCKED';
  } else if (degradedFlag || norm.status === 'DEGRADED' || errorText !== '' || saysDegraded) {
    status = 'DEGRADED';
  } else if (emptyFlag || norm.status === 'EMPTY') {
    status = 'EMPTY';
  } else if (norm.status === 'OK') {
    status = references.length > 0 ? 'OK' : 'EMPTY';
  } else if (norm.present) {
    // 未知非空状态：不冒充成功，按暂不可用处理（调用方不合并引用）
    status = 'DEGRADED';
  } else if (references.length > 0) {
    status = 'OK';
  } else {
    status = 'EMPTY';
  }

  return buildResult(status, references, messageText, errorText);
}

/**
 * 合并同一回合多次 knowledge_search 的引用：编号按工具给出的 index（只保留 1..10），
 * 同编号后到覆盖（模型最新引用指向最新结果），按编号升序。
 */
export function mergeKnowledgeReferences(
  existing: KnowledgeReference[] | null | undefined,
  incoming: KnowledgeReference[] | null | undefined
): KnowledgeReference[] {
  const byIndex = new Map<number, KnowledgeReference>();
  for (const r of [...(existing ?? []), ...(incoming ?? [])]) {
    if (!r || !Number.isInteger(r.index) || r.index < 1 || r.index > KNOWLEDGE_MAX_SOURCES || !r.fileName) {
      continue;
    }
    byIndex.set(r.index, r);
  }
  return [...byIndex.values()].sort((a, b) => a.index - b.index);
}

/** run 错误事件里的知识库降级 / 阻断判定（不误伤普通错误） */
export function knowledgeStatusFromRunError(message?: string, code?: string): KnowledgeSearchStatus | null {
  const c = String(code ?? '').trim().toUpperCase().replace(/[\s-]+/g, '_');
  if (c && /KNOWLEDGE|(^|_)KB($|_)/.test(c)) {
    if (/BLOCK/.test(c)) {
      return 'BLOCKED';
    }
    if (/DEGRAD|UNAVAIL|ERROR|FAIL|TIMEOUT|UNAUTH|FORBID|DISABLED|RATE/.test(c)) {
      return 'DEGRADED';
    }
  }
  const m = String(message ?? '').trim();
  if (!m) {
    return null;
  }
  if (/知识库/.test(m)) {
    if (/\bBLOCKED\b/i.test(m) || /阻断|本次未回答/.test(m)) {
      return 'BLOCKED';
    }
    if (/暂不可用|不可用|未授权|超时|连接失败|故障/.test(m)) {
      return 'DEGRADED';
    }
  }
  return null;
}

export interface KnowledgePreSearchResult {
  status: KnowledgeSearchStatus;
  references: KnowledgeReference[];
  query: string;
}

/**
 * 解析 CUSTOM `knowledge_pre_search` 事件（2026-12-31 Q1 系统先查知识库）。
 *
 * <p>契约：`{ status: "OK|EMPTY|DEGRADED|BLOCKED", references: [...], query }`。
 * 事件值可为对象或 JSON 字符串（兼容双层编码）。容错：非对象 / 缺状态 / 未知状态返回
 * null（调用方保持现状，旧后端不发该事件时不影响既有模型自查流程）；非 OK 状态不携带
 * 引用（不伪造引用）；OK 但没有任何合法引用按 EMPTY 处理。</p>
 */
export function parseKnowledgePreSearchEvent(raw: unknown): KnowledgePreSearchResult | null {
  let payload: Record<string, unknown> | null = null;
  if (typeof raw === 'string') {
    const text = raw.trim();
    if (!text) {
      return null;
    }
    const parsed = parseToolJson(text);
    payload = parsed ? asRecord(parsed) : null;
  } else {
    payload = asRecord(raw);
  }
  if (!payload) {
    return null;
  }
  const norm = normalizeStatus(payload.status);
  if (!norm.status) {
    return null;
  }
  const references =
    norm.status === 'OK'
      ? parseKnowledgeReferences(payload.references).filter((r) => r.index <= KNOWLEDGE_MAX_SOURCES)
      : [];
  const status: KnowledgeSearchStatus = norm.status === 'OK' && references.length === 0 ? 'EMPTY' : norm.status;
  return {
    status,
    references: status === 'OK' ? references : [],
    query: typeof payload.query === 'string' ? payload.query.trim() : ''
  };
}

/** 系统先查知识库状态行文案；BLOCKED 走既有阻断卡，返回空串不重复渲染 */
export function knowledgePreSearchStatusText(
  status: KnowledgeSearchStatus | null | undefined,
  referenceCount: number
): string {
  switch (status) {
    case 'OK':
      return referenceCount > 0 ? `已查知识库 · 命中 ${referenceCount} 条` : '未命中相关资料';
    case 'EMPTY':
      return '未命中相关资料';
    case 'DEGRADED':
      return KNOWLEDGE_UNAVAILABLE_TEXT;
    default:
      return '';
  }
}

/** 系统先查知识库的回答尾注（仅 knowledgePreSearch=true 的回合使用）；空串=不显示 */
export function knowledgePreSearchFootnote(
  status: KnowledgeSearchStatus | null | undefined,
  referenceCount: number,
  hasAnswer: boolean
): string {
  if (referenceCount > 0) {
    return `本回答引用了知识库 ${referenceCount} 条资料`;
  }
  if (hasAnswer && (status === 'EMPTY' || status === 'DEGRADED')) {
    return '知识库里没有找到相关资料，以下内容来自模型通用知识';
  }
  return '';
}

/** 状态 → 界面固定提示文案（不把后端原始报错 / 连接地址铺给用户） */
export function knowledgeNoticeFor(status: KnowledgeSearchStatus | null | undefined): string {
  switch (status) {
    case 'BLOCKED':
      return KNOWLEDGE_BLOCKED_TEXT;
    case 'DEGRADED':
      return KNOWLEDGE_UNAVAILABLE_TEXT;
    case 'EMPTY':
      return KNOWLEDGE_EMPTY_TEXT;
    default:
      return '';
  }
}

/** 工具步骤人类可读摘要（「查询知识库 · 找到 N 条资料」；不暴露库 id / 连接地址） */
export function knowledgeStepSummary(rawResult: string, toolName?: string): string {
  const parsed = parseKnowledgeSearchResult(rawResult, toolName);
  if (!parsed) {
    return '查询知识库';
  }
  if (parsed.status === 'OK') {
    return `查询知识库 · 找到 ${parsed.references.length} 条资料`;
  }
  if (parsed.status === 'EMPTY') {
    return '查询知识库 · 找到 0 条资料';
  }
  if (parsed.status === 'BLOCKED') {
    return '查询知识库 · 知识库不可用';
  }
  return '查询知识库 · 知识库暂不可用';
}
