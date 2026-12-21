import type {
  AssistantMemoryConsolidationAbsorbed,
  AssistantMemoryConsolidationArchived,
  AssistantMemoryConsolidationBatch,
  AssistantMemoryConsolidationFields,
  AssistantMemoryConsolidationGone,
  AssistantMemoryConsolidationMerge,
  AssistantMemoryConsolidationRuleDedup,
  AssistantMemoryRecentAuto,
  AssistantMemoryRow
} from '@/api/smartdock/assistant';

/**
 * 记忆页 P0 纯函数（不碰 DOM / 存储 / 网络，可单测）：
 * 筛选（标题 / 摘要 / 正文 / 理由）、三种排序、来源 / 类型文案、老数据标题兜底、
 * relatedIds 文本解析、清单字数估算、体检进度与满载判定。
 */

export interface MemoryOption {
  value: string;
  label: string;
}

/** 来源下拉选项：ALL 哨兵避开 Element Plus 把空串当「未选」 */
export const MEMORY_SOURCE_OPTIONS: MemoryOption[] = [
  { value: 'ALL', label: '全部来源' },
  { value: 'AI', label: '模型记下' },
  { value: 'AUTO', label: '自动记下' },
  { value: 'MANUAL', label: '手动添加' }
];

/** 类型下拉选项（沿用现有文案与后端 memoryType 取值） */
export const MEMORY_TYPE_OPTIONS: MemoryOption[] = [
  { value: 'ALL', label: '全部类型' },
  { value: 'user', label: '偏好' },
  { value: 'project', label: '项目' },
  { value: 'team', label: '协作' },
  { value: 'reference', label: '参考' }
];

export const MEMORY_SORT_OPTIONS: MemoryOption[] = [
  { value: 'recent', label: '最近更新' },
  { value: 'earliest', label: '最早记录' },
  { value: 'used', label: '最近使用' }
];

const TYPE_LABEL: Record<string, string> = {
  user: '偏好',
  project: '项目',
  team: '协作',
  reference: '参考'
};

const SOURCE_LABEL: Record<string, string> = {
  AI: '模型记下',
  AUTO: '自动记下',
  MANUAL: '手动编辑'
};

/** 类型文案：未知 / 空按参考（与旧页面一致） */
export function memoryTypeLabel(type?: string | null): string {
  return TYPE_LABEL[type || 'reference'] || '参考';
}

/** 来源文案：AI / AUTO / MANUAL 三种之外一律显示「手动添加」（老数据读法） */
export function memorySourceLabel(source?: string | null): string {
  return SOURCE_LABEL[source || ''] || '手动添加';
}

/** 卡片标题：优先 title；老数据没有 title 用正文前 20 个字兜底（短标签口径：关联下拉、详情里的关联链接） */
export function memoryTitle(row: AssistantMemoryRow): string {
  const title = String(row.title ?? '').trim();
  if (title) return title;
  return String(row.content ?? '').trim().slice(0, 20);
}

/**
 * 老数据：没有摘要，标题又是从正文开头截出来的（迁移回填的标题 = 正文前 20 字，或根本没标题）。
 * 这种行卡片上只放一行整条正文——否则标题行 = 正文前 20 字、摘要行 = 整条正文，
 * 同一句话出现两遍（正文不到 20 字时原样重复）。
 */
function isSingleLineLegacy(row: AssistantMemoryRow): boolean {
  const content = String(row.content ?? '').trim();
  const summary = String(row.summary ?? '').trim();
  if (!content || summary) return false;
  const title = String(row.title ?? '').trim() || content.slice(0, 20);
  return content === title || content.startsWith(title);
}

/** 卡片标题行：一般同 memoryTitle；老数据换成整条正文（此时 memorySummary 返回空，卡片只显示这一行） */
export function memoryCardTitle(row: AssistantMemoryRow): string {
  return isSingleLineLegacy(row) ? String(row.content ?? '').trim() : memoryTitle(row);
}

