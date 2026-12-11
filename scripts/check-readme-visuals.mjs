#!/usr/bin/env node
/**
 * README 插图与锚点门禁（无依赖，Node >= 20）
 *
 * 校验三份对外页面：README.md、README.en.md、docs/diagrams.html
 *   1. 引用的本地图片都存在；<picture> 的明暗两版都在，且暗版指向 -dark.svg
 *   2. 每张图都有非空 alt
 *   3. 站内锚点都能落到对应标题 / id 上；相对链接指向的文件存在
 *   4. <details>/<summary> 成对闭合
 *
 * 用法：node scripts/check-readme-visuals.mjs   （在仓库根执行）
 * 退出码：0 = 全过；1 = 有失败项（逐条打印 文件: 问题）
 */
import { existsSync, readFileSync } from "node:fs";
import { dirname, join, normalize, resolve, sep } from "node:path";
import { fileURLToPath } from "node:url";

const root = resolve(dirname(fileURLToPath(import.meta.url)), "..");
const failures = [];
const stats = { localImages: 0, pictureBlocks: 0, anchors: 0, fileLinks: 0, details: 0, svgs: 0 };

const fail = (file, msg) => failures.push(`${file}: ${msg}`);
const read = (rel) => readFileSync(join(root, rel), "utf8");

/** GitHub 风格标题 slug：去标签/反引号，小写，去标点，空格转 - */
function slugify(text) {
  return text
    .replace(/<[^>]*>/g, "")
    .replace(/`/g, "")
    .toLowerCase()
    .replace(/[^\p{L}\p{N}\p{M}_\- ]/gu, "")
    .trim()
    .replace(/\s+/g, "-");
}

/** Markdown 标题集合（跳过代码围栏内的伪标题） */
function mdHeadings(md) {
  const out = new Set();
  let fence = false;
  for (const line of md.split(/\r?\n/)) {
    if (/^\s*(```|~~~)/.test(line)) {
      fence = !fence;
      continue;
    }
    if (fence) continue;
    const m = /^(#{1,6})\s+(.+?)\s*#*\s*$/.exec(line);
    if (m) out.add(slugify(m[2]));
  }
  return out;
}

/** HTML 文件里的 id 集合 */
function htmlIds(html) {
  const out = new Set();
  for (const m of html.matchAll(/\bid="([^"]+)"/g)) out.add(m[1]);
  return out;
}

