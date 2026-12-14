import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

/**
 * 平台转向 WP3（2026-12-14）：工作台子页跟色板——静态守卫。
 *
 * 这 8 个文件（7 个子页 + 自动化页共享样式）原来各自写了一份冷灰本地色块（--bd / --bg / --panel…
 * 加 html.dark 覆盖），切暖纸后子页还是冷灰。本测试钉五件事（node 环境没有浏览器对象，只读源码）：
 *   1. 文件里不再出现字面色值（settings.vue 外观预览卡区段除外——三张缩略图要固定显示各自色板，
 *      色值来源是 appearancePresets.ts，不跟当前色板走）；
 *   2. 仍保留的本地颜色变量只能指向全局令牌（--app-* / --el-color-* / --el-text-color-*），不许再写字面 hex；
 *   3. 不再有只为本地颜色块存在的 html.dark 覆盖（令牌自己随明暗变）；
 *   4. 文字三档各指各的令牌（主审 2026-12-14 真机读图后定的口径：--mut 与 --faint 不能都压成
 *      --app-muted / --app-faint 的同一档——四个本地层级塌成两级后说明文字和标题一样重）；
 *   5. 动作色是墨色（--app-text）不是色板主色（--app-primary）：工作台动作色 = 文字色（批 A Q13），
 *      冷灰预设下 --app-primary 是蓝，指过去按钮会从墨色变蓝；
 *   6. 两套暖纸的三档文字，在卡片底 / 凸起底 / 选中底上都不低于 4.5:1（主审真机量测：暖纸暗最淡档原值只有 4.27:1），
 *      主页的说明档与令牌同值；
 *   7. 来源管理表的表头与短值列不折行（520px 宽的抽屉里五列表头曾折成「扩展 / 数」「操 / 作」）。
 *
 * settings.vue 的豁免区段用注释标记圈定，标记之外的任何 hex 都会红。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
// 本文件在 src/views/smartdock/agent/ 下，到 src/ 要往上三级
const SRC = path.join(HERE, '..', '..', '..');
const read = (rel: string) => fs.readFileSync(path.join(SRC, rel), 'utf8');

const FILES = [
  'views/smartdock/agent/modules/index.vue',
  'views/smartdock/agent/deployment/index.vue',
  'views/smartdock/agent/market/index.vue',
  'views/smartdock/agent/market/MarketDetailDrawer.vue',
  'views/smartdock/agent/market/SourcePanel.vue',
  'views/smartdock/agent/mcp/McpPanel.vue',
  'views/smartdock/agent/settings.vue',
  'assets/styles/dcs-agent-automation.scss'
];

const SETTINGS = 'views/smartdock/agent/settings.vue';
const PREVIEW_BEGIN = '/* palette-preview:fixed-begin */';
const PREVIEW_END = '/* palette-preview:fixed-end */';

/** 本地颜色变量的定义（含 drawer / source 面板的 d- / s- 前缀）。 */
const LOCAL_COLOR_VAR =
  /--(?:bd-soft|bd|bg|well|panel|text-2|text|mut|faint|fill|hover|acc-txt|acc|ok-bg|ok-tx|ok|bad-bg|bad|warn-bg|warn-bd|warn-text|warn-tx|warn|d-[a-z-]+|s-[a-z-]+)\s*:\s*([^;]+);/g;

/** 本地变量值必须是一个全局令牌，不许字面颜色。--el-text-color-* 是文字级令牌（占位档），当最淡一级文字用。 */
const TOKEN_VALUE = /^var\(--(?:app|el-color|el-text-color)-[a-z0-9-]+\)$/;

const HEX = /#[0-9a-fA-F]{3,8}\b/g;

function lineOf(text: string, idx: number): number {
  let n = 1;
  for (let i = 0; i < idx && i < text.length; i++) if (text[i] === '\n') n++;
  return n;
}

