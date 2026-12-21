# 架构图源文件

`docs/images/` 里有两套架构图，源文件都在这：

- **正式图（5 张 PNG，README 现在用的是这套）**：`architecture-system`、`capability-map`、`request-flow`、`project-tree`、`sandbox-scenario`，由 `formal/*.html` + `poster.css` 经 `build-formal.mjs` 用 Chrome 无头截图（2x）导出。
- **SVG 图（9 张，各带 `-dark` 版）**：`panorama` 手排 + 8 张 Mermaid 图，由 `build.mjs` 生成，仍保留在 `docs/diagrams.html` 图册里（旧 `sandbox-flow` 不再被图册引用，准确版以 `sandbox-scenario.png` 为准）。

README、`docs/architecture.md` 等只引用生成后的图片，不直接引用 `.mmd` 或 `formal/*.html`。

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


## 正式图（PNG，2x）

`formal/` 下每张图是一份手排 HTML（共用 `formal/poster.css`），由 `build-formal.mjs` 截图到 `docs/images/<name>.png`（1440px 逻辑宽度，2x 输出 2880px 宽）：

| 文件 | 输出 | 内容 |
|---|---|---|
| `formal/architecture-system.html` | `docs/images/architecture-system.png` | 系统架构：入口 → 前端 → 后端组合根 → 数据与外部；底部端口 / 连接类型 / 组件说明 |
| `formal/capability-map.html` | `docs/images/capability-map.png` | 能力全景与技术生态：双引擎分层能力 + 平台基线 + 外部生态 |
| `formal/request-flow.html` | `docs/images/request-flow.png` | 智能体请求链路：鉴权装配、六层模型装饰器、ReAct 工具循环与确认卡、AGUI/SSE 回放与落账 |
| `formal/project-tree.html` | `docs/images/project-tree.png` | 项目结构目录树与每行职责短注、依赖铁律 |
| `formal/sandbox-scenario.html` | `docs/images/sandbox-scenario.png` | 跑脚本沙箱场景：四步流程、两条路线隔离差异、默认关闭与强隔离免责 |

```bash
cd docs/diagrams-src
# puppeteer.json 复用 build.mjs 的那份；也可用环境变量指定：
PUPPETEER_CONFIG=./puppeteer.json node build-formal.mjs
# 只重渲染一张：
node build-formal.mjs request-flow
```

- 输出是 PNG，不经过 Gitee 的 SVG 白名单，可以直接在 README 用 `<img>` 引用；README 外层套 `<a href="...png">` 点击看原图。
- 字体按 `Segoe UI / Microsoft YaHei` 排版；换机器重渲染时如缺中文字体会回退，版式不会崩但字形会变，建议在 Windows 上重渲染并原生读图复核。
- `docs/images/opensandbox-logo.svg` 是开源项目 [OpenSandbox](https://github.com/opensandbox-group/OpenSandbox) 的官方标志（Apache-2.0），用于 README / 沙箱海报 / 沙箱文档署名；不要改色或裁剪。
- 改图只动 `formal/*.html` 与 `formal/poster.css`，不要直接改 PNG；改完把新 PNG 一起提交，并跑 README 视觉门禁与 1440 / 390 渲染验收。
