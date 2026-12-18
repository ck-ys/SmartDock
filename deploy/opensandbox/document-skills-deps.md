# 文档技能沙箱依赖（Q14，2026-12-16）

`ruoyi-assistant` 的 classpath `skills/{docx,pdf,pptx,xlsx}` 与配套脚本
`resources/scripts/zcode_libreoffice.py` 需要以下系统/语言依赖。请在基础镜像构建阶段预装，
**不要在会话运行期联网安装**；本次仅落说明，不构建镜像。

| 类别 | 依赖 |
|------|------|
| Python | Python 3；`python-docx`、`python-pptx`、`openpyxl`、`pypdf`、`pdfplumber`、`reportlab`、`PyMuPDF`、`pikepdf`、`markitdown`（PPT 读取可选） |
| Node | Node.js；`docx`、`pptxgenjs`（按技能脚本引用） |
| 转换 | LibreOffice（`soffice`，headless 可用）；Pandoc；Poppler（`pdftoppm`、`pdftotext`、`pdfimages`、`pdfinfo`）；`qpdf` |
| 字体 | 中文字体（Noto CJK / 思源黑体等），防止中文文档渲染缺字 |
| 可选（按需，不默认装） | Playwright/Chromium（HTML→PDF/海报）、Tectonic（LaTeX→PDF）；体积大，首次使用前须经用户确认 |

技能自身依赖的脚本检查入口：`zcode_libreoffice.py check`、`env_setup/env_check.sh`、
`pdf/scripts/pdf.py env.check`。预装中文镜像时注意字体与包路径在 headless 用户下可读。

4 个查看器（`docx-viewer` / `pdf-viewer` / `pptx-viewer` / `xlsx-viewer`）依赖桌面侧栏宿主，
本部署不安装、镜像不配置；技能库以 `status=unported` 标灰。
许可证标注冲突（plugin.json Apache-2.0 vs SKILL.md Proprietary vs LICENSE.txt Apache-2.0）
见 `backend/ruoyi-modules/ruoyi-assistant/src/main/resources/skills/DOCUMENT-SKILLS-NOTICE.md`。
