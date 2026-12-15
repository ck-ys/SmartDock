/**
 * 本轮文件改动（2026-12-11 文件改动摘要拍板 Q1-1 / Q2-1 / Q3-1 / Q4-1）。
 *
 * 只做三件事：从回合步骤里收集写文件结果、按路径归组、算两份文本的行差。
 * 不发请求、不碰 Vue——上一版内容由 TurnBlock 在摘要展开时按需拉。
 *
 * 口径（都在板上写过，别改）：
 * - 同一路径一轮写多次只算一个文件；第一次写的版本是「本轮基线」，最后一次给大小；
 * - 版本 1 = 本轮新建（没有上一版可比，增行按全文算）；版本 > 1 = 已有文件；缺版本号 = 未知；
 * - 行差算不出来（超大文件 / 版本接口失败）就返回 null，界面显示「—」，不编数字。
 */
import { parseFileResult, type FileResult } from './fileCard';
/** 会改文件的工具：写文件 / 改文件 / 文档工具箱（文档工具箱的写入结果同样带 path + version） */
export const TURN_FILE_TOOLS = ['write_file', 'edit_file', 'doc_toolbox'] as const;

export interface TurnFileEntry {
  path: string;
  /** 本轮第一次写出来的结果（version 是这一轮开始后的第一版，行差的基线由它定） */
  first: FileResult;
  /** 本轮最后一次写出来的结果（同路径写了多次时用它的版本 / 大小） */
  last: FileResult;
  /** 本轮写了几次（按成功步骤数，不是按版本差值猜） */
  writes: number;
  /** 本轮新建？first.version===1 → true；>1 → false；没有版本号 → null（不知道就说不知道） */
  created: boolean | null;
}

export interface CollectTurnFilesResult {
  files: TurnFileEntry[];
  /** 写文件步骤失败的数量（失败不算改动；摘要里单独说一句） */
  failed: number;
}

interface StepLike {
  name?: string;
  status?: string;
  resultFull?: unknown;
  brief?: unknown;
  argsText?: string;
}

function isTurnFileTool(name: string | undefined): boolean {
  return !!name && (TURN_FILE_TOOLS as readonly string[]).includes(name);
}

/** doc_toolbox 里只读的两个动作：它们失败不是「写入失败」 */
const DOC_READ_ACTIONS = new Set(['inspect', 'read_text']);

/** doc_toolbox 的只读动作（看结构 / 读文字）：不是文件修改 */
export function isDocToolboxReadAction(step: { name?: string; argsText?: string }): boolean {
  if (step.name !== 'doc_toolbox') {
    return false;
  }
  try {
    const args = JSON.parse(step.argsText || '{}') as { action?: unknown };
    return DOC_READ_ACTIONS.has(String(args.action ?? ''));
  } catch {
    return false;
  }
}

/** 这一步是不是真的写文件：write/edit 一定是；doc_toolbox 看 action，解析不了按写文件保守计 */
export function isTurnFileWriteStep(step: { name?: string; argsText?: string }): boolean {
  if (step.name === 'write_file' || step.name === 'edit_file') {
    return true;
  }
  if (step.name !== 'doc_toolbox') {
    return false;
  }
  try {
    const args = JSON.parse(step.argsText || '{}') as { action?: unknown };
    return !DOC_READ_ACTIONS.has(String(args.action ?? ''));
  } catch {
    return true;
  }
}

/**
 * 历史回放兜底：后端落库的 brief 只留工具结果前 120 字，JSON 常被从中间切断，
 * 严格 JSON.parse 认不出来。这里只从「已经完整出现的字段」里取值，取不到就说不知道——
 * 不补默认值、不猜版本号。只用于 status==='ok' 的写文件步骤。
 */
export function parseTruncatedFileResult(raw: unknown): FileResult | null {
  if (typeof raw !== 'string') {
    return null;
  }
  const text = raw.trim();
  if (!text.startsWith('{') || !/"ok"\s*:\s*true/.test(text)) {
    return null;
  }
  const pathMatch = /"path"\s*:\s*"((?:[^"\\]|\\.)+)"/.exec(text);
  if (!pathMatch) {
    return null;
  }
  let path = pathMatch[1];
  try {
    path = JSON.parse(`"${path}"`) as string;
  } catch {
    /* 路径里没有合法转义就按原文用 */
  }
  if (!path) {
    return null;
  }
  const str = (name: string): string | undefined => {
    const m = new RegExp(`"${name}"\\s*:\\s*"((?:[^"\\\\]|\\\\.)*)"`).exec(text);
    return m ? m[1] : undefined;
  };
  const num = (name: string): number | undefined => {
    const m = new RegExp(`"${name}"\\s*:\\s*(\\d+)`).exec(text);
    return m ? Number(m[1]) : undefined;
  };
  return {
    path,
    name: str('name'),
    bytes: num('bytes'),
    lines: num('lines'),
    version: num('version'),
    modifiedAt: num('modifiedAt')
  };
}

/** 先按完整 JSON 认；认不出再按「被截断的 JSON」兜底（历史回放 brief） */
function parseTurnFileResult(raw: unknown): FileResult | null {
  return parseFileResult(raw) ?? parseTruncatedFileResult(raw);
}

/**
 * 从回合步骤里收集本轮写出的文件。
 * 只有 status==='ok' 且结果能被 parseFileResult 认出来才算；失败步骤只计数。
 */