/** 去掉注释再扫 hex：注释里的色值不是渲染色。 */
function stripComments(text: string): string {
  return text.replace(/<!--[\s\S]*?-->/g, '').replace(/\/\*[\s\S]*?\*\//g, '');
}

/** settings.vue 的外观预览卡区段是唯一豁免：缩略图固定显示暖纸 / 冷灰示意。 */
function withoutPreviewSection(rel: string, text: string): string {
  if (rel !== SETTINGS) return text;
  const start = text.indexOf(PREVIEW_BEGIN);
  const end = text.indexOf(PREVIEW_END);
  if (start < 0 || end < start) return text;
  return text.slice(0, start) + text.slice(end + PREVIEW_END.length);
}

describe('工作台子页：字面色值已清零', () => {
  for (const rel of FILES) {
    it(`${rel} 没有 hex 字面色值`, () => {
      const text = stripComments(withoutPreviewSection(rel, read(rel)));
      const bad = [...text.matchAll(HEX)].map((m) => `${rel}:${lineOf(text, m.index ?? 0)} ${m[0]}`);
      expect(bad, `这些地方还有字面色值，改成 --app-* / --el-color-* 令牌：\n${bad.join('\n')}`).toEqual([]);
    });
  }

  it('settings.vue 外观预览卡区段有固定色豁免标记，且缩略图仍从 --pv-* 取色', () => {
    const text = read(SETTINGS);
    const start = text.indexOf(PREVIEW_BEGIN);
    const end = text.indexOf(PREVIEW_END);
    expect(start).toBeGreaterThan(-1);
    expect(end).toBeGreaterThan(start);
    const preview = text.slice(start, end + PREVIEW_END.length);
    expect(preview).toContain('var(--pv-shell)');
    expect(preview).toContain('var(--pv-bg)');
    expect(preview).toContain('var(--pv-acc)');
  });
});

describe('工作台子页：本地颜色变量只能指向全局令牌', () => {
  for (const rel of FILES) {
    it(`${rel} 的本地颜色变量值是 var(--app-*) / var(--el-color-*)`, () => {
      const text = read(rel);
      const bad: string[] = [];
      for (const m of text.matchAll(LOCAL_COLOR_VAR)) {
        const value = m[1].trim();
        if (!TOKEN_VALUE.test(value)) {
          bad.push(`${rel}:${lineOf(text, m.index ?? 0)} ${m[0]}`);
        }
      }
      expect(bad, `本地颜色变量还在写字面值或非令牌值：\n${bad.join('\n')}`).toEqual([]);
    });
  }
});

describe('工作台子页：html.dark 不再重复定义本地颜色变量', () => {
  for (const rel of FILES) {
    it(`${rel} 的 html.dark 块里没有本地颜色变量定义`, () => {
      const text = read(rel);
      const bad: string[] = [];
      for (const rule of text.matchAll(/html\.dark[^{]*\{([^}]*)\}/g)) {
        const body = rule[1];
        for (const m of body.matchAll(LOCAL_COLOR_VAR)) {
          bad.push(`${rel}:${lineOf(text, (rule.index ?? 0) + m.index!)} ${m[0]}`);
        }
      }
      expect(bad, `深色覆盖应交给全局令牌，删掉这些本地定义：\n${bad.join('\n')}`).toEqual([]);
    });
  }
});

/** 文字三档 → 令牌（主审 2026-12-14 真机读图后定）。key = 文件，值 = [次级, 说明, 最淡] 三个本地变量名。 */
const TEXT_LEVELS: Record<string, [string, string, string]> = {
  'views/smartdock/agent/modules/index.vue': ['--text-2', '--mut', '--faint'],
  'views/smartdock/agent/deployment/index.vue': ['--text-2', '--mut', '--faint'],
  'views/smartdock/agent/market/index.vue': ['--text-2', '--mut', '--faint'],
  'views/smartdock/agent/settings.vue': ['--text-2', '--mut', '--faint'],
  'views/smartdock/agent/market/MarketDetailDrawer.vue': ['', '--d-mut', '--d-faint'],
  'views/smartdock/agent/market/SourcePanel.vue': ['', '--s-mut', '--s-faint'],
  'assets/styles/dcs-agent-automation.scss': ['--text-2', '--mut', '--faint']
};

describe('工作台子页：文字三档各指各的令牌', () => {
  for (const [rel, [second, muted, faint]] of Object.entries(TEXT_LEVELS)) {
    it(`${rel} 次级 / 说明 / 最淡三档不塌档`, () => {
      const text = read(rel);
      if (second) expect(text).toContain(`${second}: var(--app-muted);`);
      expect(text).toContain(`${muted}: var(--app-faint);`);
      // 最淡一级也要读得清：走占位档令牌——两套暖纸里它在卡片底 / 凸起底 / 选中底上都 ≥ 4.5:1（见文末色阶守卫；
      // 改前写死的 #9aa0a8 只有 2.6:1）
      expect(text).toContain(`${faint}: var(--el-text-color-placeholder);`);
      expect(text).not.toContain(`${muted}: var(--app-muted);`);
    });
  }
});

/** 动作色 → 墨色。key = 文件，值 = 本地动作色变量名。 */
const ACTION_COLOR: Record<string, string> = {
  'views/smartdock/agent/modules/index.vue': '--acc',
  'views/smartdock/agent/deployment/index.vue': '--acc',
  'views/smartdock/agent/market/index.vue': '--acc',
  'views/smartdock/agent/settings.vue': '--acc',
  'views/smartdock/agent/market/SourcePanel.vue': '--s-acc',
  'assets/styles/dcs-agent-automation.scss': '--acc'
};

describe('工作台子页：动作色是墨色，不是色板主色', () => {
  for (const [rel, name] of Object.entries(ACTION_COLOR)) {
    it(`${rel} 的 ${name} 指向 --app-text`, () => {
      const text = read(rel);
      expect(text).toContain(`${name}: var(--app-text);`);
      expect(text).not.toContain(`${name}: var(--app-primary)`);
    });
  }

  it('市场详情抽屉的主按钮是墨底（按钮底不读 --app-primary）', () => {
    const text = read('views/smartdock/agent/market/MarketDetailDrawer.vue');
    const block = text.match(/\.mkt-detail-btn\.primary\s*\{([^}]*)\}/);
    expect(block, '找不到 .mkt-detail-btn.primary 规则块').not.toBeNull();
    expect(block![1]).toContain('background: var(--app-text);');
    expect(block![1]).not.toContain('--app-primary');
  });
});

