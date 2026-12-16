import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { THEME_MODE_OPTIONS, themeModeOptionOf } from './appearancePresets';

/**
 * 2026-12-15 ZCode 配色 Q3-1：外观主题三选一（跟随系统 / 浅色 / 深色），默认浅色；
 * 三张暖纸/冷灰预设卡与「跟随单位默认」行已移除，工作台固定 ZCode 色板。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const FRONTEND_SRC = path.join(HERE, '..', '..', '..');
const read = (rel: string) => fs.readFileSync(path.join(FRONTEND_SRC, rel), 'utf8');

function selectorBlock(src: string, selector: string): string {
  const at = src.indexOf(selector);
  if (at < 0) throw new Error(`找不到选择器 ${selector}`);
  const open = src.indexOf('{', at);
  let depth = 0;
  for (let i = open; i < src.length; i++) {
    if (src[i] === '{') depth += 1;
    else if (src[i] === '}') {
      depth -= 1;
      if (depth === 0) return src.slice(open + 1, i);
    }
  }
  throw new Error(`选择器 ${selector} 的花括号没有闭合`);
}
function token(block: string, name: string): string {
  const m = new RegExp(`(?:^|\\n)\\s*${name}\\s*:\\s*(#[0-9a-fA-F]{6})\\s*;`).exec(block);
  if (!m) throw new Error(`缺少令牌 ${name}`);
  return m[1].toLowerCase();
}

describe('主题三选一清单', () => {
  it('顺序固定：跟随系统 / 浅色 / 深色', () => {
    expect(THEME_MODE_OPTIONS.map((o) => o.value)).toEqual(['system', 'light', 'dark']);
    expect(THEME_MODE_OPTIONS.map((o) => o.label)).toEqual(['跟随系统', '浅色', '深色']);
  });

  it('每个选项都有三槽缩略图色值', () => {
    for (const o of THEME_MODE_OPTIONS) {
      expect(o.preview.shell).toMatch(/^#[0-9a-f]{6}$/i);
      expect(o.preview.bg).toMatch(/^#[0-9a-f]{6}$/i);
      expect(o.preview.card).toMatch(/^#[0-9a-f]{6}$/i);
    }
  });

  it('缩略图色值与 ZCode 亮 / 暗令牌对账', () => {
    const palettes = read('assets/styles/theme-palettes.scss');
    const light = selectorBlock(palettes, "\nhtml[data-palette='zcode'] {");
    const dark = selectorBlock(palettes, "\nhtml[data-palette='zcode'].dark {");
    const lightExpected = {
      shell: token(light, '--app-frame'),
      bg: token(light, '--app-ground'),
      card: token(light, '--color-card')
    };
    const darkExpected = {
      shell: token(dark, '--app-frame'),
      bg: token(dark, '--app-ground'),
      card: token(dark, '--color-card')
    };
    expect(themeModeOptionOf('system').preview).toEqual(lightExpected);
    expect(themeModeOptionOf('light').preview).toEqual(lightExpected);
    expect(themeModeOptionOf('dark').preview).toEqual(darkExpected);
  });

  it('themeModeOptionOf 找不到时回退浅色', () => {
    expect(themeModeOptionOf('bogus' as never).value).toBe('light');
  });
});
