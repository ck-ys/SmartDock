import type { BochaConfig } from './config.js';

export interface WebSearchArgs {
  query: string;
  freshness?: string;
  summary?: boolean;
  include?: string;
  exclude?: string;
  count?: number;
}

export interface BochaWebResult {
  id?: string;
  title: string;
  url: string;
  displayUrl?: string;
  snippet?: string;
  summary?: string;
  siteName?: string;
  siteIcon?: string;
  datePublished?: string;
  dateLastCrawled?: string;
  cachedPageUrl?: string;
  language?: string;
}

export interface BochaSearchResult {
  query: string;
  totalEstimatedMatches?: number;
  someResultsRemoved?: boolean;
  results: BochaWebResult[];
}

export type SearchOutcome =
  | { ok: true; data: BochaSearchResult }
  | { ok: false; error: string; status?: number; code?: string; logId?: string };

const PRESET_FRESHNESS = new Set(['noLimit', 'oneDay', 'oneWeek', 'oneMonth', 'oneYear']);
const DATE_RE = /^\d{4}-\d{2}-\d{2}$/;
const RANGE_RE = /^\d{4}-\d{2}-\d{2}\.\.\d{4}-\d{2}-\d{2}$/;

/** 校验 freshness：只能是文档列出的预设值、YYYY-MM-DD 或 YYYY-MM-DD..YYYY-MM-DD。 */
export function isValidFreshness(value: string): boolean {
  if (PRESET_FRESHNESS.has(value)) return true;
  if (DATE_RE.test(value) || RANGE_RE.test(value)) {
    const parts = value.split('..').map((s) => s.trim());
    return parts.every((s) => !Number.isNaN(Date.parse(s)));
  }
  return false;
}

export function buildSearchBody(args: WebSearchArgs): Record<string, unknown> {
  const body: Record<string, unknown> = { query: args.query.trim() };
  if (args.freshness) body.freshness = args.freshness;
  if (args.summary !== undefined) body.summary = args.summary;
  if (args.include && args.include.trim()) body.include = args.include.trim();
  if (args.exclude && args.exclude.trim()) body.exclude = args.exclude.trim();
  if (args.count !== undefined) body.count = args.count;
  return body;
}

function str(v: unknown): string | undefined {
  return typeof v === 'string' && v.length > 0 ? v : undefined;
}

function normalizeValue(v: unknown): BochaWebResult | null {
  if (!v || typeof v !== 'object') return null;
  const o = v as Record<string, unknown>;
  const title = str(o.name) || str(o.title);
  const url = str(o.url);
  if (!title || !url) return null;
  return {
    ...(str(o.id) ? { id: str(o.id) } : {}),
    title,
    url,
    ...(str(o.displayUrl) ? { displayUrl: str(o.displayUrl) } : {}),
    ...(str(o.snippet) ? { snippet: str(o.snippet) } : {}),
    ...(str(o.summary) ? { summary: str(o.summary) } : {}),
    ...(str(o.siteName) ? { siteName: str(o.siteName) } : {}),
    ...(str(o.siteIcon) ? { siteIcon: str(o.siteIcon) } : {}),
    ...(str(o.datePublished) ? { datePublished: str(o.datePublished) } : {}),
    ...(str(o.dateLastCrawled) ? { dateLastCrawled: str(o.dateLastCrawled) } : {}),
    ...(str(o.cachedPageUrl) ? { cachedPageUrl: str(o.cachedPageUrl) } : {}),
    ...(str(o.language) ? { language: str(o.language) } : {}),
  };
}

/** 解析博查响应：兼容 { data: { webPages } } 与顶层 { webPages } 两种包装。 */
export function parseSearchResponse(body: unknown, fallbackQuery: string): BochaSearchResult {
  const root =
    body && typeof body === 'object' && (body as Record<string, unknown>).data &&
    typeof (body as Record<string, unknown>).data === 'object'
      ? ((body as Record<string, unknown>).data as Record<string, unknown>)
      : ((body && typeof body === 'object' ? body : {}) as Record<string, unknown>);
  const webPages = (root.webPages && typeof root.webPages === 'object'
    ? root.webPages
    : {}) as Record<string, unknown>;
  const list = Array.isArray(webPages.value) ? webPages.value : [];
  const results = list.map(normalizeValue).filter((x): x is BochaWebResult => x !== null);
  const qc = (root.queryContext && typeof root.queryContext === 'object'
    ? root.queryContext
    : {}) as Record<string, unknown>;
  const total = webPages.totalEstimatedMatches;
  return {
    query: str(qc.originalQuery) || fallbackQuery,
    ...(typeof total === 'number' ? { totalEstimatedMatches: total } : {}),
    ...(typeof webPages.someResultsRemoved === 'boolean'
      ? { someResultsRemoved: webPages.someResultsRemoved }
      : {}),
    results,
  };
}

