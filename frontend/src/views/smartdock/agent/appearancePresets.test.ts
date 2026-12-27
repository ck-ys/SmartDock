import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { WORKBENCH_THEME_OPTIONS, workbenchThemeOptionOf } from './appearancePresets';
import { DEFAULT_WORKBENCH_THEME, WORKBENCH_THEME_VALUES } from '@/utils/theme';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const PALETTE_SCSS = fs.readFileSync(path.join(HERE, '../../../assets/styles/theme-palettes.scss'), 'utf8');

/** 取某个主题属性块里的令牌值（只读源码，防止预览色与主题令牌各改各的） */
function themeToken(theme: string, name: string): string {
  const start = PALETTE_SCSS.indexOf(`html[data-palette='zcode'][data-ws-theme='${theme}']`);
  expect(start, `theme-palettes.scss 里找不到 ${theme} 属性块`).toBeGreaterThan(-1);
  const block = PALETTE_SCSS.slice(start, PALETTE_SCSS.indexOf('\n}', start));
  const m = block.match(new RegExp(`${name.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}\\s*:\\s*([^;]+);`));
  expect(m, `${theme} 块里找不到 ${name}`).not.toBeNull();
  return m![1].trim();
}

/**
 * 2026-12-26 智能体工作台 5 套主题（超级计划 C3）：设置 → 外观的选项数据。
 * 顺序、显示名、预览色按契约固定；旧明暗三选一（跟随系统 / 浅色 / 深色）已移除。
 */
describe('工作台 5 套主题选项清单', () => {
  it('顺序固定：经典浅 / 经典深 / 清爽灰蓝 / 纸墨暖白 / 冷白极简，与主题枚举一一对应', () => {
    expect(WORKBENCH_THEME_OPTIONS.map((o) => o.value)).toEqual([
      'orig-light',
      'orig-dark',
      'scheme-1',
      'scheme-2',
      'scheme-3'
    ]);
    expect(WORKBENCH_THEME_OPTIONS.map((o) => o.value)).toEqual([...WORKBENCH_THEME_VALUES]);
    expect(WORKBENCH_THEME_OPTIONS[0].value).toBe(DEFAULT_WORKBENCH_THEME);
  });

  it('显示名用产品化主题名，不出现内部方案编号', () => {
    expect(WORKBENCH_THEME_OPTIONS.map((o) => o.label)).toEqual([
      '经典浅色',
      '经典深色',
      '清爽灰蓝',
      '纸墨暖白',
      '冷白极简'
    ]);
    for (const o of WORKBENCH_THEME_OPTIONS) {
      expect(o.label, `${o.value} 显示名`).not.toMatch(/原版|方案[一二三123]/);
      expect(o.desc, `${o.value} 说明`).not.toMatch(/原版|方案[一二三123]|改版前/);
    }
  });

  it('每项都有说明文案与三槽预览色', () => {
    for (const o of WORKBENCH_THEME_OPTIONS) {
      expect(o.desc.length, o.value).toBeGreaterThan(0);
      for (const slot of ['shell', 'bg', 'card'] as const) {
        expect(o.preview[slot], `${o.value}.${slot}`).toMatch(/^#[0-9a-f]{6}$/i);
      }
    }
  });

  it('预览色与超级计划 C3 约定一致', () => {
    const previewOf = (v: string) => workbenchThemeOptionOf(v as never).preview;
    expect(previewOf('orig-light')).toEqual({ shell: '#ececee', bg: '#f8f8f8', card: '#ffffff' });
    expect(previewOf('orig-dark')).toEqual({ shell: '#2b2b2b', bg: '#161616', card: '#2b2b2b' });
    expect(previewOf('scheme-1')).toEqual({ shell: '#edf0f6', bg: '#f3f5f9', card: '#ffffff' });
    expect(previewOf('scheme-2')).toEqual({ shell: '#efebe4', bg: '#f6f4ef', card: '#ffffff' });
    expect(previewOf('scheme-3')).toEqual({ shell: '#fbfbfb', bg: '#ffffff', card: '#ffffff' });
  });

  it('预览色与 theme-palettes.scss 的 frame / ground / surface 逐主题对账', () => {
    for (const o of WORKBENCH_THEME_OPTIONS) {
      expect(o.preview.shell, `${o.value}.shell`).toBe(themeToken(o.value, '--app-frame'));
      expect(o.preview.bg, `${o.value}.bg`).toBe(themeToken(o.value, '--app-ground'));
      expect(o.preview.card, `${o.value}.card`).toBe(themeToken(o.value, '--app-surface'));
    }
  });

  it('workbenchThemeOptionOf：按值取回，找不到回退第一项（orig-light）', () => {
    for (const o of WORKBENCH_THEME_OPTIONS) {
      expect(workbenchThemeOptionOf(o.value)).toBe(o);
    }
    expect(workbenchThemeOptionOf('bogus' as never)).toBe(WORKBENCH_THEME_OPTIONS[0]);
    expect(workbenchThemeOptionOf(undefined as never).value).toBe('orig-light');
  });
});
