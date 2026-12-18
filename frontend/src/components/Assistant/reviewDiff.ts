/**
 * 审查页·行级 diff 预览（答案区板 Q3-1，2026-12-17）。
 *
 * 纯函数：只算、不请求。与原 lineDiff（只算增删计数）同一组上限口径——
 * 超过 3000 行 / 150 万字符 / 截断内容 / 二进制 / 改动范围太大一律返回 na + 人话原因（「无法逐行预览」），
 * 不硬算、不编数字。行级结果带旧/新行号，删行排在增行前，长段未变行按上下文折叠成 hunk。
 */
import { DIFF_MAX_CHARS, DIFF_MAX_LINES, splitDiffLines } from './turnFiles';
import { isDocPath, isImagePath, isZipPath } from './fileCard';

/** 变更块前后保留的上下文行数（统一式 diff 的默认值） */
export const DIFF_CONTEXT_LINES = 3;
/** LCS 矩阵单元格上限（旧行数 × 新行数；防 3000×3000 级矩阵把主线程卡死） */
export const DIFF_MAX_CELLS = 4_000_000;

export interface DiffRow {
  kind: 'same' | 'add' | 'del';
  oldNo: number | null;
  newNo: number | null;
  text: string;
}

export type DiffDisplayRow =
  | DiffRow
  | { kind: 'hunk'; text: string }
  | { kind: 'skip'; count: number; text: string };

export interface DiffPreviewOk {
  status: 'ok';
  rows: DiffDisplayRow[];
  added: number;
  removed: number;
  same: number;
  /** 两版逐行一致（含空内容两侧都空） */
  identical: boolean;
  /** 两侧都是空内容 */
  empty: boolean;
}

export interface DiffPreviewNa {
  status: 'na';
  reason: string;
}

export type DiffPreview = DiffPreviewOk | DiffPreviewNa;

export interface DiffPreviewInput {
  path: string;
  oldText?: string;
  newText?: string;
  /** 本轮新建（没有上一版；基线按空内容算） */
  created?: boolean;
  oldVersion?: number | null;
  newVersion?: number | null;
  oldTruncated?: boolean;
  newTruncated?: boolean;
  /** 调用方已知的不可比原因（如上一版内容已被清理） */
  missingReason?: string;
}

/** 会话文件夹里按二进制对待的文件类型（文档 / 图片 / 压缩包不逐行比） */
export function isBinaryWorkspacePath(path: string): boolean {
  return isDocPath(path) || isImagePath(path) || isZipPath(path);
}

/** 正文里带 NUL 字节按二进制拒（纯文本不会出现） */
export function looksBinaryText(text: string): boolean {
  return text.includes('\u0000');
}

interface RawDiffResult {
  rows: DiffRow[];
  added: number;
  removed: number;
  same: number;
}

/** 变更块内「删行在前、增行在后」（回溯出来顺序相反，块内重排成统一式 diff 的读法） */
function orderChangeBlocks(rows: DiffRow[]): DiffRow[] {
  const out: DiffRow[] = [];
  let i = 0;
  while (i < rows.length) {
    if (rows[i].kind === 'same') {
      out.push(rows[i]);
      i++;
      continue;
    }
    let j = i;
    while (j < rows.length && rows[j].kind !== 'same') {
      j++;
    }
    const block = rows.slice(i, j);
    for (const r of block) {
      if (r.kind === 'del') {
        out.push(r);
      }
    }
    for (const r of block) {
      if (r.kind === 'add') {
        out.push(r);
      }
    }
    i = j;
  }
  return out;
}