/** 卡片摘要：优先 summary；没有摘要就显示正文——标题行已经放了整条正文的老数据不再重复一行 */
export function memorySummary(row: AssistantMemoryRow): string {
  const summary = String(row.summary ?? '').trim();
  if (summary) return summary;
  if (isSingleLineLegacy(row)) return '';
  return String(row.content ?? '').trim();
}

/**
 * 把 JSON 文本里字符串外的裸数字先包成字符串，避免 JSON.parse 把 19 位雪花编号
 * 转成浮点数丢精度（如 7202612200000000001 → 7202612200000000000）。
 */
function quoteBareNumbers(text: string): string {
  let out = '';
  let i = 0;
  let inString = false;
  while (i < text.length) {
    const ch = text[i];
    if (inString) {
      out += ch;
      if (ch === '\\' && i + 1 < text.length) {
        out += text[i + 1];
        i += 2;
        continue;
      }
      if (ch === '"') inString = false;
      i += 1;
      continue;
    }
    if (ch === '"') {
      inString = true;
      out += ch;
      i += 1;
      continue;
    }
    if (/[0-9]/.test(ch) || (ch === '-' && /[0-9]/.test(text[i + 1] ?? ''))) {
      const m = /^-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?/.exec(text.slice(i));
      if (m) {
        out += JSON.stringify(m[0]);
        i += m[0].length;
        continue;
      }
    }
    out += ch;
    i += 1;
  }
  return out;
}

/** relatedIds 是 JSON 数组文本；坏 JSON / 非数组 / 空值一律当空，数组里的杂质项丢弃；
 *  数字项按原文转字符串（不经过 Number，保住 19 位雪花编号精度）。 */
export function parseRelatedIds(raw?: string | null): string[] {
  if (typeof raw !== 'string') return [];
  const text = raw.trim();
  if (!text) return [];
  try {
    const parsed: unknown = JSON.parse(quoteBareNumbers(text));
    if (!Array.isArray(parsed)) return [];
    const out: string[] = [];
    for (const item of parsed) {
      if (typeof item === 'string') {
        const id = item.trim();
        if (id) out.push(id);
      } else if (typeof item === 'number' && Number.isFinite(item)) {
        out.push(String(item));
      }
    }
    return out;
  } catch {
    return [];
  }
}

export interface MemoryFilters {
  keyword?: string;
  source?: string;
  memoryType?: string;
  sort?: string;
}

/** 筛选：关键词命中标题 / 摘要 / 正文 / 理由；来源与类型按类别过滤 */
export function filterMemories(rows: AssistantMemoryRow[], filters: MemoryFilters): AssistantMemoryRow[] {
  const keyword = String(filters.keyword ?? '').trim().toLowerCase();
  const source = filters.source || 'ALL';
  const memoryType = filters.memoryType || 'ALL';
  return rows.filter((row) => {
    if (memoryType !== 'ALL' && (row.memoryType || 'reference') !== memoryType) return false;
    if (source !== 'ALL') {
      const raw = row.source || '';
      // 「手动添加」筛选包含 MANUAL 与老数据（非 AI / 非 AUTO）
      if (source === 'MANUAL') {
        if (raw === 'AI' || raw === 'AUTO') return false;
      } else if (raw !== source) {
        return false;
      }
    }
    if (!keyword) return true;
    return [row.title, row.summary, row.content, row.why].some((v) =>
      String(v ?? '').toLowerCase().includes(keyword)
    );
  });
}

function timeValue(value?: string | null): number | null {
  if (!value) return null;
  const t = Date.parse(value);
  return Number.isFinite(t) ? t : null;
}

function cmpDesc(a: number | null, b: number | null): number {
  if (a === null && b === null) return 0;
  if (a === null) return 1;
  if (b === null) return -1;
  return b - a;
}

function cmpAsc(a: number | null, b: number | null): number {
  if (a === null && b === null) return 0;
  if (a === null) return 1;
  if (b === null) return -1;
  return a - b;
}

