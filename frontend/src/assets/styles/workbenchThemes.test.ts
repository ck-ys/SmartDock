import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

/**
 * 智能体工作台 5 套主题令牌守卫（2026-12-26 五套主题补全 · B 席）：
 * 1) 5 个主题属性选择器与基块都在（基块 = 原版浅/深兜底，既有守卫仍可读）；
 * 2) 每套主题块补齐同一套令牌清单（不靠继承漏项）、无重复声明；
 * 3) 字号 / 列宽契约：--ws-home-title-size 34/34/34/30/28px、--ws-home-col-max 672/672/720/720/720px；
 * 4) 关键基础色按 df8f7d1d 原版、theme-orig.css、当前纸墨、theme-min.css 钉死；
 * 5) 最淡文字在卡片 / 画布 / 凸起 / 选中底与侧栏各底上 ≥ 4.5:1，相邻档亮度比 ≥ 1.1；
 * 6) 每套主题的 body .agent-ws 局部色槽跟随对应主题；
 * 7) 顶层选择器护栏（与 utils/themePaletteScope.test.ts 同口径：只许 html[data-palette='zcode']… 或 body .agent-ws … 开头）。
 *
 * 只读源码、纯函数计算；真机计算样式另由 .workshop 量测脚本负责。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const PALETTE = path.join(HERE, 'theme-palettes.scss');
const FRAMED = path.join(HERE, 'theme-framed.scss');
const src = fs.readFileSync(PALETTE, 'utf8');

function ruleBlock(text: string, head: string): string {
  const at = text.indexOf(head);
  if (at < 0) throw new Error(`找不到规则块：${head}`);
  const open = text.indexOf('{', at);
  const close = text.indexOf('}', open);
  return text.slice(open + 1, close);
}

function rawVar(block: string, name: string): string {
  const m = block.match(new RegExp(`(?:^|\\s)${name}\\s*:\\s*([^;]+);`));
  if (!m) throw new Error(`规则块里没有 ${name}`);
  return m[1].trim();
}

function hexVar(block: string, name: string): string {
  const v = rawVar(block, name);
  if (!/^#[0-9a-fA-F]{6}$/.test(v)) throw new Error(`${name} 不是六位 hex：${v}`);
  return v;
}

function rgb(hex: string): number[] {
  return [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16));
}

function luminance(hex: string): number {
  const [r, g, b] = rgb(hex).map((v) => {
    const c = v / 255;
    return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
  });
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

function contrast(a: string, b: string): number {
  const la = luminance(a);
  const lb = luminance(b);
  return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
}

interface ThemeExpect {
  key: string;
  label: string;
  title: string;
  col: string;
  scheme: 'light' | 'dark';
  base: Record<string, string>;
}

const THEMES: ThemeExpect[] = [
  {
    key: 'orig-light',
    label: '原版 · 浅色',
    title: '34px',
    col: '672px',
    scheme: 'light',
    base: {
      '--app-frame': '#ececee',
      '--app-ground': '#f8f8f8',
      '--app-surface': '#ffffff',
      '--app-text': '#171717',
      '--app-border': 'rgba(13, 13, 13, 0.1)'
    }
  },
  {
    key: 'orig-dark',
    label: '原版 · 深色',
    title: '34px',
    col: '672px',
    scheme: 'dark',
    base: {
      '--app-frame': '#2b2b2b',
      '--app-ground': '#161616',
      '--app-surface': '#2b2b2b',
      '--app-text': '#f5f5f5',
      '--app-border': 'rgba(255, 255, 255, 0.1)'
    }
  },
  {
    key: 'scheme-1',
    label: '方案一 · 原版优化',
    title: '34px',
    col: '720px',
    scheme: 'light',
    base: {
      '--app-frame': '#edf0f6',
      '--app-ground': '#f3f5f9',
      '--app-surface': '#ffffff',
      '--app-text': '#141821',
      '--app-border': '#e0e5ee'
    }
  },
  {
    key: 'scheme-2',
    label: '方案二 · 纸墨暖白',
    title: '30px',
    col: '720px',
    scheme: 'light',
    base: {
      '--app-frame': '#efebe4',
      '--app-ground': '#f6f4ef',
      '--app-surface': '#ffffff',
      '--app-text': '#171614',
      '--app-border': '#e6e0d5'
    }
  },
  {
    key: 'scheme-3',
    label: '方案三 · 冷白极简',
    title: '28px',
    col: '720px',
    scheme: 'light',
    base: {
      '--app-frame': '#fbfbfb',
      '--app-ground': '#ffffff',
      '--app-surface': '#ffffff',
      '--app-text': '#0b0b0c',
      '--app-border': '#e9e9eb'
    }
  }
];

const headOf = (key: string) => `html[data-palette='zcode'][data-ws-theme='${key}'] {`;
const bodyHeadOf = (key: string) => `html[data-palette='zcode'][data-ws-theme='${key}'] body .agent-ws {`;

const BASE_LIGHT_HEAD = "html[data-palette='zcode'] {";
const BASE_DARK_HEAD = "html[data-palette='zcode'].dark {";

describe('五套主题：选择器与基块存在', () => {
  for (const t of THEMES) {
    it(`${t.label}：${headOf(t.key)} 存在且只出现一次`, () => {
      expect(src.split(headOf(t.key)).length - 1).toBe(1);
      expect(() => ruleBlock(src, headOf(t.key))).not.toThrow();
    });
  }

  it('兜底基块保留：html[data-palette=\'zcode\'] = 原版浅色；.dark = 原版深色（既有守卫继续可读）', () => {
    expect(() => ruleBlock(src, BASE_LIGHT_HEAD)).not.toThrow();
    expect(() => ruleBlock(src, BASE_DARK_HEAD)).not.toThrow();
    expect(rawVar(ruleBlock(src, BASE_LIGHT_HEAD), '--app-frame')).toBe('#ececee');
    expect(rawVar(ruleBlock(src, BASE_DARK_HEAD), '--app-frame')).toBe('#2b2b2b');
  });
});

describe('五套主题：标题字号与列宽契约', () => {
  for (const t of THEMES) {
    it(`${t.label}：--ws-home-title-size = ${t.title}，--ws-home-col-max = ${t.col}，color-scheme = ${t.scheme}`, () => {
      const css = ruleBlock(src, headOf(t.key));
      expect(rawVar(css, '--ws-home-title-size')).toBe(t.title);
      expect(rawVar(css, '--ws-home-col-max')).toBe(t.col);
      expect(rawVar(css, 'color-scheme')).toBe(t.scheme);
    });
  }
});

describe('五套主题：每套补齐同一份令牌清单、无重复声明、关键基础色正确', () => {
  const scheme2Tokens = new Set(
    [...ruleBlock(src, headOf('scheme-2')).matchAll(/(?:^|\s)(--[a-z0-9-]+)\s*:/g)].map((m) => m[1])
  );

  it('令牌清单非空（方案二为当前 master 完整清单，共 > 150 项）', () => {
    expect(scheme2Tokens.size).toBeGreaterThan(150);
  });

  for (const t of THEMES) {
    it(`${t.label}：与方案二令牌清单完全一致（不漏项、不多出孤立令牌）`, () => {
      const css = ruleBlock(src, headOf(t.key));
      const names = [...css.matchAll(/(?:^|\s)(--[a-z0-9-]+)\s*:/g)].map((m) => m[1]);
      const duplicates = names.filter((name, i) => names.indexOf(name) !== i);
      expect(duplicates, `${t.label} 块内重复声明：${duplicates.join(', ')}`).toEqual([]);
      const namesSet = new Set(names);
      const missing = [...scheme2Tokens].filter((n) => !namesSet.has(n));
      const extra = [...namesSet].filter((n) => !scheme2Tokens.has(n));
      expect(missing, `${t.label} 缺令牌`).toEqual([]);
      expect(extra, `${t.label} 多出方案二没有的令牌`).toEqual([]);
    });

    it(`${t.label}：关键基础色与来源一致`, () => {
      const css = ruleBlock(src, headOf(t.key));
      for (const [name, value] of Object.entries(t.base)) {
        expect(rawVar(css, name), `${t.label} ${name}`).toBe(value);
      }
    });
  }

  it('原版浅/深属性块与兜底基块关键值一致', () => {
    const lightBase = ruleBlock(src, BASE_LIGHT_HEAD);
    const lightAttr = ruleBlock(src, headOf('orig-light'));
    const darkBase = ruleBlock(src, BASE_DARK_HEAD);
    const darkAttr = ruleBlock(src, headOf('orig-dark'));
    for (const [name, value] of Object.entries(THEMES[0].base)) {
      expect(rawVar(lightBase, name), `基块 ${name}`).toBe(value);
      expect(rawVar(lightAttr, name), `orig-light 属性块 ${name}`).toBe(value);
    }
    for (const [name, value] of Object.entries(THEMES[1].base)) {
      expect(rawVar(darkBase, name), `基块 ${name}`).toBe(value);
      expect(rawVar(darkAttr, name), `orig-dark 属性块 ${name}`).toBe(value);
    }
  });
});

describe('五套主题：最淡文字对比度与分档', () => {
  const TEXT_TOKENS = ['--app-muted', '--app-faint', '--el-text-color-placeholder', '--color-foreground-subtlest'];
  const TEXT_BACKGROUNDS = ['--app-surface', '--app-ground', '--app-raised', '--app-active'];

  for (const t of THEMES) {
    const css = ruleBlock(src, headOf(t.key));

    it(`${t.label}：最淡文字在卡片 / 画布 / 凸起 / 选中底上都 ≥ 4.5:1`, () => {
      const bad: string[] = [];
      for (const fg of TEXT_TOKENS) {
        for (const bg of TEXT_BACKGROUNDS) {
          const ratio = contrast(hexVar(css, fg), hexVar(css, bg));
          if (ratio < 4.5) bad.push(`${fg} 压 ${bg} = ${ratio.toFixed(2)}:1`);
        }
      }
      expect(bad).toEqual([]);
    });

    it(`${t.label}：侧栏 faint 在侧栏底 / 悬停 / 选中底上都 ≥ 4.5:1`, () => {
      const side = hexVar(css, '--app-side-faint');
      const bad: string[] = [];
      for (const bg of ['--app-shell', '--app-side-hover', '--app-side-active-bg']) {
        const ratio = contrast(side, hexVar(css, bg));
        if (ratio < 4.5) bad.push(`--app-side-faint 压 ${bg} = ${ratio.toFixed(2)}:1`);
      }
      expect(bad).toEqual([]);
    });

    it(`${t.label}：次级 / 说明 / 占位三档相邻亮度比 ≥ 1.1`, () => {
      const gap = (a: number, b: number) => (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
      const [muted, faint, placeholder] = ['--app-muted', '--app-faint', '--el-text-color-placeholder'].map((n) =>
        luminance(hexVar(css, n))
      );
      expect(gap(muted, faint)).toBeGreaterThanOrEqual(1.1);
      expect(gap(faint, placeholder)).toBeGreaterThanOrEqual(1.1);
    });

    it(`${t.label}：secondary 说明文字（含半透明 --color-foreground-subtle）压卡片 / 画布 / 凸起 / 选中底 ≥ 4.5:1`, () => {
      const raw = rawVar(css, '--color-foreground-subtle');
      const m = raw.match(/^rgba\(\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)\s*,\s*([\d.]+)\s*\)$/);
      expect(m, `--color-foreground-subtle 需为 rgba()：${raw}`).not.toBeNull();
      const [, r, g, b, a] = m as unknown as [string, string, string, string, string];
      const alpha = Number(a);
      const blend = (bgHex: string) => {
        const bg = rgb(bgHex);
        const fg = [Number(r), Number(g), Number(b)];
        return (
          '#' +
          fg
            .map((v, i) => Math.round(alpha * v + (1 - alpha) * bg[i]))
            .map((v) => v.toString(16).padStart(2, '0'))
            .join('')
        );
      };
      const bad: string[] = [];
      for (const bg of ['--app-surface', '--app-ground', '--app-raised', '--app-active']) {
        const ratio = contrast(blend(hexVar(css, bg)), hexVar(css, bg));
        if (ratio < 4.5) bad.push(`--color-foreground-subtle 压 ${bg} = ${ratio.toFixed(2)}:1`);
      }
      expect(bad).toEqual([]);
    });

    it(`${t.label}：暖色卡字段名压在暖底上 ≥ 4.5:1，警告基色压在卡片底上 ≥ 4.5:1`, () => {
      expect(contrast(hexVar(css, '--app-warm-ink'), hexVar(css, '--app-warm-bg'))).toBeGreaterThanOrEqual(4.5);
      expect(contrast(hexVar(css, '--el-color-warning'), hexVar(css, '--app-surface'))).toBeGreaterThanOrEqual(4.5);
    });
  }
});

/** 半透明的 --color-foreground-subtle 按alpha 混到底色上之后的色值 */
function subtleBlended(css: string, bgHex: string): string {
  const raw = rawVar(css, '--color-foreground-subtle');
  const m = raw.match(/^rgba\(\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)\s*,\s*([\d.]+)\s*\)$/);
  if (!m) throw new Error(`--color-foreground-subtle 需为 rgba()：${raw}`);
  const [, r, g, b, a] = m as unknown as [string, string, string, string, string];
  const alpha = Number(a);
  const bg = rgb(bgHex);
  const fg = [Number(r), Number(g), Number(b)];
  return '#' + fg.map((v, i) => Math.round(alpha * v + (1 - alpha) * bg[i]).toString(16).padStart(2, '0')).join('');
}