function computeRawRows(oldLines: string[], newLines: string[]): RawDiffResult | null {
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
  const oldMid = oldLines.slice(head, tailOld + 1);
  const newMid = newLines.slice(head, tailNew + 1);
  const n = oldMid.length;
  const m = newMid.length;
  if (n > 0 && m > 0 && n * m > DIFF_MAX_CELLS) {
    return null;
  }

  const rows: DiffRow[] = [];
  for (let k = 0; k < head; k++) {
    rows.push({ kind: 'same', oldNo: k + 1, newNo: k + 1, text: oldLines[k] });
  }

  if (n > 0 || m > 0) {
    const midRows: DiffRow[] = [];
    if (n === 0) {
      for (let j = 0; j < m; j++) {
        midRows.push({ kind: 'add', oldNo: null, newNo: head + j + 1, text: newMid[j] });
      }
    } else if (m === 0) {
      for (let i = 0; i < n; i++) {
        midRows.push({ kind: 'del', oldNo: head + i + 1, newNo: null, text: oldMid[i] });
      }
    } else {
      const w = m + 1;
      const dp = new Uint16Array((n + 1) * w);
      for (let i = 1; i <= n; i++) {
        const line = oldMid[i - 1];
        for (let j = 1; j <= m; j++) {
          if (line === newMid[j - 1]) {
            dp[i * w + j] = dp[(i - 1) * w + (j - 1)] + 1;
          } else {
            const up = dp[(i - 1) * w + j];
            const left = dp[i * w + (j - 1)];
            dp[i * w + j] = up >= left ? up : left;
          }
        }
      }
      let i = n;
      let j = m;
      while (i > 0 || j > 0) {
        if (i > 0 && j > 0 && oldMid[i - 1] === newMid[j - 1]) {
          midRows.push({ kind: 'same', oldNo: head + i, newNo: head + j, text: oldMid[i - 1] });
          i--;
          j--;
        } else if (i > 0 && (j === 0 || dp[(i - 1) * w + j] >= dp[i * w + (j - 1)])) {
          midRows.push({ kind: 'del', oldNo: head + i, newNo: null, text: oldMid[i - 1] });
          i--;
        } else {
          midRows.push({ kind: 'add', oldNo: null, newNo: head + j, text: newMid[j - 1] });
          j--;
        }
      }
      midRows.reverse();
    }
    rows.push(...orderChangeBlocks(midRows));
  }

  for (let ko = tailOld + 1, kn = tailNew + 1; ko < oldLines.length && kn < newLines.length; ko++, kn++) {
    rows.push({ kind: 'same', oldNo: ko + 1, newNo: kn + 1, text: oldLines[ko] });
  }

  let added = 0;
  let removed = 0;
  let same = 0;
  for (const r of rows) {
    if (r.kind === 'add') added++;
    else if (r.kind === 'del') removed++;
    else same++;
  }
  return { rows, added, removed, same };
}

/** 原始行 → 带 hunk 头与省略提示的展示行（只保留改动附近 context 行） */
export function renderDiffDisplay(raw: DiffRow[], context = DIFF_CONTEXT_LINES): DiffDisplayRow[] {
  const changedIdx: number[] = [];
  for (let i = 0; i < raw.length; i++) {
    if (raw[i].kind !== 'same') {
      changedIdx.push(i);
    }
  }
  if (changedIdx.length === 0) {
    return [];
  }
  const keep = new Set<number>();
  for (const idx of changedIdx) {
    const from = Math.max(0, idx - context);
    const to = Math.min(raw.length - 1, idx + context);
    for (let k = from; k <= to; k++) {
      keep.add(k);
    }
  }
  const out: DiffDisplayRow[] = [];
  let i = 0;
  while (i < raw.length) {
    if (!keep.has(i)) {
      let j = i;
      while (j < raw.length && !keep.has(j)) {
        j++;
      }
      out.push({ kind: 'skip', count: j - i, text: `… 省略 ${j - i} 行未变 …` });
      i = j;
      continue;
    }
    let j = i;
    while (j < raw.length && keep.has(j)) {
      j++;
    }
    const seg = raw.slice(i, j);
    const oldNums = seg.filter((r) => r.oldNo != null).map((r) => r.oldNo as number);
    const newNums = seg.filter((r) => r.newNo != null).map((r) => r.newNo as number);
    const oldCount = seg.filter((r) => r.kind !== 'add').length;
    const newCount = seg.filter((r) => r.kind !== 'del').length;
    const oldStart = oldNums.length > 0 ? oldNums[0] : 0;
    const newStart = newNums.length > 0 ? newNums[0] : 0;
    out.push({ kind: 'hunk', text: `@@ -${oldStart},${oldCount} +${newStart},${newCount} @@` });
    out.push(...seg);
    i = j;
  }
  return out;
}