/** 排序：recent=最近更新（updateTime 回落 createTime）倒序；earliest=最早记录正序；used=最近使用倒序（未用过排最后） */
export function sortMemories(rows: AssistantMemoryRow[], sort?: string): AssistantMemoryRow[] {
  const list = rows.slice();
  if (sort === 'earliest') {
    return list.sort((a, b) => cmpAsc(timeValue(a.createTime), timeValue(b.createTime)));
  }
  if (sort === 'used') {
    return list.sort((a, b) => cmpDesc(timeValue(a.lastUsedAt), timeValue(b.lastUsedAt)));
  }
  return list.sort((a, b) => {
    const ta = timeValue(a.updateTime) ?? timeValue(a.createTime);
    const tb = timeValue(b.updateTime) ?? timeValue(b.createTime);
    return cmpDesc(ta, tb);
  });
}

export function selectMemories(rows: AssistantMemoryRow[], filters: MemoryFilters): AssistantMemoryRow[] {
  return sortMemories(filterMemories(rows, filters), filters.sort || 'recent');
}

/** 后端清单上限（AssistantMemoryCards.CATALOG_MAX_CHARS） */
export const CATALOG_MAX_CHARS = 3000;

/**
 * 清单字数估算（与后端 catalogLine / catalogStats 同口径）：
 * 每行 `#编号 标题｜摘要`；摘要为空时只有 `#编号 标题`；标题与正文都为空的行不出行；
 * 每行另加 1 个换行，累计到 3000 字封顶（跨线的行整行不收并停止）。
 */
export function catalogChars(rows: AssistantMemoryRow[]): number {
  let total = 0;
  for (const row of rows) {
    const title = memoryTitle(row);
    if (!title) continue;
    const summary = String(row.summary ?? '').trim();
    const line = summary ? `#${row.id} ${title}｜${summary}` : `#${row.id} ${title}`;
    const add = line.length + 1;
    if (total + add > CATALOG_MAX_CHARS) break;
    total += add;
  }
  return total;
}

/** 体检进度百分比（0–100） */
export function healthPercent(activeCount: number, maxCount: number): number {
  if (!Number.isFinite(activeCount) || !Number.isFinite(maxCount) || maxCount <= 0) return 0;
  return Math.min(100, Math.max(0, Math.round((activeCount / maxCount) * 100)));
}

/** 是否满载：activeCount >= maxCount（maxCount 有效才判） */
export function isMemoryFull(activeCount: number, maxCount: number): boolean {
  return Number.isFinite(activeCount) && Number.isFinite(maxCount) && maxCount > 0 && activeCount >= maxCount;
}

/** 详情弹窗里的状态文案 */
export function memoryStatusLabel(status?: string | null): string {
  switch (status) {
    case 'SUPERSEDED':
      return '被同主题替代';
    case 'ARCHIVED':
      return '已归档';
    case 'ACTIVE':
      return '生效中';
    default:
      return status ? String(status) : '生效中';
  }
}

/**
 * 读取 / 保存失败的提示语：后端给的中文说明（没权限、开关没开等）原样显示；
 * 网络层英文原文（Network Error / timeout …）不给用户看，换成固定的中文兜底句。
 */
export function memoryErrorText(e: unknown, fallback: string): string {
  const raw = String((e as { message?: unknown } | null | undefined)?.message ?? '').trim();
  if (!raw) return fallback;
  if (/[\u4e00-\u9fa5]/.test(raw)) return raw;
  return fallback;
}

/* ===== P1：回合结束后自动记界面用到的纯函数 ===== */

/** 「只看自动记下」打开时的有效来源筛选：打开固定 AUTO，关掉回到打开前的来源筛选 */
export function effectiveSource(onlyAuto: boolean, sourceFilter?: string | null): string {
  if (onlyAuto) return 'AUTO';
  return sourceFilter || 'ALL';
}

