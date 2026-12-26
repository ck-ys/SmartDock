import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createPinia, setActivePinia } from 'pinia';
import { useSettingsStore } from '@/store/modules/settings';
import { useChartTokens } from './chart-theme';

/**
 * 图表取色跟随主题的守卫（平台转向 Q4 回修，2026-12-14；5 套工作台主题补全，2026-12-26）。
 *
 * 现象：`readChartTokens` 读的是根节点上的 `--app-chart-* / --app-*`，但 `useChartTokens`
 * 的 computed 只显式依赖 dark / skin / palette；切色板（html[data-palette] 变化）后已挂载的图表不重算。
 * 5 套工作台主题里 `orig-light → orig-dark` 只写 `html[data-ws-theme]` 并让 `html.dark` 在 /agent 内跟着变，
 * 不改 `settings.dark`（它是全局明暗偏好）；不显式依赖 `workbenchTheme` 的话，会话里切主题后 ECharts 还停在上一个颜色的画布上。
 * 这里读源码钉住依赖清单（删掉对应 `void settings.*` 就失败），并用真实 Pinia store 验证重算行为。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const src = fs.readFileSync(path.join(HERE, 'chart-theme.ts'), 'utf8');

describe('图表取色 computed 的依赖', () => {
  it('useChartTokens 显式依赖色板——切 data-palette 后图表重算颜色', () => {
    const start = src.indexOf('export function useChartTokens');
    const end = src.indexOf('\n}', start);
    expect(start).toBeGreaterThan(-1);
    expect(end).toBeGreaterThan(start);
    expect(src.slice(start, end)).toContain('void settings.palette;');
  });

  it('useChartTokens 显式依赖工作台主题——切 data-ws-theme（不改 dark/skin/palette）后图表重算颜色', () => {
    const start = src.indexOf('export function useChartTokens');
    const end = src.indexOf('\n}', start);
    expect(start).toBeGreaterThan(-1);
    expect(end).toBeGreaterThan(start);
    expect(src.slice(start, end)).toContain('void settings.workbenchTheme;');
  });
});

describe('useChartTokens 只改 workbenchTheme 时重算并返回新主题令牌', () => {
  let cssVars: Record<string, string> = {};

  beforeEach(() => {
    setActivePinia(createPinia());
    cssVars = {
      '--app-faint': '#8494a6',
      '--app-rule': '#dce3ec',
      '--app-chart-1': '#2f6feb'
    };
    // node 环境没有 DOM：只提供 readChartTokens 用到的最小接口（document.documentElement + getComputedStyle）
    vi.stubGlobal('document', { documentElement: {} });
    vi.stubGlobal('getComputedStyle', () => ({
      getPropertyValue: (name: string) => cssVars[name] ?? ''
    }));
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('只改 workbenchTheme（dark / skin / palette 不动）→ computed 重新读根节点令牌', () => {
    const settings = useSettingsStore();
    const ct = useChartTokens();
    // 第一帧：浅色原版令牌
    expect(ct.value.faint).toBe('#8494a6');
    expect(ct.value.rule).toBe('#dce3ec');
    expect(ct.value.accent).toBe('#2f6feb');

    // 模拟 A 席在 /agent 内切到 orig-dark：只改 workbenchTheme，并把根节点 CSS 变量换成深色值
    cssVars = {
      '--app-faint': '#8a8a8f',
      '--app-rule': '#262628',
      '--app-chart-1': '#f4f4f5'
    };
    settings.workbenchTheme = 'orig-dark';
    // 不变量：全局明暗 / 皮肤 / 色板都没动（切工作台主题不该写回它们）
    expect(settings.dark).toBe(false);
    expect(settings.skin).toBe('t1');
    expect(settings.palette).toBe('zcode');

    expect(ct.value.faint).toBe('#8a8a8f');
    expect(ct.value.rule).toBe('#262628');
    expect(ct.value.accent).toBe('#f4f4f5');
  });
});
