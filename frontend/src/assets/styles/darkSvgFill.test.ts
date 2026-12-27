import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { ruleBlock } from '../../views/smartdock/agent/paletteTestHelpers';

/**
 * 深色线性图标防填实心（2026-12-25 设计板顺手必修 1）：
 * index.scss 的 `html.dark svg:not(.svg-icon)` 会把 IconSpan 的 Lucide 描边图标也 fill 成文字色，
 * 91 个图标在深色下变实心灰块。守卫钉住两件事：
 * 1) 深色兜底规则排除了带显式 fill 属性的 svg（ic() 的图标带 fill="none"）；
 * 2) ic() 输出的 svg 确实带 fill="none" + stroke="currentColor"。
 *
 * 2026-12-26 五套主题补全：深色只由原版深色主题启用（运行期 html.dark 只在 `/agent` 的 orig-dark 挂，
 * 方案一二三在 A 席路由同步里保持 html.dark=false），这里补检 orig-dark 属性块也满足「深色卡底不比外框/画布更黑」。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.resolve(HERE, '../../..');
const read = (rel: string) => fs.readFileSync(path.join(SRC, rel), 'utf8');

function lumOf(hex: string): number {
  const c = [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16) / 255).map((v) => (v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4));
  return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2];
}

function hexIn(css: string, name: string): string {
  const m = css.match(new RegExp(`(?:^|\\s)${name}\\s*:\\s*(#[0-9a-fA-F]{6})\\s*;`));
  if (!m) throw new Error(`深色主题块里找不到六位 hex 的 ${name}`);
  return m[1];
}

describe('深色模式线性图标不被填成实心块', () => {
  it('index.scss 深色 svg 兜底只作用于没有显式 fill 的 svg', () => {
    const css = read('src/assets/styles/index.scss');
    expect(css).toContain('html.dark svg:not(.svg-icon):not([fill])');
    expect(css).not.toMatch(/html\.dark\s+svg:not\(\.svg-icon\)\s*\{/);
  });

  it('IconSpan / ic() 生成的图标带 fill="none" 与描边色', () => {
    const icons = read('src/components/Assistant/icons.ts');
    const fn = icons.slice(icons.indexOf('export function ic('));
    expect(fn).toContain('fill="none"');
    expect(fn).toContain('stroke="currentColor"');
  });

  it('浅色 / 深色主题的卡底不落在画布以下（深色卡片不比外框更黑）', () => {
    const palettes = read('src/assets/styles/theme-palettes.scss');
    // 原版深色基块与 orig-dark 属性块两处等价：surface >= frame（原版卡与外框同值 #2b2b2b，不比外框更黑）
    // 且 surface > ground（卡片高于画布 #161616）。
    for (const head of ["html[data-palette='zcode'].dark {", "html[data-palette='zcode'][data-ws-theme='orig-dark'] {"]) {
      const dark = ruleBlock(palettes, head);
      const surface = lumOf(hexIn(dark, '--app-surface'));
      const frame = lumOf(hexIn(dark, '--app-frame'));
      const ground = lumOf(hexIn(dark, '--app-ground'));
      expect(surface, `${head}：卡片底比外框更黑`).toBeGreaterThanOrEqual(frame);
      expect(surface, `${head}：卡片底比画布更黑`).toBeGreaterThan(ground);
      expect(frame, `${head}：外框比画布更黑`).toBeGreaterThan(ground);
    }
  });

  it('方案一二三固定浅色（属性块 color-scheme: light），不会误吃 html.dark 的深色图标兜底', () => {
    const palettes = read('src/assets/styles/theme-palettes.scss');
    for (const theme of ['orig-light', 'scheme-1', 'scheme-2', 'scheme-3']) {
      const head = `html[data-palette='zcode'][data-ws-theme='${theme}'] {`;
      expect(ruleBlock(palettes, head)).toMatch(/color-scheme:\s*light;/);
    }
    expect(ruleBlock(palettes, "html[data-palette='zcode'][data-ws-theme='orig-dark'] {")).toMatch(/color-scheme:\s*dark;/);
  });
});
