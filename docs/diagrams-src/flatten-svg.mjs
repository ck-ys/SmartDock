/**
 * 把 Mermaid 导出的 SVG 扁平化成「Gitee 也能直接显示」的静态 SVG。
 *
 * 背景：Gitee 的 raw 文件服务会把带 <style> / <foreignObject> 的 SVG 按 text/plain
 * 返回（2026-12-11 实测：同样的 .svg 后缀，Mermaid 导出 = text/plain，手绘 = image/svg+xml），
 * README 里就会变成灰色占位图。这里做两件事：
 *   1. 用浏览器算出每个元素的实际样式，写成 fill / stroke / font-* 等 SVG 属性；
 *   2. 删除 <style>、<foreignObject> 与空 style，补上显式 width/height 和背景矩形。
 * 代价：Mermaid 的 CSS 投影（neo 外观的 drop-shadow）会被去掉，图面变平；
 * 这是为了让图能显示，不要为了投影把 <style> 加回来。
 */
import { readFileSync, writeFileSync } from "node:fs";
import { pathToFileURL } from "node:url";
import puppeteer from "puppeteer-core";

export async function launchBrowser(configPath) {
  const conf = JSON.parse(readFileSync(configPath, "utf8"));
  if (!conf.executablePath) throw new Error(`${configPath} 缺少 executablePath`);
  return puppeteer.launch({
    executablePath: conf.executablePath,
    headless: true,
    args: conf.args ?? [],
  });
}

export async function flattenSvgFile(browser, file) {
  const page = await browser.newPage();
  try {
    await page.goto(pathToFileURL(file).href, { waitUntil: "load" });
    const svg = await page.evaluate(() => {
      const root = document.documentElement;
      if (!root || root.tagName.toLowerCase() !== "svg") throw new Error("不是 SVG 文件");
      const PROPS = [
        "fill", "fill-opacity", "stroke", "stroke-width", "stroke-dasharray",
        "stroke-dashoffset", "stroke-linecap", "stroke-linejoin", "stroke-opacity",
        "opacity", "font-family", "font-size", "font-weight", "font-style",
        "text-anchor", "dominant-baseline", "letter-spacing", "shape-rendering",
      ];
      const els = [root, ...root.querySelectorAll("*")];
      for (const el of els) {
        if (!(el instanceof SVGElement)) continue;
        const cs = getComputedStyle(el);
        for (const prop of PROPS) {
          const v = cs.getPropertyValue(prop);
          if (!v) continue;
          if (prop === "opacity" && v === "1") continue;
          if (prop === "fill-opacity" && v === "1") continue;
          if (prop === "stroke-opacity" && v === "1") continue;
          el.setAttribute(prop, v);
        }
        if (cs.display === "none") el.setAttribute("display", "none");
        if (cs.visibility !== "visible") el.setAttribute("visibility", cs.visibility);
        el.removeAttribute("style");
      }

      // 背景色原本在根元素的 style 里，改成最底层矩形
      const bg = getComputedStyle(root).backgroundColor;
      const vb = (root.getAttribute("viewBox") || "").split(/\s+/).map(Number);
      if (vb.length !== 4 || vb.some((n) => Number.isNaN(n))) throw new Error("viewBox 不合法");
      if (bg && bg !== "rgba(0, 0, 0, 0)" && bg !== "transparent") {
        const rect = document.createElementNS("http://www.w3.org/2000/svg", "rect");
        rect.setAttribute("x", vb[0]);
        rect.setAttribute("y", vb[1]);
        rect.setAttribute("width", vb[2]);
        rect.setAttribute("height", vb[3]);
        rect.setAttribute("fill", bg);
        root.insertBefore(rect, root.firstChild);
      }
      root.querySelectorAll("style,foreignObject,script").forEach((n) => n.remove());
      root.setAttribute("width", String(Math.round(vb[2])));
      root.setAttribute("height", String(Math.round(vb[3])));
      return new XMLSerializer().serializeToString(root);
    });
    if (/<style[\s>]|<foreignObject[\s>]|<script[\s>]/i.test(svg)) {
      throw new Error("扁平化后仍含 style / foreignObject / script");
    }
    if (!/^<svg[^>]*\bwidth="\d+"/i.test(svg)) throw new Error("扁平化后缺少显式 width");
    writeFileSync(file, svg, "utf8");
    return svg.length;
  } finally {
    await page.close();
  }
}
