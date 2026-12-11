#!/usr/bin/env node
/**
 * 架构图构建脚本：docs/diagrams-src/*.mmd --(mermaid-cli)--> docs/images/*.svg
 * 明暗两版共用同一份 .mmd 源，只换 theme 配置；导出后再做一次扁平化（见 flatten-svg.mjs，
 * 不做的话 Gitee 会把带 <style> 的 SVG 当纯文本、README 显示灰色占位图）。
 *
 * 用法（需要 Node >= 20.19）：
 *   cd docs/diagrams-src
 *   npm install
 *   cp puppeteer.json.example puppeteer.json   # 改成你本机 Chrome 路径
 *   node build.mjs
 */
import { execFileSync } from "node:child_process";
import { existsSync, mkdirSync, readdirSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { flattenSvgFile, launchBrowser } from "./flatten-svg.mjs";

const here = dirname(fileURLToPath(import.meta.url));
const repo = resolve(here, "../..");
const out = join(repo, "docs/images");
const puppeteer = process.env.PUPPETEER_CONFIG || join(here, "puppeteer.json");
const localBin = join(here, "node_modules", ".bin", process.platform === "win32" ? "mmdc.cmd" : "mmdc");
const bin = process.env.MMDC || (existsSync(localBin) ? localBin : "mmdc");

if (!existsSync(puppeteer)) {
  console.error(`缺少 ${puppeteer}：请复制 puppeteer.json.example 并指向本机 Chrome。`);
  process.exit(1);
}
mkdirSync(out, { recursive: true });

// 手排的全景图（同一布局输出明暗两版）
execFileSync(process.execPath, [join(here, "build-panorama.mjs")], { stdio: "inherit" });

const sources = readdirSync(here).filter((f) => f.endsWith(".mmd")).sort();
let failed = 0;
let browser;
try {
  browser = await launchBrowser(puppeteer);
} catch (e) {
  console.error(`无法启动 Chrome（${puppeteer}）：${e.message}`);
  process.exit(1);
}
try {
  for (const file of sources) {
    const name = file.replace(/\.mmd$/, "");
    for (const [suffix, theme, bg] of [
      ["", "theme-light.json", "#ffffff"],
      ["-dark", "theme-dark.json", "#0b1220"],
    ]) {
      const target = join(out, `${name}${suffix}.svg`);
      try {
        execFileSync(bin, [
          "-i", join(here, file),
          "-o", target,
          "-p", puppeteer,
          "-b", bg,
          "-c", join(here, theme),
          "-q",
        ], { stdio: "inherit", shell: process.platform === "win32" });
        const size = await flattenSvgFile(browser, target);
        console.log(`ok  ${name}${suffix}.svg  ${size} B`);
      } catch (e) {
        failed++;
        console.error(`FAIL ${name}${suffix}.svg`, e.message);
      }
    }
  }
} finally {
  await browser.close();
}
process.exit(failed ? 1 : 0);