const isExternal = (url) => /^(?:[a-z][a-z0-9+.-]*:|\/\/)/i.test(url);
const isImage = (path) => /\.(?:svg|png|jpe?g|gif|webp|avif)$/i.test(path);
const stripFragment = (url) => url.replace(/#.*$/, "");

/** 解析相对链接到仓库内的绝对路径；越出仓库返回 null */
function resolveLocal(file, url) {
  const target = normalize(join(dirname(join(root, file)), stripFragment(url)));
  return target.startsWith(root + sep) ? target : null;
}

const cache = new Map();
const anchorsOf = (abs) => {
  if (!cache.has(abs)) {
    if (!existsSync(abs)) return null;
    const text = readFileSync(abs, "utf8");
    cache.set(abs, abs.endsWith(".html") ? { ids: htmlIds(text), slugs: null } : { ids: new Set(), slugs: mdHeadings(text) });
  }
  return cache.get(abs);
};

function checkLink(file, url) {
  const hash = url.includes("#") ? url.slice(url.indexOf("#") + 1) : "";
  const bare = stripFragment(url);
  if (bare) {
    if (isExternal(bare)) return;
    const abs = resolveLocal(file, bare);
    if (!abs) return fail(file, `链接越出仓库：${url}`);
    if (!existsSync(abs)) return fail(file, `链接目标不存在：${url}`);
    stats.fileLinks++;
    if (!hash) return;
    const map = anchorsOf(abs);
    const pool = abs.endsWith(".html") ? map.ids : map.slugs;
    if (!pool || !pool.has(decodeURIComponent(hash))) {
      return fail(file, `跨文件锚点不存在：${url}`);
    }
    stats.anchors++;
    return;
  }
  // 同文件锚点
  if (!hash) return;
  const text = read(file);
  const pool = file.endsWith(".html") ? htmlIds(text) : mdHeadings(text);
  if (!pool.has(decodeURIComponent(hash))) return fail(file, `站内锚点不存在：#${hash}`);
  stats.anchors++;
}

function checkImages(file, text) {
  const seen = new Set();
  const svgChecked = new Set();
  const local = (src) => {
    if (!src || isExternal(src) || src.startsWith("data:")) return;
    stats.localImages++;
    const abs = resolveLocal(file, src);
    if (!abs) return fail(file, `图片越出仓库：${src}`);
    if (!existsSync(abs)) return fail(file, `图片不存在：${src}`);
    // Gitee 的 raw 服务对带 <style> / <foreignObject> / <script> 的 SVG 返回 text/plain，
    // <img> 里就是灰色占位图。构建脚本会把这些扁平化掉（docs/diagrams-src/README.md）。
    if (/\.svg$/i.test(src) && !svgChecked.has(abs)) {
      svgChecked.add(abs);
      stats.svgs++;
      const svg = readFileSync(abs, "utf8");
      if (/<style[\s>]|<foreignObject[\s>]|<script[\s>]/i.test(svg)) {
        fail(file, `SVG 含 Gitee 不认的标签（<style>/<foreignObject>/<script>）：${src}`);
      }
      if (!/^<svg[^>]*\bwidth="\d+"/i.test(svg)) {
        fail(file, `SVG 缺显式 width，Gitee 可能不显示：${src}`);
      }
    }
    seen.add(src);
  };
  const altOk = (alt, src) => {
    if (!alt || !alt.trim()) fail(file, `图片缺 alt：${src}`);
  };

  for (const m of text.matchAll(/<img\b[^>]*>/gi)) {
    const tag = m[0];
    const src = /\bsrc="([^"]*)"/i.exec(tag)?.[1] ?? "";
    const alt = /\balt="([^"]*)"/i.exec(tag)?.[1] ?? "";
    altOk(alt, src);
    if (alt && /^(?:image|图片|screenshot|logo)$/i.test(alt.trim())) fail(file, `alt 是占位词：${src}`);
    local(src);
  }
  for (const m of text.matchAll(/<source\b[^>]*>/gi)) {
    const srcset = /\bsrcset="([^"]*)"/i.exec(m[0])?.[1] ?? "";
    local(srcset.split(/[\s,]/)[0]);
  }
  for (const m of text.matchAll(/!\[([^\]]*)\]\(([^)\s]+)(?:\s+"[^"]*")?\)/g)) {
    altOk(m[1], m[2]);
    local(m[2]);
  }

  // <picture>：各一块，必须明暗两版，且暗版是同一张图的 -dark.svg
  for (const m of text.matchAll(/<picture\b[\s\S]*?<\/picture>/gi)) {
    stats.pictureBlocks++;
    const block = m[0];
    const src = /\bsrc="([^"]+)"/i.exec(block)?.[1] ?? "";
    const dark = /<source\b[^>]*media="\(prefers-color-scheme: dark\)"[^>]*srcset="([^"]+)"/i.exec(block)?.[1] ?? "";
    if (!src) fail(file, "<picture> 缺少 <img src>");
    if (!dark) fail(file, `<picture> 缺少 dark source：${src}`);
    if (src && dark && dark !== src.replace(/\.svg$/i, "-dark.svg")) {
      fail(file, `dark source 对不上：${src} -> ${dark}`);
    }
    if (src && !existsSync(resolveLocal(file, src) ?? "")) fail(file, `<picture> 明版缺失：${src}`);
    if (dark && !existsSync(resolveLocal(file, dark) ?? "")) fail(file, `<picture> 暗版缺失：${dark}`);
  }
  return seen;
}

function checkFile(file) {
  const text = read(file);
  checkImages(file, text);

  // 链接：Markdown 与 HTML 两种写法
  for (const m of text.matchAll(/\[[^\]]*\]\(([^)\s]+)(?:\s+"[^"]*")?\)/g)) {
    const url = m[1];
    if (isImage(url)) continue; // 图片由 checkImages 管
    checkLink(file, url);
  }
  for (const m of text.matchAll(/<a\b[^>]*\bhref="([^"]+)"/gi)) checkLink(file, m[1]);

  // details/summary 成对
  if (file.endsWith(".md")) {
    const open = (text.match(/<details\b/gi) ?? []).length;
    const close = (text.match(/<\/details>/gi) ?? []).length;
    const sOpen = (text.match(/<summary\b/gi) ?? []).length;
    const sClose = (text.match(/<\/summary>/gi) ?? []).length;
    stats.details += open;
    if (open !== close) fail(file, `<details> 未成对：${open} 开 / ${close} 闭`);
    if (sOpen !== sClose) fail(file, `<summary> 未成对：${sOpen} 开 / ${sClose} 闭`);
    if (open !== sOpen) fail(file, `<details> 与 <summary> 数量不等：${open} / ${sOpen}`);
  }
}

const files = ["README.md", "README.en.md", "docs/diagrams.html"];
for (const file of files) {
  try {
    checkFile(file);
    console.log(`done  ${file}`);
  } catch (e) {
    fail(file, `读取/解析失败：${e.message}`);
  }
}

console.log(
  `\n统计：本地图片 ${stats.localImages} 处 · <picture> ${stats.pictureBlocks} 块 · 锚点 ${stats.anchors} 个 · 相对文件链接 ${stats.fileLinks} 个 · <details> ${stats.details} 个 · SVG ${stats.svgs} 个`,
);
if (failures.length) {
  console.error(`\nFAIL ${failures.length} 项：`);
  for (const f of failures) console.error(` - ${f}`);
  process.exit(1);
}
console.log("PASS：图片、明暗两版、alt、锚点、折叠标签全部通过。");