/** 本地「已看过自动记下」的存储键与最多保留条数（防无限涨） */
export const AUTO_SEEN_KEY = 'sd.memory.auto.seen';
export const AUTO_SEEN_MAX = 100;

/** 解析本地已看过的 memoryId 列表：坏 JSON / 非数组一律当空 */
export function parseAutoSeen(raw?: string | null): string[] {
  if (typeof raw !== 'string') return [];
  try {
    const parsed: unknown = JSON.parse(raw);
    if (!Array.isArray(parsed)) return [];
    return parsed
      .filter((v) => v !== null && v !== undefined)
      .map((v) => String(v).trim())
      .filter(Boolean);
  } catch {
    return [];
  }
}

/** 合并已看过的编号并去重，保留最近 max 条（新的在末尾，超出丢最旧的） */
export function mergeAutoSeen(
  seen?: string[] | null,
  ids?: string[] | null,
  max: number = AUTO_SEEN_MAX
): string[] {
  const all = [...(seen ?? []), ...(ids ?? [])].map((v) => String(v ?? '').trim()).filter(Boolean);
  const unique = Array.from(new Set(all));
  return max > 0 ? unique.slice(-max) : [];
}

/**
 * 「刚刚自动记下」条要显示的条目：只留有 memoryId 且带 actionId 的项
 * （没有 actionId 的撤不了，不显示也不计数），再滤掉本地已看过的 memoryId。
 */
export function unseenRecentAuto(
  items?: AssistantMemoryRecentAuto[] | null,
  seen?: string[] | null
): AssistantMemoryRecentAuto[] {
  if (!Array.isArray(items)) return [];
  const seenSet = new Set((seen ?? []).map((v) => String(v).trim()).filter(Boolean));
  const out: AssistantMemoryRecentAuto[] = [];
  for (const it of items) {
    if (!it || it.memoryId === null || it.memoryId === undefined) continue;
    const memoryId = String(it.memoryId).trim();
    const actionId = String(it.actionId ?? '').trim();
    if (!memoryId || !actionId) continue;
    if (seenSet.has(memoryId)) continue;
    out.push(it);
  }
  return out;
}

/** 刚刚自动记下条里的标题：优先 title（超过 20 字截断），没有 title 用 #编号 */
export function recentAutoTitle(item: AssistantMemoryRecentAuto): string {
  const title = String(item.title ?? '').trim();
  if (title) return title.length > 20 ? title.slice(0, 20) + '…' : title;
  return '#' + String(item.memoryId);
}

/** 刚刚自动记下条的标题摘要：最多列前 max 条（默认 3 条），更多加「等」 */
export function recentAutoTitles(items?: AssistantMemoryRecentAuto[] | null, max = 3): string {
  if (!Array.isArray(items) || items.length === 0) return '';
  const names = items.slice(0, Math.max(1, max)).map(recentAutoTitle);
  return items.length > max ? names.join('、') + ' 等' : names.join('、');
}

/** 今日自动调用文案：两个都是有效数字才返回；null / undefined / 非数字返回空串 */
export function autoQuotaText(callsToday?: number | null, callLimit?: number | null): string {
  if (typeof callsToday !== 'number' || typeof callLimit !== 'number') return '';
  if (!Number.isFinite(callsToday) || !Number.isFinite(callLimit)) return '';
  return `今日自动调用 ${callsToday}/${callLimit}`;
}

/** 成本提示一句：true=解释自动记下；false=管理员未开启；null / undefined=不显示 */
export function autoCostHint(tenantAutoEnabled?: boolean | null): string {
  if (tenantAutoEnabled === true) {
    return '回合结束后会自动记下值得长期保留的偏好（每段有内容的对话通常调用 1 次模型，解析失败会再试 1 次，每次各计 1 次额度）';
  }
  if (tenantAutoEnabled === false) return '管理员未开启自动记下';
  return '';
}

