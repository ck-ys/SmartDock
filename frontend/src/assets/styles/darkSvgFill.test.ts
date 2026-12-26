import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

/**
 * 深色线性图标防填实心（2026-12-25 设计板顺手必修 1）：
 * index.scss 的 `html.dark svg:not(.svg-icon)` 会把 IconSpan 的 Lucide 描边图标也 fill 成文字色，
 * 91 个图标在深色下变实心灰块。守卫钉住两件事：
 * 1) 深色兜底规则排除了带显式 fill 属性的 svg（ic() 的图标带 fill="none"）；
 * 2) ic() 输出的 svg 确实带 fill="none" + stroke="currentColor"。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.resolve(HERE, '../../..');
const read = (rel: string) => fs.readFileSync(path.join(SRC, rel), 'utf8');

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
    const dark = palettes.slice(palettes.indexOf("html[data-palette='zcode'].dark {"));
    const hex = (name: string) => dark.match(new RegExp(`${name}\\s*:\\s*(#[0-9a-fA-F]{6})`))?.[1] ?? '';
    const lum = (h: string) => {
      const c = [1, 3, 5].map((i) => parseInt(h.slice(i, i + 2), 16) / 255).map((v) => (v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4));
      return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2];
    };
    expect(lum(hex('--app-surface'))).toBeGreaterThan(lum(hex('--app-frame')));
    expect(lum(hex('--app-surface'))).toBeGreaterThan(lum(hex('--app-ground')));
  });
});
