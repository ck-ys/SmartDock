import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { colorOf, contrast, decl, luminance, mediaBlock, ruleBlock, stripComments, walkRules } from './paletteTestHelpers';

/**
 * 平台转向 WP3（2026-12-14）：工作台子页跟色板——静态守卫。
 *
 * 这 11 个文件（7 个子页 + 自动化页共享样式 + 能力中心 / 技能库 / 待审收件箱）里，除 McpPanel 只有
 * var(--app-*, 兜底值) 写法外，其余原来各自写了一份旧后台本地色块（--bd / --bg / --panel… 加 html.dark 覆盖），切ZCode后子页还是旧后台。
 * FILES 只列这 11 个「带本地色块」的文件；主页 index.vue / 左栏 AgentSideNav / 令牌文件不在这个清单里，
 * 其中色板令牌的口径在文末的色阶守卫里单独钉（node 环境没有浏览器对象，只读源码）。本测试钉这些事：
 *   1. 文件里不再出现字面色值（外观预览卡已随 Q3-1 固定 ZCode 移除）；
 *   2. 仍保留的本地颜色变量只能指向全局令牌（--app-* / --el-color-* / --el-text-color-*），不许再写字面 hex；
 *   3. 不再有只为本地颜色块存在的 html.dark 覆盖（令牌自己随明暗变）；
 *   4. 文字分档各指各的令牌（主审 2026-12-14 真机读图后定的口径：--mut 与 --faint 不能都压成
 *      --app-muted / --app-faint 的同一档——四个本地层级塌成两级后说明文字和标题一样重）。
 *      子页是次级 / 说明 / 最淡三档；两个抽屉与来源面板没有次级档，只钉说明 / 最淡两档；
 *   5. 动作色是墨色（--app-text）不是色板主色（--app-primary）：工作台动作色 = 文字色（批 A Q13），
 *      旧后台下 --app-primary 是蓝，指过去按钮会从墨色变蓝。「墨色」指 --app-text：亮色下近黑、暗色下近白；
 *   6. ZCode 亮/暗两套的三档文字，在卡片底 / 凸起底 / 选中底上都不低于 4.5:1（主审真机量测：ZCode 深色最淡档原值只有 4.27:1），
 *      主页的说明档与令牌同值；
 *   7. 来源管理表的表头与短值列不折行（520px 宽的抽屉里五列表头曾折成「扩展 / 数」「操 / 作」）；
 *   8. 成功 / 警告 / 危险 / 信息四组语义色的阶梯，ZCode 亮/暗两套各自写全，且浅底上的字不低于 4.5:1
 *      （多审回修，2026-12-14：ZCode 浅色新加的深档 dark-2 漏进ZCode 深色，标签文字掉到 1.34:1）；
 *   9. 自动化内置卡的中性状态徽标有一圈看得出的底色；默认密码提示条的「去修改」字色读基色。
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
  'views/smartdock/agent/reviewInbox/index.vue',
  'views/smartdock/assistant/caps/index.vue',
  'views/smartdock/assistant/caps/SkillLibrary.vue',
  'views/smartdock/agent/settings.vue',
  // 专家模式一期（2026-12-21）：专家页与卡片也带本地色块（--bd / --bg / --panel…），同样只许指向全局令牌
  'views/smartdock/agent/experts/index.vue',
  'views/smartdock/agent/experts/ExpertCard.vue',
  'views/smartdock/agent/experts/MyExperts.vue',
  'views/smartdock/agent/experts/ExpertForm.vue',
  'views/smartdock/agent/experts/ReviewPanel.vue',
  'views/smartdock/agent/experts/ExpertDetailDialog.vue',
  'assets/styles/dcs-agent-automation.scss'
];

const SETTINGS = 'views/smartdock/agent/settings.vue';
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

/** 去掉注释后的源码；与原文件等长，lineOf 报出来的是原文件行号。
 *  所有「文本里必须 / 不许有某条声明」的检查都读它：注释里留一条旧声明既不算数，也骗不过反向断言（多审回修，2026-12-14）。 */
const code = (rel: string): string => stripComments(read(rel));