/* ───────── 文字色阶（主审真机量测后补，2026-12-14）───────── */
const PALETTE = 'assets/styles/theme-palettes.scss';

/** 取选择器 head 对应的单层规则块（暖纸这几块里没有嵌套花括号）。 */
function ruleBlock(src: string, head: string): string {
  const at = src.indexOf(head);
  if (at < 0) throw new Error(`找不到规则块：${head}`);
  const open = src.indexOf('{', at);
  const close = src.indexOf('}', open);
  return src.slice(open + 1, close);
}

/** 规则块里某个变量的六位 hex 值；变量名前必须是行首或空白，免得 --text 命中 --app-text 的尾巴。 */
function decl(css: string, name: string): string {
  const m = css.match(new RegExp(`(?:^|\\s)${name}\\s*:\\s*(#[0-9a-fA-F]{6})\\s*;`));
  if (!m) throw new Error(`这个规则块里没有六位 hex 的 ${name}`);
  return m[1];
}

/** WCAG 相对亮度与对比度（与真机量测脚本 wp3-shots.js 同一公式）。 */
function luminance(hex: string): number {
  const [r, g, b] = [1, 3, 5].map((i) => {
    const v = parseInt(hex.slice(i, i + 2), 16) / 255;
    return v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4;
  });
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}
function contrast(fg: string, bg: string): number {
  const a = luminance(fg);
  const b = luminance(bg);
  return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
}

const WARM_BLOCKS: Array<[string, string]> = [
  ['暖纸亮', "html[data-palette='warm'] {"],
  ['暖纸暗', "html[data-palette='warm'].dark {"]
];
const LEVELS: Array<[string, string]> = [
  ['次级文字', '--app-muted'],
  ['说明文字', '--app-faint'],
  ['最淡文字', '--el-text-color-placeholder']
];
const BACKGROUNDS: Array<[string, string]> = [
  ['卡片底', '--app-surface'],
  ['凸起底', '--app-raised'],
  ['选中底', '--app-active']
];

describe('工作台文字色阶：两套暖纸的三档文字，在卡片底 / 凸起底 / 选中底上都不低于 4.5:1', () => {
  const src = read(PALETTE);
  for (const [title, head] of WARM_BLOCKS) {
    const css = ruleBlock(src, head);
    for (const [levelName, level] of LEVELS) {
      for (const [bgName, bg] of BACKGROUNDS) {
        it(`${title} · ${levelName} 压在${bgName}上`, () => {
          const ratio = contrast(decl(css, level), decl(css, bg));
          expect(ratio, `${title}：${level} 压在 ${bg} 上只有 ${ratio.toFixed(2)}:1`).toBeGreaterThanOrEqual(4.5);
        });
      }
    }
    it(`${title} · 相邻两档文字拉得开（亮度比 ≥ 1.1）`, () => {
      const gap = (a: number, b: number) => (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
      const [second, note, faint] = LEVELS.map(([, level]) => luminance(decl(css, level)));
      expect(gap(second, note)).toBeGreaterThanOrEqual(1.1);
      expect(gap(note, faint)).toBeGreaterThanOrEqual(1.1);
    });
  }
});

describe('工作台主页与子页：说明文字是同一档颜色', () => {
  const src = read(PALETTE);
  for (const dark of [false, true]) {
    it(`${dark ? '暖纸暗' : '暖纸亮'}：主页的 --mut / --faint 与令牌 --app-muted / --app-faint 同值`, () => {
      const home = ruleBlock(src, dark ? "html[data-palette='warm'].dark body .agent-ws {" : "html[data-palette='warm'] body .agent-ws {");
      const tokens = ruleBlock(src, dark ? "html[data-palette='warm'].dark {" : "html[data-palette='warm'] {");
      expect(decl(home, '--mut')).toBe(decl(tokens, '--app-muted'));
      expect(decl(home, '--faint')).toBe(decl(tokens, '--app-faint'));
    });
  }
});

describe('来源管理表：表头与短值列不折行', () => {
  const text = read('views/smartdock/agent/market/SourcePanel.vue');

  it('表头格不折行', () => {
    const block = text.match(/\.mkt-src-table th\s*\{([^}]*)\}/);
    expect(block, '找不到 .mkt-src-table th 规则块').not.toBeNull();
    expect(block![1]).toContain('white-space: nowrap;');
  });

  it('「扩展数」「操作」两列的单元格不折行', () => {
    expect(text).toMatch(/\.mkt-src-table td:nth-child\(3\),\s*\.mkt-src-table td:nth-child\(5\)\s*\{[^}]*white-space: nowrap;/);
  });

  it('说明句在逗号处断行，手机档整句摊开', () => {
    expect(text).toContain('官方源随版本更新，<br class="mkt-src-br" />不能删除');
    expect(text).toMatch(/@media \(max-width: 768px\)\s*\{[\s\S]*?\.mkt-src-br\s*\{\s*display:\s*none;/);
  });
});