export function collectTurnFiles(steps: StepLike[] | null | undefined): CollectTurnFilesResult {
  const byPath = new Map<string, TurnFileEntry>();
  let failed = 0;
  for (const step of steps ?? []) {
    if (!isTurnFileTool(step.name)) {
      continue;
    }
    // doc_toolbox 的看结构 / 读文字只读动作：结果里也可能带 path，但不能算写入
    if (isDocToolboxReadAction(step)) {
      continue;
    }
    if (step.status === 'err') {
      if (isTurnFileWriteStep(step)) {
        failed++;
      }
      continue;
    }
    if (step.status !== 'ok') {
      continue;
    }
    const parsed = parseTurnFileResult(step.resultFull || step.brief);
    if (!parsed) {
      continue;
    }
    const prev = byPath.get(parsed.path);
    if (!prev) {
      byPath.set(parsed.path, {
        path: parsed.path,
        first: parsed,
        last: parsed,
        writes: 1,
        created: parsed.version === undefined || parsed.version === null ? null : parsed.version === 1
      });
      continue;
    }
    prev.writes += 1;
    // 步骤数组不保证按时间顺序（HITL 续跑会把旧步骤追加到尾部），版本号才是真时序：
    // 基线与 last 分开取——first 取最小版本，last 取最大版本；基线换了要重算 created
    const prevFirstV = prev.first.version;
    const prevLastV = prev.last.version;
    const curV = parsed.version;
    if (prevFirstV !== undefined && curV !== undefined && curV < prevFirstV) {
      prev.first = parsed;
      prev.created = curV === 1 ? true : curV > 1 ? false : null;
    }
    if (curV === undefined ? prevLastV === undefined : prevLastV === undefined || curV >= prevLastV) {
      prev.last = parsed;
    }
  }
  return { files: [...byPath.values()], failed };
}

export interface LineDiff {
  /** 新增行数；null = 文件太大没逐行比 */
  added: number | null;
  /** 删除行数；null = 同上 */
  removed: number | null;
  capped: boolean;
}

/** 逐行比较的上限：超过就不比，界面说「大文件未逐行比」——比卡死浏览器诚实 */
export const DIFF_MAX_LINES = 3000;
export const DIFF_MAX_CHARS = 1_500_000;

/** 统一换行并丢掉末尾空行（末尾有没有换行不算改动） */
export function splitDiffLines(text: string): string[] {
  const normalized = (text ?? '').replace(/\r\n?/g, '\n');
  if (!normalized) {
    return [];
  }
  const lines = normalized.split('\n');
  if (lines.length > 0 && lines[lines.length - 1] === '') {
    lines.pop();
  }
  return lines;
}

/** 最长公共子序列长度（只算长度，两行滚动数组，内存 O(min(n,m))） */
function lcsLength(a: string[], aStart: number, n: number, b: string[], bStart: number, m: number): number {
  let prev = new Uint32Array(m + 1);
  let cur = new Uint32Array(m + 1);
  for (let i = 1; i <= n; i++) {
    const line = a[aStart + i - 1];
    for (let j = 1; j <= m; j++) {
      if (line === b[bStart + j - 1]) {
        cur[j] = prev[j - 1] + 1;
      } else {
        cur[j] = prev[j] >= cur[j - 1] ? prev[j] : cur[j - 1];
      }
    }
    const swap = prev;
    prev = cur;
    cur = swap;
  }
  return prev[m];
}

/**
 * 两份文本的行差：先掐掉相同的头尾，再对其余部分求 LCS；
 * added = 新文本剩余行 − LCS，removed = 旧文本剩余行 − LCS。
 */
export function lineDiff(oldText: string, newText: string): LineDiff {
  // 先看字符总量再切行：超大文本不该为了「数一数几行」先复制/切一遍
  if (oldText.length + newText.length > DIFF_MAX_CHARS) {
    return { added: null, removed: null, capped: true };
  }
  const oldLines = splitDiffLines(oldText);
  const newLines = splitDiffLines(newText);
  if (oldLines.length > DIFF_MAX_LINES || newLines.length > DIFF_MAX_LINES) {
    return { added: null, removed: null, capped: true };
  }
  let head = 0;
  while (head < oldLines.length && head < newLines.length && oldLines[head] === newLines[head]) {
    head++;
  }
  let tailOld = oldLines.length - 1;
  let tailNew = newLines.length - 1;
  while (tailOld >= head && tailNew >= head && oldLines[tailOld] === newLines[tailNew]) {
    tailOld--;
    tailNew--;
  }
  const oldRemain = tailOld - head + 1;
  const newRemain = tailNew - head + 1;
  if (oldRemain === 0 || newRemain === 0) {
    return { added: newRemain, removed: oldRemain, capped: false };
  }
  const lcs = lcsLength(oldLines, head, oldRemain, newLines, head, newRemain);
  return { added: newRemain - lcs, removed: oldRemain - lcs, capped: false };
}

export interface DiffSum {
  added: number;
  removed: number;
  /** 算不出的文件数（null 不并进合计，免得把「不知道」说成「没改」） */
  unknown: number;
}

/** 界面状态：只有真数字才配叫 ok；capped 一律 na，绝不把 null 渲染成 0 */
export interface DiffView {
  status: 'ok' | 'na';
  diff?: LineDiff;
  note?: string;
}

export function toDiffView(d: LineDiff): DiffView {
  if (d.added === null || d.removed === null) {
    return { status: 'na', note: '大文件（超过 3000 行或字符上限），未逐行比' };
  }
  return { status: 'ok', diff: d };
}

/** 摘要条合计：只加有数字的，算不出的单独计数 */
export function sumDiffs(diffs: Array<{ added: number | null; removed: number | null }>): DiffSum {
  let added = 0;
  let removed = 0;
  let unknown = 0;
  for (const d of diffs) {
    if (d.added === null || d.removed === null) {
      unknown++;
      continue;
    }
    added += d.added;
    removed += d.removed;
  }
  return { added, removed, unknown };
}