/**
 * 两份文本的逐行预览。
 * 检查顺序：调用方原因 → 二进制 → 版本号 → 截断 → 体积上限 → LCS 单元格上限 → 出结果。
 */
export function previewLineDiff(input: DiffPreviewInput): DiffPreview {
  if (input.missingReason) {
    return { status: 'na', reason: input.missingReason };
  }
  if (isBinaryWorkspacePath(input.path || '')) {
    return { status: 'na', reason: '二进制文件，无法逐行预览' };
  }
  const created = input.created === true;
  const oldText = created ? '' : (input.oldText ?? '');
  const newText = input.newText ?? '';
  const oldVersion = input.oldVersion ?? null;
  const newVersion = input.newVersion ?? null;
  if (created) {
    if (newVersion == null) {
      return { status: 'na', reason: '缺少版本号，无法逐行预览' };
    }
  } else if (oldVersion == null || newVersion == null) {
    return { status: 'na', reason: '缺少版本号，无法逐行预览' };
  }
  if (looksBinaryText(oldText) || looksBinaryText(newText)) {
    return { status: 'na', reason: '二进制文件，无法逐行预览' };
  }
  if (input.oldTruncated || input.newTruncated) {
    return { status: 'na', reason: '内容被截断，无法逐行预览' };
  }
  if (oldText.length + newText.length > DIFF_MAX_CHARS) {
    return { status: 'na', reason: '文件较大（超过 3000 行或字符上限），无法逐行预览' };
  }
  const oldLines = splitDiffLines(oldText);
  const newLines = splitDiffLines(newText);
  if (oldLines.length > DIFF_MAX_LINES || newLines.length > DIFF_MAX_LINES) {
    return { status: 'na', reason: '文件较大（超过 3000 行或字符上限），无法逐行预览' };
  }
  const raw = computeRawRows(oldLines, newLines);
  if (!raw) {
    return { status: 'na', reason: '改动范围太大，无法逐行预览' };
  }
  return {
    status: 'ok',
    rows: renderDiffDisplay(raw.rows),
    added: raw.added,
    removed: raw.removed,
    same: raw.same,
    identical: raw.added === 0 && raw.removed === 0,
    empty: oldLines.length === 0 && newLines.length === 0
  };
}

export function formatDiffVersionPair(oldVersion: number | null | undefined, newVersion: number | null | undefined): string {
  const hasOld = typeof oldVersion === 'number' && oldVersion > 0;
  const hasNew = typeof newVersion === 'number' && newVersion > 0;
  if (hasOld && hasNew) {
    return `第 ${oldVersion} 版 → 第 ${newVersion} 版`;
  }
  if (hasNew) {
    return `新建 · 第 ${newVersion} 版`;
  }
  return '版本未知';
}

export function formatDiffCounts(added: number, removed: number): string {
  return `+${added} −${removed}`;
}

export function formatDiffSummary(
  oldVersion: number | null | undefined,
  newVersion: number | null | undefined,
  added: number | null | undefined,
  removed: number | null | undefined
): string {
  const pair = formatDiffVersionPair(oldVersion, newVersion);
  if (typeof added === 'number' && typeof removed === 'number') {
    return `${pair} · ${formatDiffCounts(added, removed)}`;
  }
  return `${pair} · 无法逐行预览`;
}
