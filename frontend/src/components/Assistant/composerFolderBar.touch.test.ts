import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

/**
 * 输入卡顶行项目栏触屏点按热区守卫（stage4 DS-F7，390 真机实测按钮只有 24px 高）。
 *
 * 只读源码文本（vitest 默认 node 环境，不挂载组件）：
 *   1. 必须存在触屏样式块，且媒体条件恰好是 `@media (hover: none)` 一句（不许追加别的条件）；
 *   2. 该块覆盖 .cfb-trigger / .cfb-retry / .cfb-view / .cfb-restore 四个可点控件；
 *   3. 触屏上的最终样式按「基础规则 + 触屏规则、源码先后」叠出来（后面的赢），算出每个控件触屏热区高度 ≥ 44px，
 *      且占位高度（含上下外边距）与基础态一致（不改布局）；
 *   4. 触屏规则带 position: relative + z-index: 2（下半截热区要压过下方的 .box，不然点不到）；
 *   5. 非触屏基础规则仍保持原值（.cfb-trigger: padding 2px 4px + line-height 20px；其余三个: padding 0 + line-height 20px）。
 *
 * 2026-12-20 补强（审查席 B 的三个存活变异）：媒体条件只做子串匹配 → 追加 `and (max-width: 0px)` 抓不到；
 * 不看 position / z-index → 删掉抓不到；基础规则与触屏规则分开合并、不看先后 → 触屏块后面再写一条基础规则盖掉它抓不到。
 */

