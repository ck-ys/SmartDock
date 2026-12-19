#!/usr/bin/env node
/**
 * 正式架构图构建脚本：formal/*.html --(Chrome 无头截图, 2x)--> docs/images/<name>.png
 *
 * 与 Mermaid 版（build.mjs）并存：正式图用 HTML/CSS 精确排版、导出高分辨率 PNG，
 * README 直接以 <img> 引用 PNG（不依赖 Gitee 的 SVG 白名单）。
 *
 * 用法（需要 Node >= 20.19 与本机 Chrome）：
 *   cd docs/diagrams-src
 *   node build-formal.mjs                 # 需要 puppeteer.json 或 PUPPETEER_CONFIG
 *   node build-formal.mjs architecture-system
 */
import { existsSync, readdirSync, readFileSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";
import puppeteer from "puppeteer-core";

const here = dirname(fileURLToPath(import.meta.url));
const repo = resolve(here, "../..");
const formalDir = join(here, "formal");
const outDir = join(repo, "docs/images");

function resolveChromeConfig() {
  const candidates = [
    process.env.PUPPETEER_CONFIG,
    join(here, "puppeteer.json"),
    join(here, "puppeteer.json.example"),
  ].filter(Boolean);
  for (const file of candidates) {
    if (!existsSync(file)) continue;
    try {
      const conf = JSON.parse(readFileSync(file, "utf8"));
      if (conf.executablePath && existsSync(conf.executablePath)) return conf;
    } catch {
      // 继续尝试下一个
    }
  }
  const platformDefaults = {
    win32: [
      "C:/Program Files/Google/Chrome/Application/chrome.exe",
      "C:/Program Files (x86)/Google/Chrome/Application/chrome.exe",
      "C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe",
    ],
    darwin: ["/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"],
    linux: ["/usr/bin/google-chrome", "/usr/bin/chromium", "/usr/bin/chromium-browser"],
  };
  for (const p of platformDefaults[process.platform] ?? []) {
    if (existsSync(p)) return { executablePath: p, args: ["--no-sandbox"] };
  }
  return null;
}

const names = process.argv.slice(2);
const files = readdirSync(formalDir)
  .filter((f) => f.endsWith(".html"))
  .filter((f) => names.length === 0 || names.includes(f.replace(/\.html$/, "")))
  .sort();

if (files.length === 0) {
  console.error("没有找到要渲染的 formal/*.html");
  process.exit(1);
}

const conf = resolveChromeConfig();
if (!conf) {
  console.error("找不到 Chrome：复制 puppeteer.json.example 为 puppeteer.json 并把 executablePath 改成你本机的 Chrome。");
  process.exit(1);
}

const browser = await puppeteer.launch({
  executablePath: conf.executablePath,
  headless: true,
  args: conf.args ?? ["--no-sandbox"],
});

let failed = 0;
try {
  for (const file of files) {
    const name = file.replace(/\.html$/, "");
    const page = await browser.newPage();
    try {
      await page.setViewport({ width: 1500, height: 900, deviceScaleFactor: 2 });
      await page.goto(pathToFileURL(join(formalDir, file)).href, { waitUntil: "load" });
      await page.evaluate(() => document.fonts.ready);
      const target = join(outDir, `${name}.png`);
      await page.screenshot({ path: target, fullPage: true, type: "png" });
      console.log(`ok  ${name}.png`);
    } catch (e) {
      failed++;
      console.error(`FAIL ${name}`, e.message);
    } finally {
      await page.close();
    }
  }
} finally {
  await browser.close();
}
process.exit(failed ? 1 : 0);
