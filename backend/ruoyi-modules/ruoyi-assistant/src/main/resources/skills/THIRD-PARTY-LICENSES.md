# 通用技能来源与许可（THIRD-PARTY-LICENSES）

本目录下 16 个通用工作方法技能来自以下四个开源仓库（均 MIT 许可）。来源快照日期：2026-12-23。
上游原文件路径均相对各仓库根目录；技能正文尽量保留上游原文，frontmatter 按 SmartDock 技能格式重写
（name / description / version / displayName / minRole / license），并增补中文说明与必要的平台适配说明。
上游的可选脚本、hooks、MCP 声明未收录；仅复制正文与说明性 Markdown 参考文件。

| 技能 | 上游仓库 | 上游路径 | commit | 许可 | 处理方式 |
|---|---|---|---|---|---|
| `brainstorming` | `obra/superpowers` | `skills/brainstorming/SKILL.md` | `522986dabe61efd8bee711a6ffe30df679cf6195` | MIT | 正文逐字（仅把 superpowers: 前缀技能名归一 + frontmatter 重写 + 适配说明） |
| `writing-plans` | `obra/superpowers` | `skills/writing-plans/SKILL.md` | `522986dabe61efd8bee711a6ffe30df679cf6195` | MIT | 正文逐字（仅把 superpowers: 前缀技能名归一 + frontmatter 重写 + 适配说明） |
| `executing-plans` | `obra/superpowers` | `skills/executing-plans/SKILL.md` | `522986dabe61efd8bee711a6ffe30df679cf6195` | MIT | 正文逐字（仅把 superpowers: 前缀技能名归一 + frontmatter 重写 + 适配说明） |
| `systematic-debugging` | `obra/superpowers` | `skills/systematic-debugging/SKILL.md` | `522986dabe61efd8bee711a6ffe30df679cf6195` | MIT | 正文逐字（仅把 superpowers: 前缀技能名归一 + frontmatter 重写 + 适配说明） |
| `verification-before-completion` | `obra/superpowers` | `skills/verification-before-completion/SKILL.md` | `522986dabe61efd8bee711a6ffe30df679cf6195` | MIT | 正文逐字（仅把 superpowers: 前缀技能名归一 + frontmatter 重写 + 适配说明） |
| `requesting-code-review` | `obra/superpowers` | `skills/requesting-code-review/SKILL.md` | `522986dabe61efd8bee711a6ffe30df679cf6195` | MIT | 正文逐字（仅把 superpowers: 前缀技能名归一 + frontmatter 重写 + 适配说明） |
| `receiving-code-review` | `obra/superpowers` | `skills/receiving-code-review/SKILL.md` | `522986dabe61efd8bee711a6ffe30df679cf6195` | MIT | 正文逐字（仅把 superpowers: 前缀技能名归一 + frontmatter 重写 + 适配说明） |
| `writing-skills` | `obra/superpowers` | `skills/writing-skills/SKILL.md` | `522986dabe61efd8bee711a6ffe30df679cf6195` | MIT | 正文逐字（仅把 superpowers: 前缀技能名归一 + frontmatter 重写 + 适配说明） |
| `grill-me` | `mattpocock/skills` | `skills/productivity/grill-me/SKILL.md` | `6634aff3416b6cd9cc6ac825ab68349096ff35eb` | MIT | 按上游方法重写为自包含中文版（上游为 Skill 工具转发，未逐字复制） |
| `grilling` | `mattpocock/skills` | `skills/productivity/grilling/SKILL.md` | `6634aff3416b6cd9cc6ac825ab68349096ff35eb` | MIT | 正文逐字（frontmatter 重写 + 中文说明） |
| `grill-with-docs` | `mattpocock/skills` | `skills/engineering/grill-with-docs/SKILL.md` | `6634aff3416b6cd9cc6ac825ab68349096ff35eb` | MIT | 按上游方法重写为自包含中文版（上游为 Skill 工具转发，未逐字复制） |
| `codebase-design` | `mattpocock/skills` | `skills/engineering/codebase-design/SKILL.md` | `6634aff3416b6cd9cc6ac825ab68349096ff35eb` | MIT | 正文逐字（frontmatter 重写 + 中文说明） |
| `first-principles` | `awesome-skills/first-principles-skill` | `SKILL.md` | `5623c2fa7c5a6ab47eee0d308431437f52c6ff1e` | MIT | 正文逐字（frontmatter 重写；上游版本 v0.2.0 统一标为 1.0.0） |
| `thinking-pre-mortem` | `tjboudreaux/cc-thinking-skills` | `skills/thinking-pre-mortem/SKILL.md` | `7b8fece345dfaa11773be7152ccd194589cb5437` | MIT | 正文逐字（frontmatter 重写 + 中文说明） |
| `thinking-second-order` | `tjboudreaux/cc-thinking-skills` | `skills/thinking-second-order/SKILL.md` | `7b8fece345dfaa11773be7152ccd194589cb5437` | MIT | 正文逐字（frontmatter 重写 + 中文说明） |
| `thinking-socratic` | `tjboudreaux/cc-thinking-skills` | `skills/thinking-socratic/SKILL.md` | `7b8fece345dfaa11773be7152ccd194589cb5437` | MIT | 正文逐字（frontmatter 重写 + 中文说明） |

## 上游仓库 commit

- `https://github.com/obra/superpowers` @ `522986dabe61efd8bee711a6ffe30df679cf6195`
- `https://github.com/mattpocock/skills` @ `6634aff3416b6cd9cc6ac825ab68349096ff35eb`
- `https://github.com/awesome-skills/first-principles-skill` @ `5623c2fa7c5a6ab47eee0d308431437f52c6ff1e`
- `https://github.com/tjboudreaux/cc-thinking-skills` @ `7b8fece345dfaa11773be7152ccd194589cb5437`

## MIT 许可证原文

### obra/superpowers

```text
MIT License

Copyright (c) 2025 Jesse Vincent

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

### mattpocock/skills

```text
MIT License

Copyright (c) 2026 Matt Pocock

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

### awesome-skills/first-principles-skill

```text
MIT License

Copyright (c) 2024

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

### tjboudreaux/cc-thinking-skills

```text
MIT License

Copyright (c) 2025 TJ Boudreaux

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

