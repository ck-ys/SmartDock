import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { contrast, decl, findPrimaryOnTint, lineOf, luminance, ruleBlock, stripComments } from './paletteTestHelpers';

/**
 * 平台转向 WP3 多审回修（2026-12-14）：工作台里剩下的几处对比度旧账 + 来源弹窗取色——静态守卫。
 *
 * 多审读图席量出来、主审真机复量的四套主题（ZCode 浅 / ZCode 深 / 旧后台浅 / 旧后台深）：
 *   - 能力中心选中行的标题（主色直接压在主色浅底上）：4.28 / 4.38 / 4.00 / 4.53；
 *   - 选中行里的说明小字（最淡档压浅底）：4.83 / 4.68 / 4.35 / 4.32；
 *   - 冷灰亮下左栏分组名与计数：4.37（暖纸 4.78 / 5.18，冷灰暗 5.04 本来够）。
 * 口径：
 *   - 选中行标题 = 主色向正文色压 18%（亮色下更深、暗色下更亮），不新增令牌；
 *   - 选中行里的说明小字抬到说明档（--el-text-color-secondary）；
 *   - 左栏分组名只在旧后台浅色下补一条更深的——那套令牌与旧后台共用，不在 theme-framed.scss 里动。
 * 另钉「添加来源」弹窗的取色：弹窗挂在 body 上，别名要钉在它自己的根上，否则输入框连边框都没有。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
// 本文件在 src/views/smartdock/agent/ 下，到 src/ 要往上三级
const SRC = path.join(HERE, '..', '..', '..');
const read = (rel: string) => fs.readFileSync(path.join(SRC, rel), 'utf8');

const PALETTE = 'assets/styles/theme-palettes.scss';
const FRAMED = 'assets/styles/theme-framed.scss';
const CAPS = 'views/smartdock/assistant/caps/index.vue';
const SKILLS = 'views/smartdock/assistant/caps/SkillLibrary.vue';
const SOURCE = 'views/smartdock/agent/market/SourcePanel.vue';

/** 只取 .vue 的 <style> 段，已去注释。 */
function styleCode(rel: string): string {
  return [...stripComments(read(rel)).matchAll(/<style[^>]*>([\s\S]*?)<\/style>/g)].map((m) => m[1]).join('\n');
}

/** 五套工作台主题的属性块（2026-12-26 五套主题补全；基块仍保留给未挂属性的兜底与旧断言）。 */
const WORKBENCH_THEME_BLOCKS: Array<[string, string]> = [
  ['原版 · 浅色', "html[data-palette='zcode'][data-ws-theme='orig-light'] {"],
  ['原版 · 深色', "html[data-palette='zcode'][data-ws-theme='orig-dark'] {"],
  ['方案一 · 原版优化', "html[data-palette='zcode'][data-ws-theme='scheme-1'] {"],
  ['方案二 · 纸墨暖白', "html[data-palette='zcode'][data-ws-theme='scheme-2'] {"],
  ['方案三 · 冷白极简', "html[data-palette='zcode'][data-ws-theme='scheme-3'] {"]
];

/** 四套原有主题（ZCode 基块两套 + 旧后台两套）；下面把五套工作台主题属性块一并纳入检查。 */
const THEMES: Array<[string, string, string]> = [
  ['ZCode 浅色', PALETTE, "html[data-palette='zcode'] {"],
  ['ZCode 深色', PALETTE, "html[data-palette='zcode'].dark {"],
  ['旧后台浅色', FRAMED, ':root {'],
  ['旧后台深色', FRAMED, 'html.dark {'],
  ...WORKBENCH_THEME_BLOCKS.map(([title, head]): [string, string, string] => [`工作台 ${title}`, PALETTE, head])
];

/** 选中行标题：主色保留的比例（其余换成正文色）。 */
const PRIMARY_SHARE = 82;

/** 与样式里 color-mix(in srgb, a N%, b) 同一口径的混色。 */
function mix(hexA: string, hexB: string, shareA: number): string {
  const rgb = (hex: string) => [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16));
  const [a, b] = [rgb(hexA), rgb(hexB)];
  const out = a.map((v, i) => Math.round((v * shareA + b[i] * (100 - shareA)) / 100));
  return `#${out.map((v) => v.toString(16).padStart(2, '0')).join('')}`;
}

