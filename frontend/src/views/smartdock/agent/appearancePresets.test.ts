import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { PRESET_OPTIONS, presetIsDark, presetOf, presetToPalette } from './appearancePresets';

/**
 * 色板三预设 ↔（色板, 明暗）的映射（平台转向 Q4，2026-12-14 修订后从旧后台外观抽屉搬进智能体设置页）。
 * 预设 = 色板 × 明暗 的组合：点一张卡同时定两样；v1 只开三个，冷灰暗令牌齐全但不上预设。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const FRONTEND_SRC = path.join(HERE, '..', '..', '..');
const read = (rel: string) => fs.readFileSync(path.join(FRONTEND_SRC, rel), 'utf8');

/** 取一个 scss 选择器块的正文；块内再有花括号（@media 等）也能配对到正确的闭合位置 */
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

/** 取块内一个十六进制令牌值 */
function token(block: string, name: string): string {
  const m = new RegExp(`(?:^|\\n)\\s*${name}\\s*:\\s*(#[0-9a-fA-F]{6})\\s*;`).exec(block);
  if (!m) throw new Error(`缺少令牌 ${name}`);
  return m[1].toLowerCase();
}

describe('三预设清单', () => {
  it('v1 只开三个，顺序固定：暖纸亮 / 暖纸暗 / 冷灰亮', () => {
    expect(PRESET_OPTIONS.map((p) => p.value)).toEqual(['warm-light', 'warm-dark', 'cool-light']);
    expect(PRESET_OPTIONS.map((p) => p.label)).toEqual(['暖纸亮', '暖纸暗', '冷灰亮']);
  });

  it('每张卡的缩略图三个色槽（侧栏 / 画布 / 强调色）都有值——缺一个就画成透明块', () => {
    for (const p of PRESET_OPTIONS) {
      expect(p.preview.shell).toMatch(/^#[0-9a-f]{6}$/i);
      expect(p.preview.bg).toMatch(/^#[0-9a-f]{6}$/i);
      expect(p.preview.accent).toMatch(/^#[0-9a-f]{6}$/i);
    }
  });

  it('三张卡的缩略图色值与样式表令牌逐个对账（不是手抄一份自己跟自己比）', () => {
    const palettes = read('assets/styles/theme-palettes.scss');
    const framed = read('assets/styles/theme-framed.scss');
    const warmLight = selectorBlock(palettes, "\nhtml[data-palette='warm'] {");
    const warmDark = selectorBlock(palettes, "\nhtml[data-palette='warm'].dark {");
    const coolLight = selectorBlock(framed, '\n:root {');
    const expected = {
      'warm-light': { shell: token(warmLight, '--app-shell'), bg: token(warmLight, '--app-frame'), accent: token(warmLight, '--app-primary') },
      'warm-dark': { shell: token(warmDark, '--app-shell'), bg: token(warmDark, '--app-frame'), accent: token(warmDark, '--app-primary') },
      // 冷灰亮 = 升级前那一套：深蓝侧栏 + 近白画布 + 蓝主色（theme-framed.scss :root）
      'cool-light': { shell: token(coolLight, '--app-shell'), bg: token(coolLight, '--app-frame'), accent: token(coolLight, '--app-primary') }
    };
    const byValue = Object.fromEntries(PRESET_OPTIONS.map((p) => [p.value, p.preview]));
    expect(byValue).toEqual(expected);
  });
});

describe('当前命中哪个预设', () => {
  it('色板 × 明暗 → 预设', () => {
    expect(presetOf('warm', false)).toBe('warm-light');
    expect(presetOf('warm', true)).toBe('warm-dark');
    expect(presetOf('cool', false)).toBe('cool-light');
  });

  it('冷灰暗不在三预设里：不标「当前」，也不报错', () => {
    expect(presetOf('cool', true)).toBe('');
  });
});

describe('点预设 = 同时定色板与明暗', () => {
  it('暖纸两档的色板都是 warm，冷灰亮是 cool', () => {
    expect(presetToPalette('warm-light')).toBe('warm');
    expect(presetToPalette('warm-dark')).toBe('warm');
    expect(presetToPalette('cool-light')).toBe('cool');
  });

  it('只有暖纸暗是深色', () => {
    expect(PRESET_OPTIONS.map((p) => presetIsDark(p.value))).toEqual([false, true, false]);
  });

  it('来回一致：点哪张卡，哪张卡就亮', () => {
    for (const p of PRESET_OPTIONS) {
      expect(presetOf(presetToPalette(p.value), presetIsDark(p.value))).toBe(p.value);
    }
  });
});
