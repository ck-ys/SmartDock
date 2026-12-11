# 架构图源文件

`docs/images/` 里的 9 张架构图（`panorama` + 8 张 Mermaid 图，各带 `-dark` 版）由这里的源文件生成。
README、`docs/architecture.md` 等只引用生成后的 SVG，不直接引用 `.mmd`。

## 为什么导出后还要「扁平化」

Gitee 的 raw 文件服务会把**带 `<style>` / `<foreignObject>` 的 SVG** 按 `text/plain` 返回
（2026-12-11 实测：同样的 `.svg`，Mermaid 导出 = `text/plain`，手绘 = `image/svg+xml`）。
浏览器在 `<img>` 里拿到 `text/plain` 就不显示，README 里会出现灰色占位图。

所以 `build.mjs` 在 mmdc 导出后会调用 `flatten-svg.mjs`：

1. 用 Chrome 算出每个元素的实际样式，写成 `fill` / `stroke` / `font-*` 等 SVG 属性；
2. 删掉 `<style>`、`<foreignObject>`、空 `style`，补显式 `width` / `height` 与背景矩形。

代价：Mermaid 的 CSS 投影（neo 外观的 drop-shadow）会被去掉，图面变平。**不要为了投影把 `<style>` 加回来**，
那会让 Gitee 再次显示灰色占位图。扁平化后的文件会变大（单张约 3.3–6.2 倍；16 个文件合计约 360KB → 1.65MB，约 4.7 倍），这是预期的。

## 构建

需要 Node ≥ 20.19 与本机 Chrome。

```bash
cd docs/diagrams-src
npm install
cp puppeteer.json.example puppeteer.json   # 把 executablePath 改成你本机 Chrome
node build.mjs
```

然后回到仓库根跑门禁：

```bash
node scripts/check-readme-visuals.mjs
```

门禁会检查 README 引用的 SVG 没有 `<style>` / `<foreignObject>` / `<script>`，并且有显式 `width`/`height`；
以后谁把 Mermaid 原样导出覆盖回去，这条会直接变红。

## 加一张新图

1. 在本目录新增 `xxx.mmd`（Mermaid flowchart；标签用 `["文字<br/>第二行"]`）。
2. 跑 `node build.mjs`，会生成 `docs/images/xxx.svg` 与 `xxx-dark.svg`。
3. 在 README 用 `<picture>` + `<source media="(prefers-color-scheme: dark)" srcset="...-dark.svg">` 引用；
   `docs/diagrams.html` 加一张卡（`data-w` / `data-h` 填导出后的 viewBox 宽高取整）。
4. 跑 `node scripts/check-readme-visuals.mjs`。

## 明暗主题

- `theme-light.json` / `theme-dark.json`：同一份 `.mmd` 只换主题配置；
- 根级 `htmlLabels: false`（图表配置里也写一份）是必须的：它让标签用 `<text>` 而不是 `<foreignObject>`，
  否则扁平化后仍可能被 Gitee 判成 HTML；
- 只给「珊瑚色扩展点」和「虚线」用 `classDef`，其余颜色全部交给主题变量，暗色才不会串色。

## 全景图

`panorama.svg` 是手排的（Mermaid 的自动布局在这种「上接入 / 中双引擎 / 下底座」结构上会把箭头压在一起），
由 `build-panorama.mjs` 用同一份坐标输出明暗两版，不需要扁平化。