describe('工作台子页：字面色值已清零', () => {
  for (const rel of FILES) {
    it(`${rel} 没有 hex 字面色值`, () => {
      const text = code(rel);
      const bad = [...text.matchAll(HEX)].map((m) => `${rel}:${lineOf(text, m.index ?? 0)} ${m[0]}`);
      expect(bad, `这些地方还有字面色值，改成 --app-* / --el-color-* 令牌：\n${bad.join('\n')}`).toEqual([]);
    });
  }

  for (const rel of FILES) {
    it(`${rel} 的 var(--x, 兜底色) 里没有字面兜底色`, () => {
      const text = code(rel);
      const bad = [...text.matchAll(/var\(--[a-zA-Z0-9-]+\s*,\s*#[0-9a-fA-F]{3,8}\s*\)/g)].map((m) => `${rel}:${lineOf(text, m.index ?? 0)} ${m[0]}`);
      // 兜底色是色板出现前的写法：令牌没接上时悄悄落回一个旧后台，出错也不红（McpPanel 2026-12-14 清掉的就是这类）
      expect(bad, `令牌拿不到时会悄悄落回写死的颜色，去掉兜底：\n${bad.join('\n')}`).toEqual([]);
    });
  }

  it('settings.vue 已移除旧外观预览卡（Q3-1 固定 ZCode），不再保留固定色豁免区段', () => {
    const text = read(SETTINGS);
    expect(text).not.toContain('palette-preview:fixed-begin');
    expect(text).not.toContain('palette-preview:fixed-end');
    expect(text).not.toContain('.ap-card');
    expect(text).not.toContain('var(--pv-shell)');
  });
});

/* ───────── 变量「读得到」：令牌名必须真有定义（多审回修，2026-12-14）─────────
   只校验 var(--app-xxx) 的形状不够：--app-grond 这种拼错照样绿，页面上那一处悄悄落回继承色；
   全仓没有定义的 --brand 也被读了半年没人发现。定义面 = 全局样式表（assets/styles 下全部 .scss）+ Element 自带令牌。 */
const STYLE_DIR = path.join(SRC, 'assets', 'styles');
const ELEMENT_VARS = path.join(SRC, '..', 'node_modules', 'element-plus', 'theme-chalk', 'el-var.css');

function definedNamesIn(dir: string, into: Set<string>): Set<string> {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) definedNamesIn(full, into);
    else if (entry.name.endsWith('.scss')) {
      for (const m of stripComments(fs.readFileSync(full, 'utf8')).matchAll(/(--[a-zA-Z0-9-]+)\s*:/g)) into.add(m[1]);
    }
  }
  return into;
}
const GLOBAL_VARS: Set<string> = definedNamesIn(STYLE_DIR, new Set());
const ELEMENT_VARS_READ = fs.existsSync(ELEMENT_VARS);
if (ELEMENT_VARS_READ) {
  for (const m of fs.readFileSync(ELEMENT_VARS, 'utf8').matchAll(/(--el-[a-zA-Z0-9-]+)\s*:/g)) GLOBAL_VARS.add(m[1]);
}
const hasDefinition = (name: string): boolean => GLOBAL_VARS.has(name) || (name.startsWith('--el-') && !ELEMENT_VARS_READ);

describe('工作台子页：本地颜色变量只能指向全局令牌', () => {
  for (const rel of FILES) {
    it(`${rel} 的本地颜色变量值是 var(--app-*) / var(--el-color-*)，且令牌真有定义`, () => {
      const text = code(rel);
      const bad: string[] = [];
      for (const m of text.matchAll(LOCAL_COLOR_VAR)) {
        const value = m[1].trim();
        if (!TOKEN_VALUE.test(value)) {
          bad.push(`${rel}:${lineOf(text, m.index ?? 0)} ${m[0]}`);
        } else if (!hasDefinition(value.slice('var('.length, -1))) {
          bad.push(`${rel}:${lineOf(text, m.index ?? 0)} ${m[0]}  ← 令牌名在任何样式表里都没有定义`);
        }
      }
      expect(bad, `本地颜色变量还在写字面值、非令牌值，或指向一个不存在的令牌：\n${bad.join('\n')}`).toEqual([]);
    });
  }

  /* 多审回修第三批（2026-12-14，前端深审 P2-2 的精确反例）：上一组只校验「值长得像令牌 + 令牌有定义」，
     把 --text 改成 var(--app-surface) 这种「存在但指错槽」照样全绿——整页白字压在白卡上 1.00:1。
     这里逐槽钉死语义：底色槽只能指底色、文字槽只能指文字、动作色槽只能指墨色。 */
  const SLOTS: Record<string, Record<string, string>> = {
    'views/smartdock/agent/modules/index.vue': {
      '--bd': '--app-border',
      '--bd-soft': '--app-rule',
      '--bg': '--app-ground',
      '--well': '--app-raised',
      '--panel': '--app-surface',
      '--text': '--app-text',
      '--text-2': '--app-muted',
      '--mut': '--app-faint',
      '--faint': '--el-text-color-placeholder',
      '--fill': '--app-raised',
      '--hover': '--app-raised',
      '--acc': '--app-text',
      '--acc-txt': '--app-surface'
    },
    'views/smartdock/agent/deployment/index.vue': {
      '--bd': '--app-border',
      '--bd-soft': '--app-rule',
      '--bg': '--app-ground',
      '--panel': '--app-surface',
      '--text': '--app-text',
      '--text-2': '--app-muted',
      '--mut': '--app-faint',
      '--faint': '--el-text-color-placeholder',
      '--acc': '--app-text',
      '--acc-txt': '--app-surface'
    },
    'views/smartdock/agent/market/index.vue': {
      '--bd': '--app-border',
      '--bd-soft': '--app-rule',
      '--bg': '--app-ground',
      '--well': '--app-raised',
      '--panel': '--app-surface',
      '--text': '--app-text',
      '--text-2': '--app-muted',
      '--mut': '--app-faint',
      '--faint': '--el-text-color-placeholder',
      '--fill': '--app-raised',
      '--hover': '--app-raised',
      '--acc': '--app-text',
      '--acc-txt': '--app-surface'
    },
    'views/smartdock/agent/market/MarketDetailDrawer.vue': {
      '--d-bd': '--app-border',
      '--d-bd-soft': '--app-rule',
      '--d-bg': '--app-ground',
      '--d-panel': '--app-surface',
      '--d-fg': '--app-text',
      '--d-mut': '--app-faint',
      '--d-faint': '--el-text-color-placeholder',
      '--d-fill': '--app-raised'
    },
    'views/smartdock/agent/market/SourcePanel.vue': {
      '--s-bd': '--app-border',
      '--s-bd-soft': '--app-rule',
      '--s-bg': '--app-ground',
      '--s-panel': '--app-surface',
      '--s-text': '--app-text',
      '--s-mut': '--app-faint',
      '--s-faint': '--el-text-color-placeholder',
      '--s-fill': '--app-raised',
      '--s-acc': '--app-text',
      '--s-acc-txt': '--app-surface'
    },
    'views/smartdock/agent/settings.vue': {
      '--bd': '--app-border',
      '--bd-soft': '--app-rule',
      '--bg': '--app-ground',
      '--panel': '--app-surface',
      '--text': '--app-text',
      '--text-2': '--app-muted',
      '--mut': '--app-faint',
      '--faint': '--el-text-color-placeholder',
      '--fill': '--app-raised',
      '--hover': '--app-raised',
      '--well': '--app-raised',
      '--acc': '--app-text',
      '--acc-txt': '--app-surface'
    },
    'assets/styles/dcs-agent-automation.scss': {
      '--bd': '--app-border',
      '--bd-soft': '--app-rule',
      '--bg': '--app-ground',
      '--panel': '--app-surface',
      '--text': '--app-text',
      '--text-2': '--app-muted',
      '--mut': '--app-faint',
      '--faint': '--el-text-color-placeholder',
      '--fill': '--app-raised',
      '--hover': '--app-raised',
      '--well': '--app-raised',
      '--acc': '--app-text',
      '--acc-txt': '--app-surface'
    }
  };

  for (const [rel, slots] of Object.entries(SLOTS)) {
    it(`${rel} 的每个色槽都指向它该指的令牌（--text 不许指面板底）`, () => {
      const text = styleCode(rel);
      const bad: string[] = [];
      for (const [name, token] of Object.entries(slots)) {
        const m = text.match(new RegExp(`(?:^|\\s)${name}\\s*:\\s*([^;]+);`));
        if (!m) {
          bad.push(`${name} 不见了`);
          continue;
        }
        if (m[1].trim() !== `var(${token})`) bad.push(`${name}: ${m[1].trim()}（应为 var(${token})）`);
      }
      expect(bad, `色槽指错了令牌（页面会整块变色，但 build 与其它守卫都不报）：\n${bad.join('\n')}`).toEqual([]);
    });
  }

  for (const rel of FILES) {
    it(`${rel} 没有 white / black 这类命名色当文字色`, () => {
      const text = styleCode(rel);
      const bad = [...text.matchAll(/(?:^|[;{\s])color:\s*(?:white|black)\s*;/g)].map((m) => `${rel}:${lineOf(text, m.index ?? 0)} ${m[0].trim()}`);
      expect(bad, `命名色不跟色板走，改成令牌：\n${bad.join('\n')}`).toEqual([]);
    });
  }
});

/** 只取 .vue 的 <style> 段（模板里的内联样式另有自己的写法），.scss 取全文；都已去注释。 */
function styleCode(rel: string): string {
  const text = code(rel);
  if (!rel.endsWith('.vue')) return text;
  return [...text.matchAll(/<style[^>]*>([\s\S]*?)<\/style>/g)].map((m) => m[1]).join('\n');
}

describe('工作台子页：读到的每个变量都有定义（本文件或全局样式表 / Element 令牌）', () => {
  for (const rel of FILES) {
    it(`${rel} 没有「读了但哪儿都没定义」的变量`, () => {
      const text = styleCode(rel);
      const own = new Set([...text.matchAll(/(--[a-zA-Z0-9-]+)\s*:/g)].map((m) => m[1]));
      const bad: string[] = [];
      for (const m of text.matchAll(/var\((--[a-zA-Z0-9-]+)/g)) {
        if (!own.has(m[1]) && !hasDefinition(m[1])) bad.push(`${rel}:var(${m[1]})`);
      }
      expect(bad, `这些变量读不到值，那一处颜色 / 尺寸会悄悄落空：\n${bad.join('\n')}`).toEqual([]);
    });
  }
});

describe('工作台子页：深色覆盖不再重复定义本地颜色变量', () => {
  for (const rel of FILES) {
    it(`${rel} 的选择器里带 .dark 的块没有本地颜色变量定义`, () => {
      // 多审回修第三批（三维审查的存活变异 A6）：原来只认 `html.dark` 开头，
      // 写成 `.dark .mod-ws {…}` 就漏了——这里按选择器里出现 .dark 判定，换写法也要红。
      // 终审 CRC P1-1：上一版谓词要求 .dark 前是行首或空白，`html.dark .mod-ws`（点紧贴元素名）照样漏；
      // 现在允许前面挂元素名（html.dark / body.dark）。
      const text = code(rel);
      const bad: string[] = [];
      const DARK = /(?:^|[\s>+~,])(?:[a-z][a-z0-9-]*)?\.dark(?:[\s>+~,{]|$)/i;
      for (const rule of walkRules(text)) {
        if (!DARK.test(rule.selector)) continue;
        for (const m of rule.body.matchAll(LOCAL_COLOR_VAR)) {
          bad.push(`${rel}:${lineOf(text, rule.offset)} ${m[0]}`);
        }
      }
      expect(bad, `深色覆盖应交给全局令牌，删掉这些本地定义：\n${bad.join('\n')}`).toEqual([]);
    });
  }
});

describe('工作台子页：同一个本地颜色变量只许定义一次（二次声明会悄悄改掉取色）', () => {
  for (const rel of FILES) {
    it(`${rel} 没有重复定义的本地颜色变量`, () => {
      const text = styleCode(rel);
      const seen = new Map<string, number>();
      const bad: string[] = [];
      for (const m of text.matchAll(LOCAL_COLOR_VAR)) {
        const name = m[0].split(':')[0].trim();
        const prev = seen.get(name);
        if (prev !== undefined) bad.push(`${rel}:${lineOf(text, m.index ?? 0)} ${name} 第 2 次定义（首次在第 ${prev} 行）`);
        else seen.set(name, lineOf(text, m.index ?? 0));
      }
      expect(bad, `同一变量声明两次，后一条生效、前一条白写：\n${bad.join('\n')}`).toEqual([]);
    });
  }
});

/** 文字分档 → 令牌（主审 2026-12-14 真机读图后定）。key = 文件，值 = [次级, 说明, 最淡]；抽屉与来源面板没有次级档，留空。 */
const TEXT_LEVELS: Record<string, [string, string, string]> = {
  'views/smartdock/agent/modules/index.vue': ['--text-2', '--mut', '--faint'],
  'views/smartdock/agent/deployment/index.vue': ['--text-2', '--mut', '--faint'],
  'views/smartdock/agent/market/index.vue': ['--text-2', '--mut', '--faint'],
  'views/smartdock/agent/settings.vue': ['--text-2', '--mut', '--faint'],
  'views/smartdock/agent/market/MarketDetailDrawer.vue': ['', '--d-mut', '--d-faint'],
  'views/smartdock/agent/market/SourcePanel.vue': ['', '--s-mut', '--s-faint'],
  'assets/styles/dcs-agent-automation.scss': ['--text-2', '--mut', '--faint']
};

describe('工作台子页：文字分档各指各的令牌', () => {
  for (const [rel, [second, muted, faint]] of Object.entries(TEXT_LEVELS)) {
    it(`${rel} 次级 / 说明 / 最淡分档不塌档`, () => {
      const text = styleCode(rel);
      if (second) expect(text).toContain(`${second}: var(--app-muted);`);
      expect(text).toContain(`${muted}: var(--app-faint);`);
      // 最淡一级也要读得清：走占位档令牌——ZCode 亮/暗两套里它在卡片底 / 凸起底 / 选中底上都 ≥ 4.5:1（见文末色阶守卫；
      // 改前写死的 #9aa0a8 只有 2.6:1）
      expect(text).toContain(`${faint}: var(--el-text-color-placeholder);`);
      expect(text).not.toContain(`${muted}: var(--app-muted);`);
    });
  }
});

/** 动作色 → 墨色（--app-text）。key = 文件，值 = 本地动作色变量名。 */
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
      const text = styleCode(rel);
      expect(text).toContain(`${name}: var(--app-text);`);
      expect(text).not.toContain(`${name}: var(--app-primary)`);
    });
  }

  it('市场详情抽屉的主按钮是墨底：按钮底经本文件的 --d-fg 取文字色，--d-fg 不指向色板主色', () => {
    const text = styleCode('views/smartdock/agent/market/MarketDetailDrawer.vue');
    expect(text).toContain('--d-fg: var(--app-text);');
    expect(text).not.toMatch(/--d-fg:\s*var\(--app-primary\)/);
    const block = text.match(/\.mkt-detail-btn\.primary\s*\{([^}]*)\}/);
    expect(block, '找不到 .mkt-detail-btn.primary 规则块').not.toBeNull();
    expect(block![1]).toContain('background: var(--d-fg);');
    expect(block![1]).not.toContain('--app-primary');
  });
});