/** 某个变量在该主题里的六位 hex（值写的是 var(--x) 就顺着解一层）。 */
function themeColor(css: string, name: string): string {
  const raw = css.match(new RegExp(`(?:^|\\s)${name}\\s*:\\s*([^;]+);`))?.[1].trim();
  if (!raw) throw new Error(`这个主题块里没有 ${name}`);
  if (/^#[0-9a-fA-F]{6}$/.test(raw)) return raw;
  const ref = /^var\((--[a-z0-9-]+)\)$/.exec(raw);
  if (!ref) throw new Error(`${name} 的值不是 hex 也不是单个 var()：${raw}`);
  return decl(css, ref[1]);
}

describe('工作台选中态：标题 = 主色向正文色压一档，四套主题压在主色浅底上都不低于 4.5:1', () => {
  for (const [title, file, head] of THEMES) {
    it(`${title} · 主色 ${PRIMARY_SHARE}% + 正文色，压在主色浅底上`, () => {
      const css = ruleBlock(read(file), head);
      const tint = themeColor(css, '--el-color-primary-light-9');
      const mixed = mix(themeColor(css, '--el-color-primary'), themeColor(css, '--el-text-color-primary'), PRIMARY_SHARE);
      const ratio = contrast(mixed, tint);
      expect(ratio, `${title}：混出来是 ${mixed}，压在 ${tint} 上只有 ${ratio.toFixed(2)}:1`).toBeGreaterThanOrEqual(4.5);
    });
    it(`${title} · 说明档压在主色浅底上（选中行里的说明 / 次数 / 序号 / 计数）`, () => {
      const css = ruleBlock(read(file), head);
      const ratio = contrast(themeColor(css, '--el-text-color-secondary'), themeColor(css, '--el-color-primary-light-9'));
      expect(ratio, `${title}：说明档压在主色浅底上只有 ${ratio.toFixed(2)}:1`).toBeGreaterThanOrEqual(4.5);
    });
  }

  it('能力中心的分类导航：选中行字色是那条混色，计数读说明档', () => {
    const block = styleCode(CAPS).match(/\.caps-nav-row\s*\{[\s\S]*?&\.on\s*\{([^}]*)\}/);
    expect(block, '找不到 .caps-nav-row 的 &.on 规则块').not.toBeNull();
    expect(block![1]).toContain(`color: color-mix(in srgb, var(--el-color-primary) ${PRIMARY_SHARE}%, var(--el-text-color-primary));`);
    expect(block![1]).not.toMatch(/color:\s*var\(--el-color-primary\);/);
    expect(block![1]).toMatch(/\.cn-count\s*\{[^}]*color:\s*var\(--el-text-color-secondary\);/);
  });

  it('能力中心的技能列表：选中行标题是那条混色，说明 / 次数 / 序号读说明档', () => {
    const text = styleCode(SKILLS);
    const block = text.match(/&\.on\s*\{[\s\S]*?\.pt\s*\{([^}]*)\}/);
    expect(block, '找不到技能列表选中行的 .pt 规则块').not.toBeNull();
    expect(block![1]).toContain(`color: color-mix(in srgb, var(--el-color-primary) ${PRIMARY_SHARE}%, var(--el-text-color-primary));`);
    expect(text).toMatch(/\.pf,\s*\.pu\.pu-zero \.pu-v,\s*i\s*\{\s*color:\s*var\(--el-text-color-secondary\);\s*\}/);
  });
});

describe('来源管理「添加来源」弹窗：颜色别名同时钉在表单与 footer 自己的根上', () => {
  it('.mkt-src / .mkt-src-form / .mkt-src-foot 三个根上都定义了全套 --s-* 别名', () => {
    const text = styleCode(SOURCE);
    const block = text.match(/\.mkt-src,\s*\.mkt-src-form,\s*\.mkt-src-foot\s*\{([^}]*)\}/);
    expect(block, '找不到 .mkt-src, .mkt-src-form, .mkt-src-foot 别名块：弹窗挂在 body 上，取不到 .mkt-src 的变量，输入框会没有边框').not.toBeNull();
    for (const name of ['--s-bd', '--s-panel', '--s-text', '--s-mut', '--s-faint', '--s-acc', '--s-acc-txt']) {
      expect(block![1], `别名块里缺 ${name}`).toContain(`${name}:`);
    }
  });
});

