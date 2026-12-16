import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

/**
 * 品牌标在深色下必须反白（2026-12-14 Q5 读图实测抓到，3 倍放大左上角）
 *
 * BrandMark 的主形写的是 `fill="var(--brand-ink, #111827)"`，注释承诺「深底用 --brand-ink:#F8FAFC 反白」，
 * 但全仓没有任何地方定义这个变量——于是暗色下石墨 #111827 压在近黑的画布上，只剩右上角那粒珊瑚点看得见。
 * 这里从样式表里读出「品牌墨色 × 画布底色」直接算对比度，钉住两套暗色都过了 4.5:1。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => fs.readFileSync(path.join(HERE, rel), 'utf8');

/** 取某个选择器块（从选择器起到列首的 `}` 止）里某个变量的色值 */
function colorOf(block: string, name: string): string {
  const m = block.match(new RegExp(`${name}:\\s*(#[0-9a-fA-F]{3,8})`));
  if (!m) throw new Error(`这个块里没有 ${name}`);
  return m[1];
}

function blockOf(source: string, selector: string): string {
  const at = source.indexOf(selector);
  if (at < 0) throw new Error(`样式表里找不到选择器 ${selector}`);
  const end = source.indexOf('\n}', at);
  return source.slice(at, end < 0 ? undefined : end);
}

/** WCAG 2.x 对比度 */
function contrast(a: string, b: string): number {
  const lum = (hex: string) => {
    const h = hex.replace('#', '');
    const full = h.length === 3 ? h.split('').map((c) => c + c).join('') : h;
    const [r, g, bl] = [0, 2, 4].map((i) => {
      const c = parseInt(full.slice(i, i + 2), 16) / 255;
      return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
    });
    return 0.2126 * r + 0.7152 * g + 0.0722 * bl;
  };
  const [hi, lo] = [lum(a), lum(b)].sort((x, y) => y - x);
  return (hi + 0.05) / (lo + 0.05);
}

describe('品牌标深色反白', () => {
  it('BrandMark 的主形确实走 --brand-ink（它变了才有效）', () => {
    const source = read('../../components/BrandMark.vue');
    expect(source.match(/fill="var\(--brand-ink, #111827\)"/g)?.length).toBe(2);
  });

  it('冷灰暗：html.dark 定义了 --brand-ink，且与画布底色对比度 ≥ 4.5', () => {
    const dark = blockOf(read('./theme-framed.scss'), 'html.dark {');
    const ink = colorOf(dark, '--brand-ink');
    const frame = colorOf(dark, '--app-frame');
    expect(contrast(ink, frame)).toBeGreaterThanOrEqual(4.5);
  });

  it("ZCode 暗：html[data-palette='zcode'].dark 覆盖了 --brand-ink，且与画布底色对比度 ≥ 4.5", () => {
    const zcodeDark = blockOf(read('./theme-palettes.scss'), "html[data-palette='zcode'].dark {");
    const ink = colorOf(zcodeDark, '--brand-ink');
    const frame = colorOf(zcodeDark, '--app-frame');
    expect(contrast(ink, frame)).toBeGreaterThanOrEqual(4.5);
  });

  it('对比度函数自己是准的：石墨压深底就是看不见（1.1 左右），这才说明上面两条不是空转', () => {
    expect(contrast('#111827', '#0a0a0a')).toBeLessThan(1.5);
    expect(contrast('#ffffff', '#000000')).toBeCloseTo(21, 0);
  });
});