/* ───────── 文字色阶（主审真机量测后补，2026-12-14）─────────
   取规则块 / 取变量值 / 算对比度的小工具在 ./paletteTestHelpers.ts（与 agentWorkspaceContrast.test.ts 共用） */
const PALETTE = 'assets/styles/theme-palettes.scss';

const ZCODE_BLOCKS: Array<[string, string]> = [
  ['ZCode 浅色', "html[data-palette='zcode'] {"],
  ['ZCode 深色', "html[data-palette='zcode'].dark {"]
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

describe('工作台文字色阶：ZCode 亮/暗两套的三档文字，在卡片底 / 凸起底 / 选中底上都不低于 4.5:1', () => {
  const src = read(PALETTE);
  for (const [title, head] of ZCODE_BLOCKS) {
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
    it(`${dark ? 'ZCode 深色' : 'ZCode 浅色'}：主页的 --mut / --faint 与令牌 --app-muted / --app-faint 同值`, () => {
      const home = ruleBlock(src, dark ? "html[data-palette='zcode'].dark body .agent-ws {" : "html[data-palette='zcode'] body .agent-ws {");
      const tokens = ruleBlock(src, dark ? "html[data-palette='zcode'].dark {" : "html[data-palette='zcode'] {");
      expect(decl(home, '--mut')).toBe(decl(tokens, '--app-muted'));
      expect(decl(home, '--faint')).toBe(decl(tokens, '--app-faint'));
    });
  }
});

describe('来源管理表：表头与短值列不折行', () => {
  it('表头格不折行', () => {
    const block = styleCode('views/smartdock/agent/market/SourcePanel.vue').match(/\.mkt-src-table th\s*\{([^}]*)\}/);
    expect(block, '找不到 .mkt-src-table th 规则块').not.toBeNull();
    expect(block![1]).toContain('white-space: nowrap;');
  });

  it('「扩展数」「操作」两列的单元格不折行（后置覆盖也要查）', () => {
    // 多审回修第三批（三维审查的存活变异 A9）：原来只匹配第一条规则，后面再追加
    // `td:nth-child(5){white-space:normal}` 照样绿——这里要求所有命中这两个列的选择器都不折行。
    const rules = walkRules(styleCode('views/smartdock/agent/market/SourcePanel.vue')).filter((r) =>
      /\.mkt-src-table td:nth-child\((?:3|5)\)/.test(r.selector)
    );
    expect(rules.length, '找不到 .mkt-src-table td:nth-child(3)/(5) 规则').toBeGreaterThan(0);
    const bad = rules.filter((r) => !/white-space:\s*nowrap\s*;/.test(r.body)).map((r) => r.selector);
    expect(bad, `这些列还在折行：\n${bad.join('\n')}`).toEqual([]);
  });

  it('说明句在逗号处断行，手机档整句摊开', () => {
    const text = code('views/smartdock/agent/market/SourcePanel.vue');
    expect(text).toContain('官方源随版本更新，<br class="mkt-src-br" />不能删除');
    // 多审回修第三批（存活变异 A8）：原正则的 [\s\S]*? 能跨出媒体查询，规则挪到查询外照样绿；
    // 这里先把 @media 的括号体截出来，再要求规则真在里面。
    const mobile = mediaBlock(styleCode('views/smartdock/agent/market/SourcePanel.vue'), '(max-width: 768px)');
    expect(mobile).toMatch(/\.mkt-src-br\s*\{\s*display:\s*none;/);
  });

  it('五个单元格都带 data-label（手机档的字段名靠它，删一个就只剩「：」）', () => {
    const text = code('views/smartdock/agent/market/SourcePanel.vue');
    for (const label of ['名称', '类型', '扩展数', '时间', '操作']) {
      expect(text, `模板里缺 data-label="${label}"`).toContain(`data-label="${label}"`);
    }
  });

  // 多审回修第三批（2026-12-14）：名称上限 64 字、不限制字符，粘一个无空格的 URL / 哈希是合法输入；
  // 表格不会断词，520px 抽屉被撑出横向滚动，第 5 列「操作」初始在视口外。
  it('名称列允许长串断行（64 字无空格不把抽屉撑出横向滚动）', () => {
    expect(styleCode('views/smartdock/agent/market/SourcePanel.vue')).toMatch(/\.mkt-src-table td:first-child\s*\{[^}]*overflow-wrap:\s*anywhere;/);
  });
});

/* ───────── 语义色阶梯（多审回修，2026-12-14）─────────
   回归半径席源码追踪 + 主审真机量测：WP3 给ZCode 浅色补了成功 / 警告 / 危险 / 信息的深档（dark-2）与中间档，
   暗色块没跟着补——同一个 html 元素上亮块的声明照样生效，ZCode 深色下「深底配深字」：
   默认密码提示条的「去修改」1.54:1、价格徽标 1.34:1、状态标签 1.37:1。这里钉三件事：两套各自写全、
   方向对（亮色深档更暗 / 暗色深档更亮）、浅底上的字够读。 */
const FRAMED = 'assets/styles/theme-framed.scss';
const SEMANTIC = ['success', 'warning', 'danger', 'info'];
const TINT_STEPS = ['light-3', 'light-5', 'light-7', 'light-8', 'light-9'];

describe('工作台语义色阶梯：四组语义色的每一档，ZCode 亮/暗两套各自写全', () => {
  const src = read(PALETTE);
  for (const [title, head] of ZCODE_BLOCKS) {
    const css = ruleBlock(src, head);
    for (const name of SEMANTIC) {
      for (const step of [...TINT_STEPS, 'dark-2']) {
        it(`${title} · --el-color-${name}-${step} 有定义`, () => {
          // 少一档不会报错，只会沿用另一套（或 Element 自带）的值——所以必须逐档点名
          expect(css).toMatch(new RegExp(`--el-color-${name}-${step}\\s*:\\s*#[0-9a-fA-F]{6}\\s*;`));
        });
      }
    }
  }
});

describe('工作台语义色阶梯：方向对——亮色深档更暗、浅档更亮；暗色深档更亮、浅档更暗', () => {
  const src = read(PALETTE);
  for (const [title, head] of ZCODE_BLOCKS) {
    const dark = title === 'ZCode 深色';
    const css = ruleBlock(src, head);
    for (const name of SEMANTIC) {
      const varOf = (step: string) => decl(css, `--el-color-${name}${step}`);
      it(`${title} · ${name}：dark-2 比基色${dark ? '亮' : '暗'}（实心按钮悬停底，也是暗色下的字色）`, () => {
        const a = luminance(varOf('-dark-2'));
        const b = luminance(varOf(''));
        if (dark) expect(a).toBeGreaterThan(b);
        else expect(a).toBeLessThan(b);
      });
      it(`${title} · ${name}：light-3 → light-9 逐档${dark ? '压暗' : '提亮'}（描边 / 浅底）`, () => {
        const lums = [varOf(''), ...TINT_STEPS.map((s) => varOf(`-${s}`))].map(luminance);
        for (let i = 1; i < lums.length; i += 1) {
          if (dark) expect(lums[i], `${TINT_STEPS[i - 1]} 没有比上一档更暗`).toBeLessThan(lums[i - 1]);
          else expect(lums[i], `${TINT_STEPS[i - 1]} 没有比上一档更亮`).toBeGreaterThan(lums[i - 1]);
        }
      });
    }
  }
});

describe('工作台语义色：浅底（light-9）上的字，ZCode 亮/暗两套都不低于 4.5:1', () => {
  const src = read(PALETTE);
  for (const [title, head] of ZCODE_BLOCKS) {
    const css = ruleBlock(src, head);
    for (const name of SEMANTIC) {
      // 取值放在 it 里面：缺档时只是一条用例红，而不是整个文件加载失败、一条都不跑
      it(`${title} · ${name} 基色压在浅底上（标签 / 提示条 / 角标）`, () => {
        const ratio = contrast(decl(css, `--el-color-${name}`), decl(css, `--el-color-${name}-light-9`));
        expect(ratio, `${title}：${name} 基色压在 light-9 上只有 ${ratio.toFixed(2)}:1`).toBeGreaterThanOrEqual(4.5);
      });
      it(`${title} · ${name} dark-2 压在浅底上（价格徽标 / 状态标签 / 默认密码提示条）`, () => {
        const ratio = contrast(decl(css, `--el-color-${name}-dark-2`), decl(css, `--el-color-${name}-light-9`));
        expect(ratio, `${title}：${name} dark-2 压在 light-9 上只有 ${ratio.toFixed(2)}:1`).toBeGreaterThanOrEqual(4.5);
      });
    }
  }
});

describe('默认密码提示条：「去修改」按钮的字色在工作台里读警告基色，四套主题都不低于 4.5:1', () => {
  const palettes = read(PALETTE);
  const framed = read(FRAMED);
  // 旧后台沿用 theme-framed 的令牌（工作台里同样挂 data-palette='cool'），所以按 theme-framed 的两块量
  const themes: Array<[string, string]> = [
    ['ZCode 浅色', ruleBlock(palettes, "html[data-palette='zcode'] {")],
    ['ZCode 深色', ruleBlock(palettes, "html[data-palette='zcode'].dark {")],
    ['旧后台浅色', ruleBlock(framed, ':root {')],
    ['旧后台深色', ruleBlock(framed, 'html.dark {')]
  ];
  it('theme-palettes.scss 里有一条只管工作台的覆盖：.agent-ws 下的 .dpn-act 字色读 --el-color-warning', () => {
    // 组件自带的写法是 warning-dark-2：旧后台浅色下是 3.35:1（Element 默认的深档），ZCode 深色下曾经漏成 1.54:1。
    // 不改组件本身——它同时挂在旧后台顶上，那边这次不动。
    const block = palettes.match(/\.agent-ws\s+\.dpn-act\s*\{([^}]*)\}/);
    expect(block, '找不到 .agent-ws .dpn-act 规则').not.toBeNull();
    expect(block![1]).toContain('color: var(--el-color-warning);');
  });
  for (const [title, css] of themes) {
    it(`${title} · 警告基色压在按钮底（--el-bg-color）上`, () => {
      const ratio = contrast(decl(css, '--el-color-warning'), colorOf(css, '--el-bg-color'));
      expect(ratio, `${title}：「去修改」只有 ${ratio.toFixed(2)}:1`).toBeGreaterThanOrEqual(4.5);
    });
  }
});