function describeHttpError(status: number, code: string | undefined, message: string | undefined, logId: string | undefined): string {
  const detail = [code, message, logId ? `log_id=${logId}` : ''].filter(Boolean).join(' · ');
  const map: Record<number, string> = {
    400: '请求参数不对：检查 query 是否为空，以及 freshness / count / include / exclude 是否符合文档。',
    401: 'API KEY 无效：请到 .zcode/config.json 的 mcp.servers.bocha.env 核对 BOCHA_API_KEY（博查开放平台 API KEY 管理页），改完重开会话。',
    403: '博查账户余额不足：到 https://open.bocha.cn 充值后再试。',
    429: '博查请求频率达到限制：稍等再试（限额与账户充值金额相关）。',
    500: '博查服务端异常：稍后重试；持续失败可在回复里附上 log_id 反馈博查。',
  };
  const tip = map[status] || `博查接口返回 HTTP ${status}。`;
  return `${tip}${detail ? `（${detail}）` : ''}`;
}

/** 调用博查 Web Search API。网络/超时/HTTP 错误统一转成可读中文，不抛未捕获异常。 */
export async function searchWeb(config: BochaConfig, args: WebSearchArgs): Promise<SearchOutcome> {
  if (!args.query || !args.query.trim()) {
    return { ok: false, error: 'query 不能为空。' };
  }
  if (args.freshness && !isValidFreshness(args.freshness)) {
    return {
      ok: false,
      error:
        'freshness 取值不合法：只能是 noLimit / oneDay / oneWeek / oneMonth / oneYear，或 YYYY-MM-DD、YYYY-MM-DD..YYYY-MM-DD。',
    };
  }
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), config.timeoutMs);
  let res: Response;
  try {
    res = await fetch(`${config.baseUrl}/v1/web-search`, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${config.apiKey}`,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify(buildSearchBody(args)),
      signal: controller.signal,
    });
  } catch (err) {
    clearTimeout(timer);
    const e = err as Error & { name?: string };
    if (e.name === 'AbortError') {
      return { ok: false, error: `博查搜索超时（${config.timeoutMs}ms）：可稍后重试或调大 BOCHA_TIMEOUT_MS。` };
    }
    return { ok: false, error: `连不上博查接口（${config.baseUrl}）：${e.message || String(err)}` };
  }
  clearTimeout(timer);

  const rawText = await res.text().catch(() => '');
  let json: unknown = null;
  try {
    json = rawText ? JSON.parse(rawText) : null;
  } catch {
    json = null;
  }
  const obj = (json && typeof json === 'object' ? json : {}) as Record<string, unknown>;

  if (!res.ok) {
    const code = str(obj.code) || String(res.status);
    const message = str(obj.message) || str(obj.msg);
    const logId = str(obj.log_id);
    return {
      ok: false,
      status: res.status,
      code,
      ...(logId ? { logId } : {}),
      error: describeHttpError(res.status, code, message, logId),
    };
  }

  // 有些网关会返回 HTTP 200 但 body.code 非 200
  const bodyCode = typeof obj.code === 'number' || typeof obj.code === 'string' ? String(obj.code) : undefined;
  if (bodyCode && bodyCode !== '200') {
    const status = Number(bodyCode) || res.status;
    const message = str(obj.message) || str(obj.msg);
    const logId = str(obj.log_id);
    return {
      ok: false,
      status,
      code: bodyCode,
      ...(logId ? { logId } : {}),
      error: describeHttpError(status, bodyCode, message, logId),
    };
  }

  return { ok: true, data: parseSearchResponse(json, args.query.trim()) };
}

/** 把结果渲染成供 AI 阅读的纯文本。 */
export function renderSearchText(data: BochaSearchResult): string {
  const lines: string[] = [];
  const total = typeof data.totalEstimatedMatches === 'number' ? ` · 匹配总数约 ${data.totalEstimatedMatches}` : '';
  lines.push(`博查搜索「${data.query}」返回 ${data.results.length} 条${total}${data.someResultsRemoved ? ' · 部分结果已被安全过滤' : ''}`);
  data.results.forEach((r, i) => {
    lines.push('');
    lines.push(`[${i + 1}] ${r.title}`);
    lines.push(`    ${r.url}`);
    const meta = [r.siteName, r.datePublished ? `发布 ${r.datePublished}` : ''].filter(Boolean).join(' · ');
    if (meta) lines.push(`    ${meta}`);
    if (r.summary) lines.push(`    摘要：${r.summary}`);
    if (r.snippet && r.snippet !== r.summary) lines.push(`    片段：${r.snippet}`);
  });
  if (data.results.length === 0) lines.push('（没有可读结果；可换关键词或放宽 freshness / include 限制）');
  return lines.join('\n');
}
