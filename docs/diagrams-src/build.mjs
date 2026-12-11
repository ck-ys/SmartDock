#!/usr/bin/env node
/**
 * 架构图构建脚本：docs/diagrams-src/*.mmd --(mermaid-cli)--> docs/images/*.svg
 * 明暗两版共用同一份 .mmd 源，只换 theme 配置；导出后由 scripts/check-readme-visuals.mjs 校验。
 *
 * 用法（需要 Node >= 20.19 与 mermaid-cli）：
 *   cd docs/diagrams-src
 *   npm i -g @mermaid-js/mermaid-cli     # 或 npx @mermaid-js/mermaid-cli
 *   node build.mjs
 */
import { execFileSync } from "node:child_process";
import { existsSync, mkdirSync, readdirSync, statSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const repo = resolve(here, "../..");
const out = join(repo, "docs/images");
const puppeteer = process.env.PUPPETEER_CONFIG || join(here, "puppeteer.json");
const bin = process.env.MMDC || "mmdc";

if (!existsSync(puppeteer)) {
  console.error(`缺少 ${puppeteer}：请复制 puppeteer.json.example 并指向本机 Chrome。`);
  process.exit(1);
}
mkdirSync(out, { recursive: true });

// 手排的全景图（同一布局输出明暗两版）
execFileSync(process.execPath, [join(here, "build-panorama.mjs")], { stdio: "inherit" });

const sources = readdirSync(here).filter((f) => f.endsWith(".mmd")).sort();
let failed = 0;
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
      console.log(`ok  ${name}${suffix}.svg  ${statSync(target).size} B`);
    } catch (e) {
      failed++;
      console.error(`FAIL ${name}${suffix}.svg`, e.message);
    }
  }
}
process.exit(failed ? 1 : 0);