describe('自动化内置卡：中性状态徽标（还没跑过 / 已暂停 / 进行中）在卡底上看得出一圈底色', () => {
  const text = styleCode('assets/styles/dcs-agent-automation.scss');

  it('卡底读 --well、徽标底读 --fill，两个槽现在是同一个令牌（凸起底）——所以内置卡里必须另给徽标换底', () => {
    const slot = (name: string) => {
      const m = text.match(new RegExp(`${name}\\s*:\\s*([^;]+);`));
      if (!m) throw new Error(`找不到本地色槽 ${name}`);
      return m[1].trim();
    };
    const card = text.match(/\.auto-card\.builtin\s*\{([^}]*)\}/);
    expect(card, '找不到 .auto-card.builtin 规则块').not.toBeNull();
    expect(card![1]).toContain('background: var(--well);');
    expect(slot('--fill')).toBe(slot('--well'));
    expect(slot('--panel')).not.toBe(slot('--well'));
  });

  it('内置卡里的状态徽标底色改读 --panel（卡片底），带一圈描边', () => {
    const over = text.match(/\.auto-card\.builtin\s+\.ac-badge-st[^{]*\{([^}]*)\}/);
    expect(over, '找不到 .auto-card.builtin .ac-badge-st 覆盖规则：徽标底与卡底同色，只剩一行字').not.toBeNull();
    expect(over![1]).toContain('background: var(--panel);');
    expect(over![1]).toContain('border: 1px solid var(--bd);');
  });
});