describe('兜底基块（只挂 data-palette、还没挂上 data-ws-theme 的那一瞬）的最淡文字对比度', () => {
  // 2026-12-26 第二轮审查：第一轮把基块深色的 --color-foreground-subtle 也从 0.65 调到 0.66，
  // 但只有 5 个主题属性块进了对比度断言——基块悄悄退回 0.65 不会有任何用例变红
  const BASE_BLOCKS: Array<[string, string]> = [
    ['原版浅色基块', BASE_LIGHT_HEAD],
    ['原版深色基块', BASE_DARK_HEAD]
  ];
  const TEXT_TOKENS = ['--app-muted', '--app-faint', '--el-text-color-placeholder', '--color-foreground-subtlest'];
  const TEXT_BACKGROUNDS = ['--app-surface', '--app-ground', '--app-raised', '--app-active'];

  for (const [label, head] of BASE_BLOCKS) {
    const css = ruleBlock(src, head);

    it(`${label}：最淡文字在卡片 / 画布 / 凸起 / 选中底上都 ≥ 4.5:1`, () => {
      const bad: string[] = [];
      for (const fg of TEXT_TOKENS) {
        for (const bg of TEXT_BACKGROUNDS) {
          const ratio = contrast(hexVar(css, fg), hexVar(css, bg));
          if (ratio < 4.5) bad.push(`${fg} 压 ${bg} = ${ratio.toFixed(2)}:1`);
        }
      }
      expect(bad).toEqual([]);
    });

    it(`${label}：secondary 说明文字（半透明 --color-foreground-subtle）压四种底 ≥ 4.5:1`, () => {
      const bad: string[] = [];
      for (const bg of TEXT_BACKGROUNDS) {
        const ratio = contrast(subtleBlended(css, hexVar(css, bg)), hexVar(css, bg));
        if (ratio < 4.5) bad.push(`--color-foreground-subtle 压 ${bg} = ${ratio.toFixed(2)}:1`);
      }
      expect(bad).toEqual([]);
    });
  }

  it('两个基块的全部令牌与 orig-light / orig-dark 属性块逐项相等（基块是兜底镜像，不许各改各的）', () => {
    const tokensOf = (block: string) => new Map([...block.matchAll(/(?:^|\s)(--[a-z0-9-]+)\s*:\s*([^;]+);/g)].map((m) => [m[1], m[2].trim()]));
    for (const [baseHead, themeKey] of [
      [BASE_LIGHT_HEAD, 'orig-light'],
      [BASE_DARK_HEAD, 'orig-dark']
    ] as Array<[string, string]>) {
      const base = tokensOf(ruleBlock(src, baseHead));
      const theme = tokensOf(ruleBlock(src, headOf(themeKey)));
      expect(base.size).toBeGreaterThan(0);
      expect([...base.keys()].sort(), `${themeKey} 令牌清单`).toEqual([...theme.keys()].sort());
      for (const [name, value] of base) {
        expect(theme.get(name), `${themeKey} 基块 vs 属性块 ${name}`).toBe(value);
      }
    }
  });
});

