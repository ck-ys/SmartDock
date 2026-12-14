import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { contrast, decl, findPrimaryOnTint, lineOf, ruleBlock, stripComments } from './paletteTestHelpers';

/**
 * 平台转向 WP3 多审回修（2026-12-14）：工作台里剩下的几处对比度旧账 + 来源弹窗取色——静态守卫。
 *
 * 多审读图席量出来、主审真机复量的四套主题（暖纸亮 / 暖纸暗 / 冷灰亮 / 冷灰暗）：
 *   - 能力中心选中行的标题（主色直接压在主色浅底上）：4.28 / 4.38 / 4.00 / 4.53；
 *   - 选中行里的说明小字（最淡档压浅底）：4.83 / 4.68 / 4.35 / 4.32；
 *   - 冷灰亮下左栏分组名与计数：4.37（暖纸 4.78 / 5.18，冷灰暗 5.04 本来够）。
 * 口径：
 *   - 选中行标题 = 主色向正文色压 18%（亮色下更深、暗色下更亮），不新增令牌；
 *   - 选中行里的说明小字抬到说明档（--el-text-color-secondary）；
 *   - 左栏分组名只在冷灰亮下补一条更深的——那套令牌与旧后台共用，不在 theme-framed.scss 里动。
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

/** 四套主题各自的令牌块：暖纸两套在 theme-palettes.scss，冷灰两套沿用 theme-framed.scss。 */
const THEMES: Array<[string, string, string]> = [
  ['暖纸亮', PALETTE, "html[data-palette='warm'] {"],
  ['暖纸暗', PALETTE, "html[data-palette='warm'].dark {"],
  ['冷灰亮', FRAMED, ':root {'],
  ['冷灰暗', FRAMED, 'html.dark {']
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

describe('工作台左栏：冷灰亮下分组名与计数有一圈更深的字色', () => {
  it('theme-palettes.scss 里的补丁只认「冷灰 + 浅色」，且压在侧栏凸起底上不低于 4.5:1', () => {
    const rule = read(PALETTE).match(/html\[data-palette='cool'\]:not\(\.dark\) body \.agent-ws :is\(\.asn-grp, \.asn-count\)\s*\{\s*color:\s*(#[0-9a-fA-F]{6});\s*\}/);
    expect(rule, '找不到 html[data-palette=\'cool\']:not(.dark) body .agent-ws :is(.asn-grp, .asn-count) 规则').not.toBeNull();
    // 侧栏底是 theme-framed 的 --el-fill-color（真机量得 #f0f0f0）
    const side = decl(ruleBlock(read(FRAMED), ':root {'), '--el-fill-color');
    const ratio = contrast(rule![1], side);
    expect(ratio, `补丁色 ${rule![1]} 压在侧栏底 ${side} 上只有 ${ratio.toFixed(2)}:1`).toBeGreaterThanOrEqual(4.5);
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

describe('危险实心按钮的悬停底：暖纸两套都不低于 4.5:1', () => {
  const palettes = read(PALETTE);
  const WARM: Array<[string, string]> = [
    ['暖纸亮', "html[data-palette='warm'] {"],
    ['暖纸暗', "html[data-palette='warm'].dark {"]
  ];

  it('theme-palettes.scss 里有一条只管暖纸的覆盖：悬停底 / 描边走危险深档', () => {
    const block = palettes.match(/html\[data-palette='warm'\]\s+\.el-button--danger:not\(\.is-plain, \.is-text, \.is-link\)\s*\{([^}]*)\}/);
    expect(block, '找不到暖纸的危险按钮悬停覆盖：Element 默认用 light-3 做悬停底，白字压不住（3.06~3.84:1）').not.toBeNull();
    expect(block![1]).toContain('--el-button-hover-bg-color: var(--el-color-danger-dark-2);');
    expect(block![1]).toContain('--el-button-hover-border-color: var(--el-color-danger-dark-2);');
  });

  for (const [title, head] of WARM) {
    it(`${title} · 悬停底上的字（实心按钮字色 = --el-color-white）`, () => {
      const css = ruleBlock(palettes, head);
      // 暖纸暗把 --el-color-white 改成了墨色；暖纸亮没写，用 Element 默认的白
      const white = /(?:^|\s)--el-color-white\s*:/.test(css) ? themeColor(css, '--el-color-white') : '#ffffff';
      const ratio = contrast(themeColor(css, '--el-color-danger-dark-2'), white);
      expect(ratio, `${title}：危险按钮悬停底上只有 ${ratio.toFixed(2)}:1`).toBeGreaterThanOrEqual(4.5);
    });
  }
});

describe('主色实心按钮的悬停底：暖纸两套都不低于 4.5:1', () => {
  const palettes = read(PALETTE);
  for (const [title, head] of [
    ['暖纸亮', "html[data-palette='warm'] {"],
    ['暖纸暗', "html[data-palette='warm'].dark {"]
  ] as Array<[string, string]>) {
    it(`${title} · --app-primary-hover 上的 --app-primary-ink`, () => {
      const css = ruleBlock(palettes, head);
      const ratio = contrast(themeColor(css, '--app-primary-hover'), themeColor(css, '--app-primary-ink'));
      expect(ratio, `${title}：主色按钮悬停底上只有 ${ratio.toFixed(2)}:1`).toBeGreaterThanOrEqual(4.5);
    });
  }
});

describe('确认弹窗的复合危险按钮（暖纸，2026-12-15 多审终审 P2-1）', () => {
  it('暖纸两套：el-button--primary.el-button--danger 静态 / 悬停都对得上字色，且静态与悬停都不低于 4.5:1', () => {
    const palettes = read(PALETTE);
    expect(palettes).toMatch(
      /html\[data-palette='warm'\] \.el-button--primary\.el-button--danger:not\(\.is-plain, \.is-text, \.is-link, \.is-disabled\)\s*\{/
    );
    expect(palettes).toMatch(
      /html\[data-palette='warm'\] \.el-button--primary\.el-button--danger:not\(\.is-plain, \.is-text, \.is-link, \.is-disabled\):hover\s*\{/
    );
    for (const [title, head] of [
      ['暖纸亮', "html[data-palette='warm'] {"],
      ['暖纸暗', "html[data-palette='warm'].dark {"]
    ] as Array<[string, string]>) {
      const css = ruleBlock(palettes, head);
      const white = /(?:^|\s)--el-color-white\s*:/.test(css) ? themeColor(css, '--el-color-white') : '#ffffff';
      const danger = contrast(themeColor(css, '--el-color-danger'), white);
      expect(danger, `${title}：危险实心按钮静止底上只有 ${danger.toFixed(2)}:1`).toBeGreaterThanOrEqual(4.5);
      const hover = contrast(themeColor(css, '--el-color-danger-dark-2'), white);
      expect(hover, `${title}：危险实心按钮悬停底上只有 ${hover.toFixed(2)}:1`).toBeGreaterThanOrEqual(4.5);
    }
  });
});

describe('OCR 终审回修（2026-12-15）：禁用态不被墨色规则吞掉、技能库图标样式不泄漏旧后台', () => {
  it('墨色主按钮 / 复合危险按钮的规则必须排除 .is-disabled（禁用与 loading 态仍走 Element 禁用观感）', () => {
    const palettes = read(PALETTE);
    expect(palettes).toMatch(
      /html\[data-palette='warm'\] \.el-button--primary:not\(\.is-plain, \.is-text, \.is-link, \.is-disabled\),\s*\nhtml\[data-palette='cool'\] \.el-button--primary:not\(\.is-plain, \.is-text, \.is-link, \.is-disabled\)\s*\{/
    );
    expect(palettes).toMatch(
      /html\[data-palette='warm'\] \.el-button--primary:not\(\.is-plain, \.is-text, \.is-link, \.is-disabled\):hover,\s*\nhtml\[data-palette='cool'\] \.el-button--primary:not\(\.is-plain, \.is-text, \.is-link, \.is-disabled\):hover\s*\{/
    );
    expect(palettes).toMatch(
      /html\[data-palette='warm'\] \.el-button--primary\.el-button--danger:not\(\.is-plain, \.is-text, \.is-link, \.is-disabled\)\s*\{/
    );
    expect(palettes).toMatch(
      /html\[data-palette='warm'\] \.el-button--primary\.el-button--danger:not\(\.is-plain, \.is-text, \.is-link, \.is-disabled\):hover\s*\{/
    );
    const skillsCss = styleCode(SKILLS);
    expect(skillsCss).toMatch(/\.sk-acts\s+:deep\(\.el-button--primary:not\(\.is-disabled\)\)/);
    expect(skillsCss).toMatch(/\.sk-acts\s+:deep\(\.el-button--primary:not\(\.is-disabled\):hover\)/);
  });

  it('复合危险按钮的规则块本身确实声明了危险底色与字色（不只看选择器文本）', () => {
    const palettes = read(PALETTE);
    const staticBlock = palettes.match(
      /html\[data-palette='warm'\] \.el-button--primary\.el-button--danger:not\(\.is-plain, \.is-text, \.is-link, \.is-disabled\)\s*\{([^}]*)\}/
    );
    expect(staticBlock, '找不到复合危险按钮静态规则块').not.toBeNull();
    expect(staticBlock![1]).toContain('background-color: var(--el-color-danger);');
    expect(staticBlock![1]).toContain('border-color: var(--el-color-danger);');
    expect(staticBlock![1]).toContain('color: var(--el-color-white);');
    const hoverBlock = palettes.match(
      /html\[data-palette='warm'\] \.el-button--primary\.el-button--danger:not\(\.is-plain, \.is-text, \.is-link, \.is-disabled\):hover\s*\{([^}]*)\}/
    );
    expect(hoverBlock, '找不到复合危险按钮悬停规则块').not.toBeNull();
    expect(hoverBlock![1]).toContain('background-color: var(--el-color-danger-dark-2);');
    expect(hoverBlock![1]).toContain('border-color: var(--el-color-danger-dark-2);');
    expect(hoverBlock![1]).toContain('color: var(--el-color-white);');
  });

  it('工作台弹窗标题收到 15px（六档内），旧后台弹窗不动', () => {
    const palettes = read(PALETTE);
    expect(palettes).toMatch(
      /html\[data-palette='warm'\] \.el-dialog__title,\s*\nhtml\[data-palette='cool'\] \.el-dialog__title\s*\{[^}]*font-size:\s*15px;/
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

