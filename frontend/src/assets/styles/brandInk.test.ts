import { describe, expect, it } from 'vitest';
import { createHash } from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

/**
 * 品牌三色与品牌资产钉死（2026-12-20 Logo 重做，拍板页 v3 回执 Q1-1 / Q2-1 / Q3-1 / Q4-1）
 *
 * 沿革：2026-12-14 Q5 读图实测抓到「暗色下石墨压近黑画布，只剩一粒珊瑚点」——当时 BrandMark 写了
 * `var(--brand-ink, …)` 但全仓没人定义这个变量，那次补了两套暗色的 --brand-ink。
 * 这次 Logo 重做换成「泊位 D」，品牌三色定为 墨黑 #111418 / 信号橙 #F25A1E / 奶油白 #F7F3E8。
 * 这里直接读组件源码和样式表算对比度，钉住四件事：
 *   1. 组件走品牌变量，兜底色就是品牌三色（变量没人定义时也画不错）
 *   2. 两套暗色：主形与画布 ≥ 4.5:1，橙点与画布 ≥ 3:1
 *   3. 图形是拍板页定稿的泊位 D（64 网格），全尺寸一套画法
 *   4. 文档矢量标 / 字标 / 网站图标三份资产在仓里，几何与定稿一致
 *   5. README 正式图的标位徽章引用的是上面那份文档矢量标（介绍页跟着一起换）
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => fs.readFileSync(path.join(HERE, rel), 'utf8');

/** 品牌三色 */
const INK = '#111418';
const SIGNAL = '#F25A1E';
const PAPER = '#F7F3E8';
/** 泊位 D 的两段轮廓（64 网格）与港池圆、橙点 */
const D_OUT = 'M10 8H26C40 8 49 18 49 32C49 46 40 56 26 56H10Z';
const D_IN = 'M21 19H26C34 19 39 24.5 39 32C39 39.5 34 45 26 45H21Z';
/** 网站图标（泊位 D 圆角方，标占 75%）的内容指纹 */
const FAVICON_SHA256 = '1b35bea9c933338f43d200c822a8334364fade58890fab022af1bea6da7747c4';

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

/** 解析 ICO 文件头，返回每一档的边长 */
function icoSizes(buf: Buffer): number[] {
  if (buf.readUInt16LE(2) !== 1) throw new Error('不是图标文件（ICO 类型字段应为 1）');
  const count = buf.readUInt16LE(4);
  return Array.from({ length: count }, (_, i) => 6 + i * 16).map((at) => buf.readUInt8(at) || 256);
}

/** 两套暗色主题：(样式表, 选择器)。画布底色取各自的 --app-frame */
const DARKS = [
  ['./theme-framed.scss', 'html.dark {'],
  ['./theme-palettes.scss', "html[data-palette='zcode'].dark {"],
] as const;

describe('品牌标「泊位 D」的用色', () => {
  it('主形兜底是品牌墨黑、橙点兜底是信号橙，旧配色不残留', () => {
    const source = read('../../components/BrandMark.vue');
    expect(source.match(/fill="var\(--brand-ink, #111418\)"/g)?.length).toBe(1);
    expect(source.match(/fill="var\(--brand-signal, #F25A1E\)"/g)?.length).toBe(1);
    for (const old of ['#111827', '#FF5A3C', '#F8FAFC', 'C15.4 3 21 7 21 12']) expect(source).not.toContain(old);
  });

  it('图形是拍板页定稿的泊位 D（64 网格）：外轮廓 / 内孔 / 港池圆 / 橙点', () => {
    const source = read('../../components/BrandMark.vue');
    expect(source).toContain('viewBox="0 0 64 64"');
    expect(source).toContain(`d="${D_OUT}"`);
    expect(source).toContain(`d="${D_IN}"`);
    expect(source).toContain('cx="48" cy="32" r="10"');
    expect(source).toContain('cx="48" cy="32" r="5.8"');
  });

  it.each(DARKS)('%s 的 %s：--brand-ink 是奶油白，主形与画布对比度 ≥ 4.5', (file, selector) => {
    const dark = blockOf(read(file), selector);
    const ink = colorOf(dark, '--brand-ink');
    expect(ink.toLowerCase()).toBe(PAPER.toLowerCase());
    expect(contrast(ink, colorOf(dark, '--app-frame'))).toBeGreaterThanOrEqual(4.5);
  });

  it('橙点在两套暗色画布上都看得清（≥ 3:1）', () => {
    const signal = read('../../components/BrandMark.vue').match(/fill="var\(--brand-signal, (#[0-9A-Fa-f]{6})\)"/)?.[1];
    if (!signal) throw new Error('BrandMark 里找不到橙点的兜底色');
    for (const [file, selector] of DARKS) {
      const frame = colorOf(blockOf(read(file), selector), '--app-frame');
      expect(contrast(signal, frame), `${selector} 画布 ${frame}`).toBeGreaterThanOrEqual(3);
    }
  });

  it('对比度函数自己是准的：石墨压深底就是看不见（1.1 左右），这才说明上面几条不是空转', () => {
    expect(contrast('#111827', '#0a0a0a')).toBeLessThan(1.5);
    expect(contrast('#ffffff', '#000000')).toBeCloseTo(21, 0);
    expect(contrast(SIGNAL, INK)).toBeCloseTo(5.5, 0);
    expect(contrast(PAPER, INK)).toBeGreaterThan(10);
  });
});