/* ───────── 第三批（前端深审 + 自检同类，2026-12-14）─────────
   四件事：①「主色字压在主色浅底上」这一类组合要清零（筛选胶囊 / 技能步骤序号 / 收件箱快捷回复是漏网的三处）；
   ②危险实心按钮悬停四套主题都不足 4.5（我补暖纸暗阶梯后，暖纸暗从 6.02 掉到 3.58，是回退）；
   ③主色实心按钮悬停暖纸亮只有 4.13；④错误提示条还在用 Element 自带的粉红（亮色 2.61）。 */

/** 工作台样式面：/agent 下的 .vue、路由挂在 /agent 下的能力中心、自动化共享样式。 */
const WORKSPACE_STYLE_FILES: string[] = (() => {
  const out: string[] = [];
  const walk = (rel: string) => {
    for (const entry of fs.readdirSync(path.join(SRC, rel), { withFileTypes: true })) {
      const child = `${rel}/${entry.name}`;
      if (entry.isDirectory()) walk(child);
      else if (entry.name.endsWith('.vue')) out.push(child);
    }
  };
  walk('views/smartdock/agent');
  walk('views/smartdock/assistant/caps');
  out.push('assets/styles/dcs-agent-automation.scss');
  return out;
})();

describe('工作台里不再有「主色字直接压在主色浅底上」的组合（四套主题下都只有 4.0~4.4:1）', () => {
  it('扫描 /agent 下的页面、能力中心与自动化样式：一处都不许有', () => {
    const bad: string[] = [];
    for (const rel of WORKSPACE_STYLE_FILES) {
      const raw = stripComments(read(rel));
      const segs = rel.endsWith('.vue')
        ? [...raw.matchAll(/<style[^>]*>([\s\S]*?)<\/style>/g)].map((m) => ({ css: m[1], offset: (m.index ?? 0) + m[0].indexOf('>') + 1 }))
        : [{ css: raw, offset: 0 }];
      for (const seg of segs) {
        for (const hit of findPrimaryOnTint(seg.css)) {
          bad.push(`${rel}:${lineOf(raw, seg.offset + hit.offset)}  ${hit.selector}`);
        }
      }
    }
    expect(
      bad,
      `这些规则块把主色字直接压在主色浅底上，改用 color-mix(in srgb, var(--el-color-primary) 82%, var(--el-text-color-primary))：\n${bad.join('\n')}`
    ).toEqual([]);
  });
});

describe('危险实心按钮的悬停底：ZCode 两套都不低于 4.5:1', () => {
  const palettes = read(PALETTE);
  const WARM: Array<[string, string]> = [
    ['ZCode 浅色', "html[data-palette='zcode'] {"],
    ['ZCode 深色', "html[data-palette='zcode'].dark {"],
    ...WORKBENCH_THEME_BLOCKS
  ];

  it('theme-palettes.scss 里有一条只管工作台的覆盖：悬停底 / 描边走危险深档', () => {
    const block = palettes.match(/html\[data-palette='zcode'\]\s+\.el-button--danger:not\(\.is-plain, \.is-text, \.is-link\)\s*\{([^}]*)\}/);
    expect(block, '找不到工作台的危险按钮悬停覆盖：Element 默认用 light-3 做悬停底，白字压不住').not.toBeNull();
    expect(block![1]).toContain('--el-button-hover-bg-color: var(--el-color-danger-dark-2);');
    expect(block![1]).toContain('--el-button-hover-border-color: var(--el-color-danger-dark-2);');
  });

  for (const [title, head] of WARM) {
    it(`${title} · 悬停底上的字（实心按钮字色 = --color-destructive-foreground）`, () => {
      const css = ruleBlock(palettes, head);
      const ink = themeColor(css, '--color-destructive-foreground');
      const ratio = contrast(themeColor(css, '--el-color-danger-dark-2'), ink);
      expect(ratio, `${title}：危险按钮悬停底上只有 ${ratio.toFixed(2)}:1`).toBeGreaterThanOrEqual(4.5);
    });
  }
});

