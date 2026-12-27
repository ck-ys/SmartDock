import { describe, expect, it } from 'vitest';
import {
  PASTE_TEXT_MAX_COUNT,
  PASTE_TEXT_THRESHOLD,
  buildPastedTextMeta,
  countPasteTextLines,
  isLongPasteText,
  pastedTextChipLabel,
  pastedTextFileName
} from './pasteText';

/** Q10-12 长文本粘贴转附件：阈值 / 行数 / 文件名与展示标签纯函数 */
describe('pasteText · 长文本粘贴纯函数（Q10-12）', () => {
  it('阈值 5120 个 UTF-16 code units：5119 不转，5120 转；单行超长 JSON 也转', () => {
    expect(PASTE_TEXT_THRESHOLD).toBe(5120);
    expect(isLongPasteText('a'.repeat(5119), false)).toBe(false);
    expect(isLongPasteText('a'.repeat(5120), false)).toBe(true);
    expect(isLongPasteText('{"k":"' + 'x'.repeat(5200) + '"}', false)).toBe(true);
    // 小段多行只要低于阈值保持默认粘贴
    expect(isLongPasteText('第一行\n第二行\n第三行', false)).toBe(false);
  });

  it('附件上限 8（与 ATTACH_MAX_COUNT 同源口径）', () => {
    expect(PASTE_TEXT_MAX_COUNT).toBe(8);
  });

  it('剪贴板同时带文件时文件优先：不把文本判成长粘贴附件', () => {
    expect(isLongPasteText('a'.repeat(9000), true)).toBe(false);
    expect(isLongPasteText('', false)).toBe(false);
  });

  it('行数按 \\n / \\r\\n / \\r 兼容计算，空文本 0 行', () => {
    expect(countPasteTextLines('')).toBe(0);
    expect(countPasteTextLines('single')).toBe(1);
    expect(countPasteTextLines('a\nb\nc')).toBe(3);
    expect(countPasteTextLines('a\r\nb\r\nc')).toBe(3);
    expect(countPasteTextLines('a\rb\rc')).toBe(3);
    expect(countPasteTextLines('a\r\nb\rc\nd')).toBe(4);
  });

  it('生成机器可读 .txt 文件名（不暴露正文），chip 标签为「粘贴文本 · N 行」', () => {
    const name = pastedTextFileName(128, new Date(2026, 5, 27, 15, 30, 12));
    expect(name).toBe('pasted-text-128l-20260627-153012.txt');
    expect(pastedTextChipLabel(name)).toBe('粘贴文本 · 128 行');
    expect(pastedTextChipLabel('pasted-text-7l-20260101-000000.txt')).toBe('粘贴文本 · 7 行');
    expect(pastedTextChipLabel('report.txt')).toBe('');
    expect(pastedTextChipLabel('notes.md')).toBe('');
  });

  it('buildPastedTextMeta 输出文件名 / 行数 / UTF-8 字节数（中文 3 字节）', () => {
    const now = new Date(2026, 5, 27, 15, 30, 12);
    const meta = buildPastedTextMeta('第一行\n第二行', now);
    expect(meta.name).toBe('pasted-text-2l-20260627-153012.txt');
    expect(meta.lineCount).toBe(2);
    expect(meta.charCount).toBe(7);
    expect(meta.bytes).toBe(new TextEncoder().encode('第一行\n第二行').length);
    expect(meta.bytes).toBe(19);
  });
});
