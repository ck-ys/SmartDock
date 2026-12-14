import { describe, expect, it } from 'vitest';
import { PRESET_OPTIONS, presetIsDark, presetOf, presetToPalette } from './appearancePresets';

/**
 * 色板三预设 ↔（色板, 明暗）的映射（平台转向 Q4，2026-12-14 修订后从旧后台外观抽屉搬进智能体设置页）。
 * 预设 = 色板 × 明暗 的组合：点一张卡同时定两样；v1 只开三个，冷灰暗令牌齐全但不上预设。
 */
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

  it('暖纸两档的缩略图色值与样式表令牌对得上（抄自 theme-palettes.scss）', () => {
    const byValue = Object.fromEntries(PRESET_OPTIONS.map((p) => [p.value, p.preview]));
    expect(byValue['warm-light']).toEqual({ shell: '#faf9f5', bg: '#f5f4ed', accent: '#b5552f' });
    expect(byValue['warm-dark']).toEqual({ shell: '#1c1c1a', bg: '#141413', accent: '#d97757' });
    // 冷灰亮 = 升级前那一套：深蓝侧栏 + 近白画布 + 蓝主色（theme-framed.scss :root）
    expect(byValue['cool-light']).toEqual({ shell: '#1e2a38', bg: '#fafafa', accent: '#2f6feb' });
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