describe('品牌资产文件', () => {
  const brandMark = () => read('../../../../docs/images/brand-mark.svg');
  const wordmark = () => read('../../../../docs/images/wordmark.svg');
  const favicon = () => fs.readFileSync(path.join(HERE, '../../../public/favicon.ico'));

  it('docs/images/brand-mark.svg：墨黑圆角方 + 奶油 D + 橙点，与 BrandMark 同一组轮廓', () => {
    const svg = brandMark();
    expect(svg).toContain('viewBox="0 0 64 64"');
    expect(svg).toContain('<rect width="64" height="64" rx="14.72" fill="#111418"/>');
    expect(svg).toContain(`d="${D_OUT}"`);
    expect(svg).toContain(`d="${D_IN}"`);
    expect(svg).toContain('fill="#F7F3E8"');
    expect(svg).toContain('fill="#F25A1E"');
  });

  it('docs/images/wordmark.svg：Space Grotesk 700 转曲的单条路径，不依赖字体文件', () => {
    const svg = wordmark();
    expect(svg).toContain('viewBox="34 -714 5030 728"');
    expect(svg).toContain('role="img"');
    expect(svg).toContain('aria-label="SmartDock"');
    expect(svg.match(/<path /g)?.length).toBe(1);
    expect(svg).toMatch(/<path fill="#111418" d="M/);
    expect(svg).toContain('SIL Open Font License');
  });

  it('frontend/public/favicon.ico：16 / 32 / 48 / 64 四档位图，且就是泊位 D 这一版', () => {
    const buf = favicon();
    expect(icoSizes(buf)).toEqual([16, 32, 48, 64]);
    // 位图没法像矢量那样比路径，只能比内容指纹：换图标是有意的事，换的时候把这里一起改
    expect(createHash('sha256').update(buf).digest('hex')).toBe(FAVICON_SHA256);
  });

  it('README 的正式图（formal/*.html）：标位徽章引用品牌标矢量，不再内嵌别的图标', () => {
    // 这些图导出成 PNG 放在介绍页左上角的标位；引用同一份矢量，换标时它们自动跟着变
    const dir = path.join(HERE, '../../../../docs/diagrams-src/formal');
    const posters = fs.readdirSync(dir).filter((f) => f.endsWith('.html'));
    expect(posters.length).toBeGreaterThanOrEqual(5);
    for (const file of posters) {
      const badge = fs.readFileSync(path.join(dir, file), 'utf8').match(/<div class="brand-mark">[\s\S]*?<\/div>/)?.[0];
      if (!badge) throw new Error(`${file} 里找不到标位徽章`);
      const src = badge.match(/<img src="([^"]+)"/)?.[1];
      if (!src) throw new Error(`${file} 的标位徽章不是 <img>：${badge.slice(0, 80)}`);
      expect(src, file).toBe('../../images/brand-mark.svg');
      expect(fs.existsSync(path.resolve(dir, src)), `${file} 的 ${src}`).toBe(true);
      expect(badge, file).not.toContain('M12 3 4 7.5v9L12 21l8-4.5v-9L12 3Z');
    }
    // 底色由矢量自带（墨黑圆角方）：徽章这条规则里不许再自己铺底
    const css = fs.readFileSync(path.join(dir, 'poster.css'), 'utf8');
    expect(css).toContain('.brand-mark {');
    const rule = css.slice(css.indexOf('.brand-mark {'));
    expect(rule.slice(0, rule.indexOf('}') + 1)).not.toContain('background:');
  });
});
