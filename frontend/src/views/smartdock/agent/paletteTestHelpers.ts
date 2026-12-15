/**
 * 色板静态守卫共用的小工具（agentSubpagePalette.test.ts / agentWorkspaceContrast.test.ts）。
 * 只读源码、纯函数：取规则块、取变量值、算 WCAG 对比度。node 环境没有浏览器对象，量不到计算样式，
 * 所以这里一律读源码里的声明；真机计算样式另由 .workshop 里的量测脚本负责。
 */

/** 把一段范围换成等长的空白（换行保留）：下标与原文件一一对上，报出来的行号才是原文件的行号。 */
export function blankOut(text: string, start: number, end: number): string {
  return text.slice(0, start) + text.slice(start, end).replace(/[^\n]/g, ' ') + text.slice(end);
}

/** 去掉注释：注释换成等长空白（换行保留），行号不漂。注释里留一条旧声明不算数。 */
export function stripComments(text: string): string {
  return text
    .replace(/<!--[\s\S]*?-->/g, (m) => m.replace(/[^\n]/g, ' '))
    .replace(/\/\*[\s\S]*?\*\//g, (m) => m.replace(/[^\n]/g, ' '));
}

/** 取选择器 head 对应的单层规则块（色板这几块里没有嵌套花括号）。先去注释：注释里留一条旧声明不算数。 */
export function ruleBlock(src: string, head: string): string {
  const clean = stripComments(src);
  const at = clean.indexOf(head);
  if (at < 0) throw new Error(`找不到规则块：${head}`);
  const open = clean.indexOf('{', at);
  const close = clean.indexOf('}', open);
  return clean.slice(open + 1, close);
}

/** 规则块里某个变量的六位 hex 值；同一块里声明多次时取**最后一条**（浏览器就是这么算的）。
 *  变量名前必须是行首或空白，免得 --text 命中 --app-text 的尾巴。 */
export function decl(css: string, name: string): string {
  const hits = [...css.matchAll(new RegExp(`(?:^|\\s)${name}\\s*:\\s*(#[0-9a-fA-F]{6})\\s*;`, 'g'))];
  if (!hits.length) throw new Error(`这个规则块里没有六位 hex 的 ${name}`);
  return hits[hits.length - 1][1];
}

/** 取变量最终色值（六位 hex）。值写的是 var(--x) 就在同一块里继续解；这个块里没写（值在别的文件）就退回该块的卡片底。
 *  同一块里声明多次时同样取最后一条（多审回修第三批：块尾再声明一次就能把对比度改回去，守卫必须按浏览器口径读）。 */
export function colorOf(css: string, name: string): string {
  const hits = [...css.matchAll(new RegExp(`(?:^|\\s)${name}\\s*:\\s*([^;]+);`, 'g'))];
  if (!hits.length) return decl(css, '--app-surface');
  const value = hits[hits.length - 1][1].trim();
  if (/^#[0-9a-fA-F]{6}$/.test(value)) return value;
  const ref = /^var\((--[a-z0-9-]+)\)$/.exec(value);
  return ref ? colorOf(css, ref[1]) : decl(css, '--app-surface');
}

/** WCAG 相对亮度与对比度（与真机量测脚本 wp3-shots.js 同一公式）。 */
export function luminance(hex: string): number {
  const [r, g, b] = [1, 3, 5].map((i) => {
    const v = parseInt(hex.slice(i, i + 2), 16) / 255;
    return v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4;
  });
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

export function contrast(fg: string, bg: string): number {
  const a = luminance(fg);
  const b = luminance(bg);
  return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
}

/** 文本下标 → 行号（1 起）。 */
export function lineOf(text: string, idx: number): number {
  let n = 1;
  for (let i = 0; i < idx && i < text.length; i++) if (text[i] === '\n') n++;
  return n;
}

export interface TintTextHit {
  selector: string;
  offset: number;
}

export interface CssRule {
  /** 完整选择器（SCSS 的 & 已按父选择器展开） */
  selector: string;
  /** 这条规则自己的声明（去掉嵌套子块） */
  body: string;
  /** 规则头在传入文本里的下标 */
  offset: number;
}

/**
 * 把一段（已去注释的）样式拆成规则列表，支持 SCSS 嵌套（&.on / .n 子块）。
 * 给「同一类写法一处都不许有」「媒体查询里的规则要真在查询内」这类守卫用。
 */
export function walkRules(css: string, parent = '', base = 0): CssRule[] {
  const out: CssRule[] = [];
  let pos = 0;
  while (pos < css.length) {
    const open = css.indexOf('{', pos);
    if (open < 0) break;
    const selector = css.slice(pos, open).trim();
    let depth = 1;
    let j = open + 1;
    while (j < css.length && depth > 0) {
      if (css[j] === '{') depth++;
      else if (css[j] === '}') depth--;
      j++;
    }
    const body = css.slice(open + 1, j - 1);
    // 自己的声明 = 去掉嵌套子块后的部分
    let own = '';
    let lastCut = 0;
    let d = 0;
    for (let k = 0; k < body.length; k++) {
      if (body[k] === '{') {
        if (d === 0) own += body.slice(lastCut, k);
        d++;
      } else if (body[k] === '}') {
        d--;
        if (d === 0) lastCut = k + 1;
      }
    }
    own += body.slice(lastCut);
    const full = selector.includes('&') && parent ? selector.replace(/&/g, parent) : parent ? `${parent} ${selector}` : selector;
    if (!selector.startsWith('@')) out.push({ selector: full.replace(/\s+/g, ' '), body: own, offset: base + pos });
    // 下钻嵌套子块（偏移累加回原文）
    let s = 0;
    let dd = 0;
    for (let i = 0; i < body.length; i++) {
      if (body[i] === '{') {
        if (dd === 0) s = i;
        dd++;
      } else if (body[i] === '}') {
        dd--;
        if (dd === 0) out.push(...walkRules(body.slice(s, i + 1), full, base + open + 1 + s));
      }
    }
    pos = j;
  }
  return out;
}

/**
 * 找「主色字直接压在主色浅底上」的规则块（多审回修第三批，2026-12-14）：
 * 同一个块里既写 `background: var(--el-color-primary-light-N)` 又写 `color: var(--el-color-primary)`。
 * 这类组合在亮色下只有 4.0 ~ 4.4:1（主色压自己的浅底），四套主题都不过 4.5；选中态应改用
 * `color-mix(in srgb, var(--el-color-primary) 82%, var(--el-text-color-primary))`。
 */
export function findPrimaryOnTint(css: string): TintTextHit[] {
  return walkRules(css)
    .filter(
      (r) =>
        /background(?:-color)?:\s*var\(--el-color-primary-(?:light-[3-9]|dark-2)\)\s*;/.test(r.body) &&
        /(?:^|[\s;])color:\s*var\(--el-color-primary\)\s*;/.test(r.body)
    )
    .map((r) => ({ selector: r.selector, offset: r.offset }));
}

/** 取 `@media <query>` 规则块的括号体（支持查询串里带空格/冒号）；找不到抛错。 */
export function mediaBlock(css: string, query: string): string {
  const at = css.indexOf(`@media ${query}`);
  if (at < 0) throw new Error(`找不到 @media ${query}`);
  const open = css.indexOf('{', at);
  let depth = 1;
  let j = open + 1;
  while (j < css.length && depth > 0) {
    if (css[j] === '{') depth++;
    else if (css[j] === '}') depth--;
    j++;
  }
  return css.slice(open + 1, j - 1);
}