describe('五套主题：body .agent-ws 局部色槽按主题跟随', () => {
  const LOCAL_VARS = ['--bd', '--bg', '--panel', '--text', '--mut', '--faint', '--acc', '--acc-txt', '--warn', '--fill', '--hover', '--well'];
  const PAIRS: Array<[string, string]> = [
    ['--bg', '--app-ground'],
    ['--panel', '--app-surface'],
    ['--text', '--app-text'],
    ['--mut', '--app-muted'],
    ['--faint', '--app-faint']
  ];

  for (const t of THEMES) {
    it(`${t.label}：属性块 body .agent-ws 声明完整且 --bg/--panel/--text/--mut/--faint 与主题令牌一致`, () => {
      const themeCss = ruleBlock(src, headOf(t.key));
      const localCss = ruleBlock(src, bodyHeadOf(t.key));
      for (const v of LOCAL_VARS) {
        expect(() => rawVar(localCss, v), `${t.label} 局部块缺 ${v}`).not.toThrow();
      }
      for (const [local, token] of PAIRS) {
        expect(rawVar(localCss, local), `${t.label} ${local} vs ${token}`).toBe(rawVar(themeCss, token));
      }
    });
  }

  it('兜底基块的 body .agent-ws 两块保留（旧守卫读它们）且与 orig-light / orig-dark 一致', () => {
    const lightLocal = ruleBlock(src, "html[data-palette='zcode'] body .agent-ws {");
    const darkLocal = ruleBlock(src, "html[data-palette='zcode'].dark body .agent-ws {");
    expect(rawVar(lightLocal, '--mut')).toBe(rawVar(ruleBlock(src, BASE_LIGHT_HEAD), '--app-muted'));
    expect(rawVar(lightLocal, '--faint')).toBe(rawVar(ruleBlock(src, BASE_LIGHT_HEAD), '--app-faint'));
    expect(rawVar(darkLocal, '--mut')).toBe(rawVar(ruleBlock(src, BASE_DARK_HEAD), '--app-muted'));
    expect(rawVar(darkLocal, '--faint')).toBe(rawVar(ruleBlock(src, BASE_DARK_HEAD), '--app-faint'));
    expect(rawVar(lightLocal, '--bg')).toBe('#f8f8f8');
    expect(rawVar(darkLocal, '--bg')).toBe('#161616');
  });
});

