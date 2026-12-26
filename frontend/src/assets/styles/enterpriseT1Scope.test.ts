import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

/**
 * 企业蓝灰秩序只作用于企业后台 T1 浅色（2026-12-26 拍板 + 配色调研 A）：
 * 暗色、T7 皮肤、工作台 ZCode 色板必须保持原值。这里钉住三件容易漏的事——
 * ① 裸 :root 的令牌不许被改成 T1 专用值；② 只在 T1 定义的令牌，消费处必须带兜底；
 * ③ 没人消费的令牌不进仓库。
 */
const read = (rel: string) => readFileSync(resolve(__dirname, rel), 'utf8').replace(/\r\n/g, '\n');
const framed = read('./theme-framed.scss');
const T1_SCOPE = /^(?::root:not\(\.dark\)|:where\(html:not\(\.dark\)\)):not\(\[data-skin='t7'\]\):not\(\[data-palette='zcode'\]\)/;

/** 去掉注释后，offset 所在的顶层块的选择器 */
const topLevelSelectorAt = (text: string, offset: number): string => {
  let depth = 0;
  let lastTopClose = -1;
  let openPos = -1;
  for (let i = 0; i < offset; i++) {
    const ch = text[i];
    if (ch === '{') {
      if (depth === 0) openPos = i;
      depth += 1;
    } else if (ch === '}') {
      depth -= 1;
      if (depth === 0) lastTopClose = i;
    }
  }
  return text.slice(lastTopClose + 1, openPos).trim();
};

const stripped = framed.replace(/\/\*[\s\S]*?\*\//g, '');
const definitionSelectors = (token: string): string[] =>
  [...stripped.matchAll(new RegExp(`^[ \\t]*${token}\\s*:`, 'gm'))].map((m) => topLevelSelectorAt(stripped, m.index ?? 0));

describe('企业蓝灰令牌的作用域（只动 T1 浅色）', () => {
  it('侧栏选中短条：裸 :root 仍跟随主色，企业蓝 #4c92ff 只出现在 T1 限定块里', () => {
    // 裸 :root 是所有主题的底：写死一个 T1 专用蓝会被 T7 皮肤直接继承（它只换 --app-accent，不覆盖这个令牌）
    expect(stripped).toMatch(/^:root\s*\{[^}]*--app-side-active-bar:\s*var\(--app-accent\);/m);
    const enterpriseBlue = [...stripped.matchAll(/--app-side-active-bar:\s*#4c92ff;/g)].map((m) => topLevelSelectorAt(stripped, m.index ?? 0));
    expect(enterpriseBlue.length).toBeGreaterThanOrEqual(1);
    for (const s of enterpriseBlue) expect(T1_SCOPE.test(s), `#4c92ff 定义在 ${s.slice(0, 60)}`).toBe(true);
  });

  it('--app-success-text / --app-danger-text 只在 T1 块里定义（别的主题没有这两个令牌）', () => {
    for (const token of ['--app-success-text', '--app-danger-text']) {
      const selectors = definitionSelectors(token);
      expect(selectors.length, token).toBeGreaterThanOrEqual(1);
      for (const s of selectors) expect(T1_SCOPE.test(s), `${token} 定义在 ${s.slice(0, 60)}`).toBe(true);
    }
  });

  it('三个样板页消费 T1 专属的状态文字色时带 EP 语义色兜底（暗色 / T7 / 工作台色板下不至于退成正文色）', () => {
    for (const page of ['../../views/monitor/operlog/index.vue', '../../views/smartdock/ai-usage/index.vue', '../../views/system/user/index.vue']) {
      const src = read(page);
      expect(src, page).toContain('color: var(--app-success-text, var(--el-color-success));');
      expect(src, page).not.toMatch(/var\(--app-(success|danger)-text\);/);
    }
    expect(read('../../views/monitor/operlog/index.vue')).toContain('color: var(--app-danger-text, var(--el-color-danger));');
    expect(read('../../views/smartdock/ai-usage/index.vue')).toContain('color: var(--app-danger-text, var(--el-color-danger));');
  });

  it('图表令牌只留 c1/c2/c3：没人消费的 chart-4/5/6 不进仓库', () => {
    expect(framed).not.toMatch(/--app-chart-[4-9]\s*:/);
  });
});

describe('侧栏：父级「不铺选中背景」只在展开态生效', () => {
  it('收起态（.el-menu--collapse）下当前分组的实心选中块不被盖掉', () => {
    const scss = read('./sidebar.scss');
    expect(scss).toMatch(
      /#app \.sidebar-container \.el-menu:not\(\.el-menu--collapse\) \.el-sub-menu\.is-active > \.el-sub-menu__title,\n#app \.sidebar-container \.el-menu:not\(\.el-menu--collapse\) \.el-sub-menu\.is-active > \.el-sub-menu__title:hover \{/
    );
    expect(scss).not.toMatch(/\.el-menu \.el-sub-menu\.is-active > \.el-sub-menu__title/);
  });
});