/** 租户级自动记选项：memoryOptions.auto 只有 '0' 是关，缺键 / 其它都是开（默认开） */
export function memoryAutoOptionEnabled(memoryOptions?: Record<string, string> | null): boolean {
  return memoryOptions?.auto !== '0';
}

/* ===== P3：自动整理界面用到的纯函数 ===== */

export type ConsolidationAction = 'apply' | 'discard' | 'restore';

/** 租户级自动整理模式：memoryOptions.consolidate 只有 'auto' 是自动应用，其余（含缺键）默认 preview */
export function memoryConsolidateModeOf(memoryOptions?: Record<string, string> | null): 'preview' | 'auto' {
  return memoryOptions?.consolidate === 'auto' ? 'auto' : 'preview';
}

function parseDateTime(value?: string | Date | number | null): Date | null {
  if (value === null || value === undefined) return null;
  if (typeof value === 'string' && !value.trim()) return null;
  const d = value instanceof Date ? new Date(value.getTime()) : new Date(value);
  return Number.isNaN(d.getTime()) ? null : d;
}

function pad2(n: number): string {
  return String(n).padStart(2, '0');
}

/** 体检条「上次整理」时间文案：今天 HH:mm / 昨天 HH:mm / M 月 D 日 HH:mm；坏日期或空返回 '' */
export function consolidationLastText(lastAt?: string | null, now?: Date | string | number): string {
  const d = parseDateTime(lastAt);
  if (!d) return '';
  const ref = parseDateTime(now) ?? new Date();
  const hhmm = `${pad2(d.getHours())}:${pad2(d.getMinutes())}`;
  const sameDay =
    d.getFullYear() === ref.getFullYear() && d.getMonth() === ref.getMonth() && d.getDate() === ref.getDate();
  if (sameDay) return `今天 ${hhmm}`;
  const yesterday = new Date(ref.getFullYear(), ref.getMonth(), ref.getDate() - 1);
  const isYesterday =
    d.getFullYear() === yesterday.getFullYear() &&
    d.getMonth() === yesterday.getMonth() &&
    d.getDate() === yesterday.getDate();
  if (isYesterday) return `昨天 ${hhmm}`;
  return `${d.getMonth() + 1} 月 ${d.getDate()} 日 ${hhmm}`;
}

/** 整理记录卡片头一行的时间文案（同 consolidationLastText 口径；坏日期或空返回 ''） */
export function consolidationCardTime(createdAt?: string | null, now?: Date | string | number): string {
  return consolidationLastText(createdAt, now);
}

const CONSOLIDATION_STATUS_LABEL: Record<string, string> = {
  PLANNED: '计划中',
  PREVIEW: '待你看',
  APPLIED: '已应用',
  DISCARDED: '已丢弃',
  RESTORED: '已还原',
  FAILED: '失败',
  PARTIAL: '部分成功'
};

/** 整理批次状态文字：认不出的状态原样返回，空值返回 '' */
export function consolidationStatusLabel(status?: string | null): string {
  const s = String(status ?? '').trim();
  if (!s) return '';
  return CONSOLIDATION_STATUS_LABEL[s] ?? s;
}

/** 触发原因文字：COUNT_40 / DAILY_5 转人话，认不出的原样返回，空值返回 '' */
export function consolidationReasonLabel(reason?: string | null): string {
  const s = String(reason ?? '').trim();
  if (!s) return '';
  if (s === 'COUNT_40') return '记多了（到 40 条）';
  if (s === 'DAILY_5') return '隔久了 · 聊了 5 段';
  return s;
}

/** 整理批次摘要：优先 summaryText，为空按 merges / archived / ruleDedup 的条数兜底拼一句；都没有返回 '' */
export function consolidationSummaryFallback(batch?: AssistantMemoryConsolidationBatch | null): string {
  const summary = String(batch?.summaryText ?? '').trim();
  if (summary) return summary;
  const merges = consolidationMerges(batch).length;
  const archived = consolidationArchived(batch).length;
  const dedup = consolidationRuleDedup(batch).length;
  const parts: string[] = [];
  if (merges > 0) parts.push(`合并 ${merges} 组`);
  if (archived > 0) parts.push(`归档 ${archived} 条`);
  if (dedup > 0) parts.push(`去重 ${dedup} 条`);
  return parts.join('、');
}