/* ───────── 错误提示条（多审回修第三批，2026-12-14）─────────
   前端深审 P2-4：成功 / 警告 / 危险 / 信息四组都接了ZCode阶梯，唯独 error 没接——Element 的 message 用的是
   --el-color-error（默认 #f56c6c 压 #fef0f0，亮色 2.61:1），ZCode下那抹亮粉红也与陶土 / 米色体系冲突。
   danger 与 error 在 Element 里是同一语义的两套名字，整套转发即可。 */
const ERROR_STEPS = ['', '-light-3', '-light-5', '-light-7', '-light-8', '-light-9', '-dark-2'];

describe('错误提示：ZCode 亮/暗两套把 --el-color-error 整套转发到危险阶梯', () => {
  const src = read(PALETTE);
  for (const [title, head] of ZCODE_BLOCKS) {
    const css = ruleBlock(src, head);
    for (const step of ERROR_STEPS) {
      it(`${title} · --el-color-error${step} 转发到 --el-color-danger${step}`, () => {
        expect(css).toContain(`--el-color-error${step}: var(--el-color-danger${step});`);
      });
    }
    it(`${title} · 错误提示的字压在错误浅底上（el-message 的取色）`, () => {
      const ratio = contrast(colorOf(css, '--el-color-error'), colorOf(css, '--el-color-error-light-9'));
      expect(ratio, `${title}：错误提示只有 ${ratio.toFixed(2)}:1`).toBeGreaterThanOrEqual(4.5);
    });
  }
});

