# 文档技能来源与许可说明（Q8，2026-12-17）

本目录下 `docx/`、`pdf/`、`pptx/`、`xlsx/` 四个文档技能来自 Anthropic 官方开源仓库
（上游 README 原文称其 "open source (Apache 2.0)"）：

- 来源仓库：`github.com/anthropics/skills`
- 来源提交：`c82f95bc9d46711013adb11f692bcd915f559ce0`
- 源路径：`skills/docx`、`skills/pdf`、`skills/pptx`、`skills/xlsx`

## 许可证与署名

- 四个技能均为 **Apache License 2.0**。
- 每个技能目录自带 `LICENSE.txt`（Apache License 2.0 全文，原始文件逐字保留，未改动；
  版权归属照原文件）。四份 `LICENSE.txt` md5 相同，随包保留。
- 上游 README 声明：这四个文档技能为演示与教育用途（"provided for demonstration and
  educational purposes only"），Claude 实际行为可能与其不同。
- **是否修改过**：本仓接入时未修改任何源文件——184 个文件（docx 61 / pdf 12 / pptx 58 /
  xlsx 53）均按来源提交的 git blob sha 校验一致。若以后需要修改，须按 Apache-2.0 要求在
  被修改的文件上注明已修改。

## 技能结构（对照旧 ZCode 四技能）

每个技能是 `LICENSE.txt` + `SKILL.md` + `scripts/`（pdf 另有 `FORMS.md` / `REFERENCE.md`），
不再包含 ZCode 特有的 `zcode-python` / `zcode_libreoffice.py` / 4 个桌面查看器（docx-viewer 等）；
`SKILL.md` frontmatter 为 `name` / `description` / `license: Complete terms in LICENSE.txt`。

## 运行依赖（生产沙箱镜像需预装）

离线冒烟在 12 的 `smartdock-tools:1.0` 临时容器（Debian 13 / Python 3.12 / Node 20 / LibreOffice /
pandoc / poppler）实测，4/4 通过，证据见主仓
`.workshop/evidence/20261217-three-boards/q8-doc-skills-smoke.md`。实际用到的依赖：

- docx：Python `python-docx`、LibreOffice（`scripts/office/soffice.py` 转换 PDF）、`pypdf`（读回）；SKILL.md 另列 Node `docx`（npm）、pandoc、Poppler、zip
- pdf：Python `pypdf`、`pdfplumber`、`reportlab`；可选 OCR 及 poppler/qpdf/pdftk
- pptx：Python `python-pptx`、`Pillow`、`defusedxml`、`lxml`、LibreOffice（`scripts/slide_text.py`、`scripts/office/validate.py`、`scripts/office/soffice.py`）；SKILL.md 另列 Node `pptxgenjs`（npm）、Poppler
- xlsx：Python `openpyxl`、`pandas`、`markitdown`、LibreOffice（`scripts/recalc.py` 公式重算）

实验容器里额外 `pip install` 了 `pypdf pdfplumber reportlab defusedxml` 才跑通；生产工具镜像需在
构建期预装上述包（与拍板「生产镜像预装而非运行期联网下载」一致）。

## 运行环境与可用性口径

四个文档技能都带脚本，**必须由运行环境（沙箱）执行**：没有沙箱 / 运行环境未就绪时，
四个技能一律在本仓技能目录与详情接口标灰 `available=false`、
`disabledReason="需要运行环境（管理员开启运行环境并检测通过后才可用）"`，并回退
`doc_toolbox` 的 6 个固定动作（纯提示词降级）。运行环境就绪后，按逐类冒烟结果：
4 类实测通过 → 四类启用；以后某类实测未通过则该类标灰并写明原因（不宣称四类完整可用）。

## 历史备注

Q14（2026-12-16）曾把 ZCode 官方插件四技能按原目录复制进本目录，存在许可证标注冲突
（源插件清单 Apache-2.0、SKILL.md frontmatter 标 Proprietary、随附 LICENSE.txt 为
Apache-2.0 Copyright 2026 Z.ai），且在有沙箱时也跑不起来（沙箱执行层三处未通）。
Q8（2026-12-17 用户拍板 Q8-2）已把四个目录整体切换为 Claude 官方四技能；旧 ZCode 副本
及旧说明不再作为现状保留，历史过程见 git 历史。
