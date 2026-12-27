/**
 * Q10-12 长文本粘贴转附件纯函数。
 * 口径对齐 ZCode：纯文本 >= 5120 个 UTF-16 code units 不再塞进输入框正文，改走文本附件；
 * 行数仅用于 chip 展示（兼容 \n / \r\n / \r）；剪贴板带文件时文件优先；附件上限 8。
 */
export const PASTE_TEXT_THRESHOLD = 5120;
export const PASTE_TEXT_MAX_COUNT = 8;

export function countPasteTextLines(text: string): number {
  const s = String(text ?? '');
  if (!s) return 0;
  return s.split(/\r\n|\r|\n/).length;
}

/** 是否应把这次粘贴转成长文本附件（有文件时永远 false = 文件优先） */
export function isLongPasteText(text: string, clipboardHasFiles = false): boolean {
  if (clipboardHasFiles) return false;
  return String(text ?? '').length >= PASTE_TEXT_THRESHOLD;
}

function pad2(n: number): string {
  return String(n).padStart(2, '0');
}

/** 机器可读文件名：pasted-text-<行数>l-YYYYMMDD-HHmmss.txt（不含正文） */
export function pastedTextFileName(lineCount: number, now: Date): string {
  const n = Math.max(0, Math.floor(Number.isFinite(lineCount) ? lineCount : 0));
  const d = now instanceof Date && !Number.isNaN(now.getTime()) ? now : new Date();
  const stamp =
    `${d.getFullYear()}${pad2(d.getMonth() + 1)}${pad2(d.getDate())}` +
    `-${pad2(d.getHours())}${pad2(d.getMinutes())}${pad2(d.getSeconds())}`;
  return `pasted-text-${n}l-${stamp}.txt`;
}

/** 粘贴文本附件的 chip 展示标签：粘贴文本 · N 行；普通文件名返回空串 */
export function pastedTextChipLabel(name: string): string {
  const m = /^pasted-text-(\d+)l-\d{8}-\d{6}\.txt$/i.exec(String(name || '').trim());
  if (!m) return '';
  return `粘贴文本 · ${Number(m[1])} 行`;
}

export interface PastedTextMeta {
  name: string;
  lineCount: number;
  charCount: number;
  bytes: number;
}

/** 组装粘贴文本附件元信息（bytes 按 UTF-8 计，不落正文到任何存储） */
export function buildPastedTextMeta(text: string, now: Date): PastedTextMeta {
  const raw = String(text ?? '');
  const lineCount = countPasteTextLines(raw);
  let bytes = raw.length;
  try {
    bytes = new TextEncoder().encode(raw).length;
  } catch {
    /* 极端环境无 TextEncoder：退回字符数 */
  }
  return {
    name: pastedTextFileName(lineCount, now),
    lineCount,
    charCount: raw.length,
    bytes
  };
}