describe('主色实心按钮的悬停底：ZCode 两套都不低于 4.5:1', () => {
  const palettes = read(PALETTE);
  for (const [title, head] of [
    ['ZCode 浅色', "html[data-palette='zcode'] {"],
    ['ZCode 深色', "html[data-palette='zcode'].dark {"],
    ...WORKBENCH_THEME_BLOCKS
  ] as Array<[string, string]>) {
    it(`${title} · --app-primary-hover 上的 --app-primary-ink`, () => {
      const css = ruleBlock(palettes, head);
      const ratio = contrast(themeColor(css, '--app-primary-hover'), themeColor(css, '--app-primary-ink'));
      expect(ratio, `${title}：主色按钮悬停底上只有 ${ratio.toFixed(2)}:1`).toBeGreaterThanOrEqual(4.5);
    });
  }
});

describe('确认弹窗的复合危险按钮（ZCode，2026-12-15 多审终审 P2-1）', () => {
  it('ZCode 两套：el-button--primary.el-button--danger 静态 / 悬停都对得上字色，且静态与悬停都不低于 4.5:1', () => {
    const palettes = read(PALETTE);
    expect(palettes).toMatch(
      /html\[data-palette='zcode'\] \.el-button--primary\.el-button--danger:not\(\.is-plain, \.is-text, \.is-link, \.is-disabled\)\s*\{/
    );
    expect(palettes).toMatch(
      /html\[data-palette='zcode'\] \.el-button--primary\.el-button--danger:not\(\.is-plain, \.is-text, \.is-link, \.is-disabled\):hover\s*\{/
    );
    for (const [title, head] of [
      ['ZCode 浅色', "html[data-palette='zcode'] {"],
      ['ZCode 深色', "html[data-palette='zcode'].dark {"],
      ...WORKBENCH_THEME_BLOCKS
    ] as Array<[string, string]>) {
      const css = ruleBlock(palettes, head);
      const ink = themeColor(css, '--color-destructive-foreground');
      const danger = contrast(themeColor(css, '--el-color-danger'), ink);
      expect(danger, `${title}：危险实心按钮静止底上只有 ${danger.toFixed(2)}:1`).toBeGreaterThanOrEqual(4.5);
      const hover = contrast(themeColor(css, '--el-color-danger-dark-2'), ink);
      expect(hover, `${title}：危险实心按钮悬停底上只有 ${hover.toFixed(2)}:1`).toBeGreaterThanOrEqual(4.5);
    }
  });
});

/* ───────── 五套工作台主题（2026-12-26）：最淡文字在卡片 / 画布 / 凸起 / 选中底与侧栏各底上都不低于 4.5:1 ───────── */
describe('五套工作台主题：最淡文字对比度（--app-muted / --app-faint / 占位 / subtlest / 侧栏 faint）', () => {
  const TEXT_TOKENS: Array<[string, string]> = [
    ['次级文字', '--app-muted'],
    ['说明文字', '--app-faint'],
    ['占位文字', '--el-text-color-placeholder'],
    ['最淡文字', '--color-foreground-subtlest']
  ];
  const TEXT_BACKGROUNDS: Array<[string, string]> = [
    ['卡片底', '--app-surface'],
    ['画布底', '--app-ground'],
    ['凸起底', '--app-raised'],
    ['选中底', '--app-active']
  ];
  const SIDE_BACKGROUNDS: Array<[string, string]> = [
    ['侧栏底', '--app-shell'],
    ['侧栏悬停底', '--app-side-hover'],
    ['侧栏选中底', '--app-side-active-bg']
  ];

  for (const [theme, head] of WORKBENCH_THEME_BLOCKS) {
    const css = ruleBlock(read(PALETTE), head);
    for (const [levelName, level] of TEXT_TOKENS) {
      for (const [bgName, bg] of TEXT_BACKGROUNDS) {
        it(`${theme} · ${levelName}（${level}）压在${bgName}（${bg}）上 ≥ 4.5:1`, () => {
          const ratio = contrast(decl(css, level), decl(css, bg));
          expect(ratio, `${theme}：${level} 压在 ${bg} 上只有 ${ratio.toFixed(2)}:1`).toBeGreaterThanOrEqual(4.5);
        });
      }
    }
    for (const [bgName, bg] of SIDE_BACKGROUNDS) {
      it(`${theme} · 侧栏 faint 压在${bgName}上 ≥ 4.5:1`, () => {
        const ratio = contrast(decl(css, '--app-side-faint'), decl(css, bg));
        expect(ratio, `${theme}：--app-side-faint 压在 ${bg} 上只有 ${ratio.toFixed(2)}:1`).toBeGreaterThanOrEqual(4.5);
      });
    }
    it(`${theme} · 相邻两档文字拉得开（亮度比 ≥ 1.1）`, () => {
      const gap = (a: number, b: number) => (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
      const [second, note, placeholder] = ['--app-muted', '--app-faint', '--el-text-color-placeholder'].map((name) =>
        luminance(decl(css, name))
      );
      expect(gap(second, note)).toBeGreaterThanOrEqual(1.1);
      expect(gap(note, placeholder)).toBeGreaterThanOrEqual(1.1);
    });
  }
});

describe('OCR 终审回修（2026-12-15）：禁用态不被墨色规则吞掉、技能库图标样式不泄漏旧后台', () => {
  it('墨色主按钮 / 复合危险按钮的规则必须排除 .is-disabled（禁用与 loading 态仍走 Element 禁用观感）', () => {
    const palettes = read(PALETTE);
    expect(palettes).toMatch(
      /html\[data-palette='zcode'\] \.el-button--primary:not\(\.is-plain, \.is-text, \.is-link, \.is-disabled\)\s*\{/
    );
    expect(palettes).toMatch(
      /html\[data-palette='zcode'\] \.el-button--primary:not\(\.is-plain, \.is-text, \.is-link, \.is-disabled\):hover\s*\{/
    );
    expect(palettes).toMatch(
      /html\[data-palette='zcode'\] \.el-button--primary\.el-button--danger:not\(\.is-plain, \.is-text, \.is-link, \.is-disabled\)\s*\{/
    );
    expect(palettes).toMatch(
      /html\[data-palette='zcode'\] \.el-button--primary\.el-button--danger:not\(\.is-plain, \.is-text, \.is-link, \.is-disabled\):hover\s*\{/
    );
    const skillsCss = styleCode(SKILLS);
    expect(skillsCss).toMatch(/\.sk-acts\s+:deep\(\.el-button--primary:not\(\.is-disabled\)\)/);
    expect(skillsCss).toMatch(/\.sk-acts\s+:deep\(\.el-button--primary:not\(\.is-disabled\):hover\)/);
  });

  it('复合危险按钮的规则块本身确实声明了危险底色与字色（不只看选择器文本）', () => {
    const palettes = read(PALETTE);
    const staticBlock = palettes.match(
      /html\[data-palette='zcode'\] \.el-button--primary\.el-button--danger:not\(\.is-plain, \.is-text, \.is-link, \.is-disabled\)\s*\{([^}]*)\}/
    );
    expect(staticBlock, '找不到复合危险按钮静态规则块').not.toBeNull();
    expect(staticBlock![1]).toContain('background-color: var(--el-color-danger);');
    expect(staticBlock![1]).toContain('border-color: var(--el-color-danger);');
    expect(staticBlock![1]).toContain('color: var(--color-destructive-foreground);');
    const hoverBlock = palettes.match(
      /html\[data-palette='zcode'\] \.el-button--primary\.el-button--danger:not\(\.is-plain, \.is-text, \.is-link, \.is-disabled\):hover\s*\{([^}]*)\}/
    );
    expect(hoverBlock, '找不到复合危险按钮悬停规则块').not.toBeNull();
    expect(hoverBlock![1]).toContain('background-color: var(--el-color-danger-dark-2);');
    expect(hoverBlock![1]).toContain('border-color: var(--el-color-danger-dark-2);');
    expect(hoverBlock![1]).toContain('color: var(--color-destructive-foreground);');
  });

  it('工作台弹窗标题收到 15px（六档内），旧后台弹窗不动', () => {
    const palettes = read(PALETTE);
    expect(palettes).toMatch(
      /html\[data-palette='zcode'\] \.el-dialog__title\s*\{[^}]*font-size:\s*15px;/
    );
    const framed = read('assets/styles/theme-framed.scss');
    expect(framed).toContain('.el-dialog__title {');
  });

  it('SkillLibrary 的空态 / 图标布局只认 span.ski（工作台 IconSpan），旧后台 i.ski 保持原样', () => {
    const skillsCss = styleCode(SKILLS);
    expect(skillsCss, '找到不带标签限定的 .ski 规则：会同时命中旧后台的 i.ski').not.toMatch(/^\s*\.ski\s*\{/m);
    expect(skillsCss).toMatch(/span\.ski\s*\{/);
  });
});