/* ───────── 三维审查（2026-12-14）补的三类存活变异 ─────────
   A4/A5：字面色值写成 rgb()/hsl()/命名色，hex 扫描看不见；
   A10：同一令牌块里块尾再声明一次，浏览器取后者、守卫取首条；
   A15：--dcs-font-display 是空态标题的字号令牌，改大也没人管。 */
describe('工作台子页：颜色字面量不只查 hex', () => {
  const FUNC_LITERAL = /(?:^|[;{\s])(?:color|background|background-color|border-color|border-top-color|border-bottom-color)\s*:\s*(?:rgba?|hsla?)\(/g;
  for (const rel of FILES) {
    it(`${rel} 的颜色值没有 rgb() / hsl() 字面量`, () => {
      const text = styleCode(rel);
      const bad = [...text.matchAll(FUNC_LITERAL)].map((m) => `${rel}:${lineOf(text, m.index ?? 0)} ${m[0].trim()}`);
      expect(bad, `颜色改走令牌：\n${bad.join('\n')}`).toEqual([]);
    });
  }
});

describe('色板令牌块：同一块里不重复声明同一个令牌（浏览器取最后一条，重复会让前一条白写）', () => {
  const src = read(PALETTE);
  for (const [title, head] of ZCODE_BLOCKS) {
    it(`${title} 块内没有重复令牌`, () => {
      const css = ruleBlock(src, head);
      const seen = new Map<string, number>();
      const bad: string[] = [];
      for (const m of css.matchAll(/(?:^|\s)(--[a-z0-9-]+)\s*:/g)) {
        const name = m[1];
        const prev = seen.get(name);
        if (prev !== undefined) bad.push(`${name} 第 2 次声明（首次在第 ${prev} 个字符处）`);
        else seen.set(name, m.index ?? 0);
      }
      expect(bad, `${title} 块里有重复声明，删掉被盖住的那条：\n${bad.join('\n')}`).toEqual([]);
    });
  }
});

describe('进门标题的字号令牌：基线 30px 兜底 + 五套主题变量 34/34/34/30/28', () => {
  it('--dcs-font-display 是 30px 兜底，工作台进门标题优先读 --ws-home-title-size', () => {
    expect(read('assets/styles/dcs-tokens.scss')).toContain('--dcs-font-display: 30px;');
    expect(styleCode('views/smartdock/agent/index.vue')).toContain('font-size: var(--dcs-font-display);');
    expect(styleCode('views/smartdock/agent/index.vue')).toContain('font-size: var(--ws-home-title-size');
    expect(read('assets/styles/theme-palettes.scss')).toContain('--ws-home-title-size: 34px;');
    expect(read('assets/styles/theme-palettes.scss')).toContain('--ws-home-title-size: 30px;');
    expect(read('assets/styles/theme-palettes.scss')).toContain('--ws-home-title-size: 28px;');
  });
});