describe('选中态图标与选中底色对比度（防 orig-dark 白底白勾 / 白圈白点）', () => {
  it('主题-framed 的勾选 / 单选选中底色读 --app-primary（本守卫的底色前提）', () => {
    const framed = fs.readFileSync(FRAMED, 'utf8');
    const checkedBg = ruleBlock(framed, '.el-checkbox__input.is-checked .el-checkbox__inner,');
    expect(rawVar(checkedBg, 'background-color')).toBe('var(--app-primary)');
    expect(rawVar(checkedBg, 'border-color')).toBe('var(--app-primary)');
  });

  it('五套主题的成对 --app-primary-ink 压在 --app-primary 上对比度都 ≥ 4.5:1 且不相等', () => {
    for (const t of THEMES) {
      const css = ruleBlock(src, headOf(t.key));
      const primary = hexVar(css, '--app-primary');
      const ink = hexVar(css, '--app-primary-ink');
      expect(ink, `${t.label}：图标色与选中底色不能相同`).not.toBe(primary);
      const ratio = contrast(ink, primary);
      expect(ratio, `${t.label}：主色与主色墨只有 ${ratio.toFixed(2)}:1`).toBeGreaterThanOrEqual(4.5);
    }
  });

  it('orig-dark：勾选对勾 / 不确定态横杠改读 --app-primary-ink（不再跟 --el-color-white 一起变白）', () => {
    const origDark = ruleBlock(src, headOf('orig-dark'));
    // 不能把 --el-color-white 改黑（ExpertAvatar 等彩色头像白字也在用它）
    expect(rawVar(origDark, '--el-color-white')).toBe('#ffffff');
    const checkbox = ruleBlock(src, "html[data-palette='zcode'][data-ws-theme='orig-dark'] .el-checkbox {");
    expect(rawVar(checkbox, '--el-checkbox-checked-icon-color')).toBe('var(--app-primary-ink)');
    const icon = hexVar(origDark, '--app-primary-ink');
    const bg = hexVar(origDark, '--app-primary');
    expect(icon).not.toBe(bg);
    expect(contrast(icon, bg), 'orig-dark 对勾图标与选中底色对比度不足').toBeGreaterThanOrEqual(4.5);
  });

  it('orig-dark：单选选中圆点改读 --app-primary-ink（EP 默认直接取 --el-color-white）', () => {
    const origDark = ruleBlock(src, headOf('orig-dark'));
    const radioDot = ruleBlock(
      src,
      "html[data-palette='zcode'][data-ws-theme='orig-dark'] .el-radio__input.is-checked .el-radio__inner:after {"
    );
    expect(rawVar(radioDot, 'background-color')).toBe('var(--app-primary-ink)');
    const icon = hexVar(origDark, '--app-primary-ink');
    const bg = hexVar(origDark, '--app-primary');
    expect(icon).not.toBe(bg);
    expect(contrast(icon, bg), 'orig-dark 单选圆点与选中底色对比度不足').toBeGreaterThanOrEqual(4.5);
  });
});

describe('顶层选择器护栏（与 themePaletteScope.test.ts 同口径）', () => {
  it('每一条顶层选择器都以 html[data-palette=\'zcode\'] 或 body .agent-ws 开头', () => {
    const selectorLines = src
      .split(/\r?\n/)
      .filter((ln) => /^[^\s/*][^{]*\{\s*$/.test(ln));
    expect(selectorLines.length).toBeGreaterThan(8);
    const guarded = (ln: string) =>
      ln.startsWith("html[data-palette='zcode']") || ln.startsWith('body .agent-ws ');
    expect(selectorLines.filter((ln) => !guarded(ln))).toEqual([]);
  });

  it('没有顶层 @mixin / @use / :root 规则（避免破护栏）', () => {
    expect(src).not.toMatch(/^@mixin\b/m);
    expect(src).not.toMatch(/^:root\s*\{/m);
  });
});