/** 按状态算可见动作：PREVIEW → 应用 + 丢弃；APPLIED → 撤销本次整理；其它 → 无 */
export function consolidationVisibleActions(status?: string | null): ConsolidationAction[] {
  if (status === 'PREVIEW') return ['apply', 'discard'];
  if (status === 'APPLIED') return ['restore'];
  return [];
}

/** 接口返回的列表归一：非数组 / null / undefined 当空数组，过滤非对象项 */
export function normalizeConsolidationBatches(raw: unknown): AssistantMemoryConsolidationBatch[] {
  if (!Array.isArray(raw)) return [];
  return raw.filter((item): item is AssistantMemoryConsolidationBatch => !!item && typeof item === 'object');
}

/** merges 缺失或 null 当空数组 */
export function consolidationMerges(batch?: AssistantMemoryConsolidationBatch | null): AssistantMemoryConsolidationMerge[] {
  return Array.isArray(batch?.merges) ? batch.merges : [];
}

/** archived 缺失或 null 当空数组 */
export function consolidationArchived(batch?: AssistantMemoryConsolidationBatch | null): AssistantMemoryConsolidationArchived[] {
  return Array.isArray(batch?.archived) ? batch.archived : [];
}

/** ruleDedup 缺失或 null 当空数组 */
export function consolidationRuleDedup(batch?: AssistantMemoryConsolidationBatch | null): AssistantMemoryConsolidationRuleDedup[] {
  return Array.isArray(batch?.ruleDedup) ? batch.ruleDedup : [];
}

/** merge.absorbed 缺失或 null 当空数组 */
export function consolidationAbsorbed(merge?: AssistantMemoryConsolidationMerge | null): AssistantMemoryConsolidationAbsorbed[] {
  return Array.isArray(merge?.absorbed) ? merge.absorbed : [];
}

/** ruleDedup.gone 缺失或 null 当空数组 */
export function consolidationGone(rule?: AssistantMemoryConsolidationRuleDedup | null): AssistantMemoryConsolidationGone[] {
  return Array.isArray(rule?.gone) ? rule.gone : [];
}

/** 整理记录里的记忆标题：有标题用标题，否则 #编号（都没有返回 ''） */
export function consolidationMemoryTitle(title?: string | null, id?: number | string | null): string {
  const t = String(title ?? '').trim();
  if (t) return t;
  const key = id === null || id === undefined ? '' : String(id).trim();
  return key ? `#${key}` : '';
}

/** after 块里的文字：按 content → title → summary → why → appliesWhen 取第一个非空，全空返回 '' */
export function consolidationAfterText(after?: AssistantMemoryConsolidationFields | null): string {
  if (!after || typeof after !== 'object') return '';
  const values = [after.content, after.title, after.summary, after.why, after.appliesWhen];
  for (const value of values) {
    const text = String(value ?? '').trim();
    if (text) return text;
  }
  return '';
}

/** 规则去重里被去掉的正文：只取前 max 字（默认 60），超长加省略号 */
export function consolidationGoneText(content?: string | null, max: number = 60): string {
  const s = String(content ?? '').trim();
  if (!s) return '';
  const limit = Number.isFinite(max) && max > 0 ? Math.floor(max) : 60;
  return s.length > limit ? s.slice(0, limit) + '…' : s;
}

/** 这一批有没有「改了什么」可展开：merges / archived / ruleDedup 任一非空 */
export function hasConsolidationChanges(batch?: AssistantMemoryConsolidationBatch | null): boolean {
  return (
    consolidationMerges(batch).length > 0 ||
    consolidationArchived(batch).length > 0 ||
    consolidationRuleDedup(batch).length > 0
  );
}