const SRC = readFileSync(resolve(__dirname, 'ComposerFolderBar.vue'), 'utf8');
const STYLE = (/<style[^>]*>([\s\S]*?)<\/style>/.exec(SRC) || ['', ''])[1];
const CSS = STYLE.replace(/\/\*[\s\S]*?\*\//g, '');

const CONTROLS = ['.cfb-trigger', '.cfb-retry', '.cfb-view', '.cfb-restore'];
const MIN_TOUCH_HEIGHT = 44;
/** 触屏样式块的媒体条件：必须一字不差（解析时空白已压成一个空格） */
const TOUCH_MEDIA = '@media (hover: none)';

interface Rule {
  selector: string;
  decls: Record<string, string>;
  media: string | null;
}

function parseDecls(body: string): Record<string, string> {
  const out: Record<string, string> = {};
  for (const part of body.split(';')) {
    const i = part.indexOf(':');
    if (i === -1) continue;
    const name = part.slice(0, i).trim().toLowerCase();
    const value = part.slice(i + 1).trim().replace(/\s+/g, ' ');
    if (name) out[name] = value;
  }
  return out;
}

function parseRules(css: string, media: string | null = null, out: Rule[] = []): Rule[] {
  let i = 0;
  while (i < css.length) {
    const open = css.indexOf('{', i);
    if (open === -1) break;
    const prelude = css.slice(i, open).trim().replace(/\s+/g, ' ');
    let depth = 1;
    let j = open + 1;
    while (j < css.length && depth > 0) {
      if (css[j] === '{') depth += 1;
      else if (css[j] === '}') depth -= 1;
      j += 1;
    }
    const body = css.slice(open + 1, j - 1);
    if (/^@media\b/i.test(prelude)) {
      parseRules(body, prelude, out);
    } else if (!/^@/.test(prelude)) {
      out.push({ selector: prelude, decls: parseDecls(body), media });
    }
    i = j;
  }
  return out;
}

const RULES = parseRules(CSS);

/** 是不是触屏样式块：媒体条件整句相等（子串匹配会放过 `@media (hover: none) and (max-width: 0px)`） */
function isTouchMedia(media: string | null): boolean {
  return media === TOUCH_MEDIA;
}

function selectorParts(rule: Rule): string[] {
  return rule.selector.split(',').map((s) => s.trim().replace(/\s+/g, ' '));
}

function isPseudo(part: string): boolean {
  return /::?(after|before)\b/i.test(part);
}

function matchesClass(rule: Rule, cls: string): { base: boolean; pseudo: boolean } {
  let base = false;
  let pseudo = false;
  for (const part of selectorParts(rule)) {
    if (part === cls) base = true;
    else if (part === `${cls}::after` || part === `${cls}:after` || part === `${cls}::before` || part === `${cls}:before`) {
      pseudo = true;
    }
  }
  return { base, pseudo };
}

function mergedDecls(mediaFilter: (media: string | null) => boolean, cls: string, pseudo: boolean): Record<string, string> {
  const out: Record<string, string> = {};
  for (const rule of RULES) {
    if (!mediaFilter(rule.media)) continue;
    const hit = matchesClass(rule, cls);
    if ((pseudo && hit.pseudo) || (!pseudo && hit.base)) Object.assign(out, rule.decls);
  }
  return out;
}

/** 解析单个 px 长度；`0` 记 0，其它单位/关键字直接判失败（避免悄悄算成 0 让断言假通过） */
function px(value: string | undefined, label: string): number {
  if (value === undefined) throw new Error(`缺少 ${label}`);
  const v = value.trim();
  if (v === '0') return 0;
  const m = /^(-?\d+(?:\.\d+)?)px$/.exec(v);
  if (!m) throw new Error(`${label} 不是 px 长度: ${JSON.stringify(v)}`);
  return Number(m[1]);
}

/** padding/margin/inset 简写 → 上/下两值 */
function edgesTB(shorthand: string, label: string): { top: number; bottom: number } {
  const parts = shorthand.trim().split(/\s+/);
  if (parts.length < 1 || parts.length > 4) throw new Error(`${label} 简写不合法: ${shorthand}`);
  const vals = parts.map((p) => px(p, `${label} 分量`));
  if (vals.length === 1) return { top: vals[0], bottom: vals[0] };
  if (vals.length === 2) return { top: vals[0], bottom: vals[0] };
  if (vals.length === 3) return { top: vals[0], bottom: vals[2] };
  return { top: vals[0], bottom: vals[2] };
}

function boxEdges(decls: Record<string, string>, prop: 'padding' | 'margin'): { top: number; bottom: number } {
  const shorthand = decls[prop];
  const topLong = decls[`${prop}-top`];
  const bottomLong = decls[`${prop}-bottom`];
  let top = 0;
  let bottom = 0;
  if (shorthand !== undefined) {
    const e = edgesTB(shorthand, prop);
    top = e.top;
    bottom = e.bottom;
  }
  if (topLong !== undefined) top = px(topLong, `${prop}-top`);
  if (bottomLong !== undefined) bottom = px(bottomLong, `${prop}-bottom`);
  return { top, bottom };
}

/** 伪元素 inset 扩展：负值向外扩，返回上下合计扩展量（正数） */
function pseudoExtension(pseudoDecls: Record<string, string>): number {
  const inset = pseudoDecls['inset'];
  if (inset === undefined) return 0;
  const e = edgesTB(inset, 'inset');
  let extra = 0;
  if (e.top < 0) extra += -e.top;
  if (e.bottom < 0) extra += -e.bottom;
  return extra;
}

function baseDecls(cls: string): Record<string, string> {
  return mergedDecls((m) => m === null, cls, false);
}

function touchBaseDecls(cls: string): Record<string, string> {
  return mergedDecls(isTouchMedia, cls, false);
}

function touchPseudoDecls(cls: string): Record<string, string> {
  return mergedDecls(isTouchMedia, cls, true);
}

/** 触屏上真正生效的样式 = 不带媒体条件的规则 + 触屏规则，按源码先后叠（同等特异性，后面的赢） */
function touchEffectiveDecls(cls: string): Record<string, string> {
  return mergedDecls((m) => m === null || isTouchMedia(m), cls, false);
}

function baseHeight(cls: string): number {
  const decls = baseDecls(cls);
  const pad = boxEdges(decls, 'padding');
  return px(decls['line-height'], `${cls} line-height`) + pad.top + pad.bottom;
}

function touchMetrics(cls: string): { heatHeight: number; flowHeight: number } {
  const base = baseHeight(cls);
  const merged = touchEffectiveDecls(cls);
  const pad = boxEdges(merged, 'padding');
  const margin = boxEdges(merged, 'margin');
  const line = px(merged['line-height'], `${cls} line-height`);
  const flowHeight = line + pad.top + pad.bottom + margin.top + margin.bottom;
  const heatHeight = line + pad.top + pad.bottom + pseudoExtension(touchPseudoDecls(cls));
  return { heatHeight, flowHeight };
}

describe('ComposerFolderBar.vue 触屏点按热区（@media (hover: none)）守卫', () => {
  it('触屏样式块存在，媒体条件恰好是 @media (hover: none) 一句（追加任何别的条件都算改坏）', () => {
    const touchRules = RULES.filter((r) => isTouchMedia(r.media));
    expect(touchRules.length, '解析不到 @media (hover: none) 里的任何规则').toBeGreaterThan(0);
    // 带 hover 条件的媒体块必须就是这一句：`and (max-width: 0px)` 让规则永不生效，`, (max-width: 640px)` 让它在窄屏鼠标设备上也生效
    const hoverMedias = RULES.map((r) => r.media).filter((m): m is string => !!m && /hover/i.test(m));
    expect(hoverMedias.length, '找不到带 hover 条件的媒体块').toBeGreaterThan(0);
    for (const m of hoverMedias) {
      expect(m, '带 hover 条件的媒体块不是原样的 @media (hover: none)').toBe(TOUCH_MEDIA);
    }
  });

  it.each(CONTROLS)('触屏块覆盖 %s 选择器', (cls) => {
    const decls = touchBaseDecls(cls);
    expect(Object.keys(decls).length, `@media (hover: none) 里没有 ${cls} 的规则`).toBeGreaterThan(0);
  });

  it.each(CONTROLS)('%s 触屏上真正生效的样式带 position: relative + z-index: 2（下半截热区要压过下方的 .box，不然点不到）', (cls) => {
    const decls = touchEffectiveDecls(cls);
    expect(decls.position, `${cls} 触屏上的 position`).toBe('relative');
    expect(decls['z-index'], `${cls} 触屏上的 z-index`).toBe('2');
  });

  it.each(CONTROLS)('%s 触屏热区高度 ≥ 44px 且占位高度不变（不改布局）', (cls) => {
    const base = baseHeight(cls);
    const { heatHeight, flowHeight } = touchMetrics(cls);
    expect(heatHeight, `${cls} 触屏热区高度 ${heatHeight}px < ${MIN_TOUCH_HEIGHT}px`).toBeGreaterThanOrEqual(
      MIN_TOUCH_HEIGHT
    );
    expect(flowHeight, `${cls} 触屏占位高度 ${flowHeight}px 与基础 ${base}px 不一致`).toBe(base);
  });

  it('非触屏基础规则保持原值（.cfb-trigger: padding 2px 4px + line-height 20px）', () => {
    const trigger = baseDecls('.cfb-trigger');
    expect(trigger['padding']).toBe('2px 4px');
    expect(trigger['line-height']).toBe('20px');
  });

  it('非触屏基础规则保持原值（.cfb-retry / .cfb-view / .cfb-restore: padding 0 + line-height 20px）', () => {
    for (const cls of ['.cfb-retry', '.cfb-view', '.cfb-restore']) {
      const decls = baseDecls(cls);
      expect(decls['padding'], `${cls} 基础 padding`).toBe('0');
      expect(decls['line-height'], `${cls} 基础 line-height`).toBe('20px');
    }
  });
});
