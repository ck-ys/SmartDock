import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

/**
 * 图表取色跟随主题的守卫（平台转向 Q4 回修，2026-12-14）。
 *
 * 现象：`readChartTokens` 读的是根节点上的 `--app-chart-* / --app-*`，但 `useChartTokens`
 * 的 computed 只显式依赖 dark / skin；切色板（html[data-palette] 变化）后已挂载的图表不重算。
 * 这里读源码钉住依赖清单——删掉 `void settings.palette` 就失败。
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
});
