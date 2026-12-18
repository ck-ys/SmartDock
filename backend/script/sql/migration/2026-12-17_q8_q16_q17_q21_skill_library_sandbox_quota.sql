-- 2026-12-17 Q8/Q16/Q17/Q21：技能库自助安装、技能安装态字段、沙箱资源参数、额度无限档
--
-- 与 baseline/01_schema.sql 同步；可重复执行（列/表/索引 IF NOT EXISTS、约束按名判存在）。
-- 说明：Q16 新表均带显式 tenant_id 条件，不用租户插件；Q17 全局行固定 000000。
--
-- 回滚（慎用，会丢已装技能/审批与沙箱配置）：
--   ALTER TABLE public.assistant_skill DROP COLUMN IF EXISTS has_scripts;
--   ALTER TABLE public.assistant_skill DROP COLUMN IF EXISTS installed_at;
--   ALTER TABLE public.assistant_skill DROP COLUMN IF EXISTS installed_by;
--   ALTER TABLE public.assistant_skill DROP COLUMN IF EXISTS sha256;
--   ALTER TABLE public.assistant_skill DROP COLUMN IF EXISTS version;
--   ALTER TABLE public.assistant_skill DROP COLUMN IF EXISTS source;
--   ALTER TABLE public.assistant_user_quota DROP COLUMN IF EXISTS unlimited_at;
--   ALTER TABLE public.assistant_user_quota DROP COLUMN IF EXISTS unlimited_by;
--   ALTER TABLE public.assistant_user_quota DROP COLUMN IF EXISTS unlimited;
--   DROP TABLE IF EXISTS public.assistant_sandbox_config;
--   DROP TABLE IF EXISTS public.assistant_skill_audit;
--   DROP TABLE IF EXISTS public.assistant_skill_install_request;
--   DROP TABLE IF EXISTS public.assistant_skill_self_install_policy;
--   DROP TABLE IF EXISTS public.assistant_skill_library_item;
--   DROP TABLE IF EXISTS public.assistant_skill_library_source;
--   DROP INDEX IF EXISTS public.idx_asst_skill_install_req_tenant_status;
-- Q16 种子行回滚（仅删本迁移内置种子，不动租户后续自装/导入数据）：
--   DELETE FROM public.assistant_skill_library_item
--    WHERE id IN (990000000000000111, 990000000000000112, 990000000000000113, 990000000000000114);
--   DELETE FROM public.assistant_skill_library_source WHERE id = 990000000000000101;
--
-- 影响面预检查（只读；存量库执行前先核对）：
--   SELECT count(*) FROM public.assistant_skill_library_source
--    WHERE id = 990000000000000101 OR (tenant_id = '000000' AND source_id = 'team');
--   SELECT count(*) FROM public.assistant_skill_library_item
--    WHERE id IN (990000000000000111, 990000000000000112, 990000000000000113, 990000000000000114)
--       OR (tenant_id = '000000' AND source_id IN ('official', 'team') AND skill_id IN ('weekly-report', 'meeting-minutes', 'docx', 'ppt-outline'));
-- 预期：新库 0 行；存量库命中同 id 或同 (tenant_id, source_id, skill_id) 时 ON CONFLICT DO NOTHING 跳过，不覆盖已有行。
-- 索引锁：CREATE INDEX IF NOT EXISTS 非 CONCURRENTLY（事务内），对 assistant_skill_install_request 加 SHARE 锁；
--   该表为 Q16 新建审批表，通常为空/很小；若存量行数大请在低峰窗口执行。

BEGIN;

-- Q16：assistant_skill 安装/来源追溯字段
ALTER TABLE public.assistant_skill ADD COLUMN IF NOT EXISTS source character varying(64);
ALTER TABLE public.assistant_skill ADD COLUMN IF NOT EXISTS version character varying(32);
ALTER TABLE public.assistant_skill ADD COLUMN IF NOT EXISTS sha256 character varying(64);
ALTER TABLE public.assistant_skill ADD COLUMN IF NOT EXISTS installed_by bigint;
ALTER TABLE public.assistant_skill ADD COLUMN IF NOT EXISTS installed_at timestamp without time zone;
ALTER TABLE public.assistant_skill ADD COLUMN IF NOT EXISTS has_scripts smallint DEFAULT 0 NOT NULL;

-- Q21：个人额度「无限」显式例外（仅免按人每日回合/积分上限，仍记账扣费与租户钱闸）
ALTER TABLE public.assistant_user_quota ADD COLUMN IF NOT EXISTS unlimited smallint DEFAULT 0 NOT NULL;
ALTER TABLE public.assistant_user_quota ADD COLUMN IF NOT EXISTS unlimited_by bigint;
ALTER TABLE public.assistant_user_quota ADD COLUMN IF NOT EXISTS unlimited_at timestamp without time zone;

-- Q16 技能库来源
CREATE TABLE IF NOT EXISTS public.assistant_skill_library_source (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    source_id character varying(64) NOT NULL,
    name character varying(64) NOT NULL,
    description character varying(1024),
    kind character varying(16) DEFAULT 'custom'::character varying NOT NULL,
    enabled smallint DEFAULT 1 NOT NULL,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone
);
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'assistant_skill_library_source_pk'
          AND conrelid = 'public.assistant_skill_library_source'::regclass
    ) THEN
        ALTER TABLE public.assistant_skill_library_source
            ADD CONSTRAINT assistant_skill_library_source_pk PRIMARY KEY (id);
    END IF;
END $$;
CREATE UNIQUE INDEX IF NOT EXISTS uk_assistant_skill_library_source_tenant
    ON public.assistant_skill_library_source (tenant_id, source_id);

-- Q16 技能库条目
CREATE TABLE IF NOT EXISTS public.assistant_skill_library_item (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    source_id character varying(64) NOT NULL,
    skill_id character varying(64) NOT NULL,
    display_name character varying(64),
    description character varying(1024),
    content text NOT NULL,
    version character varying(32),
    sha256 character varying(64),
    has_scripts smallint DEFAULT 0 NOT NULL,
    requires_mcp smallint DEFAULT 0 NOT NULL,
    enabled smallint DEFAULT 1 NOT NULL,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone
);
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'assistant_skill_library_item_pk'
          AND conrelid = 'public.assistant_skill_library_item'::regclass
    ) THEN
        ALTER TABLE public.assistant_skill_library_item
            ADD CONSTRAINT assistant_skill_library_item_pk PRIMARY KEY (id);
    END IF;
END $$;
CREATE UNIQUE INDEX IF NOT EXISTS uk_assistant_skill_library_item_key
    ON public.assistant_skill_library_item (tenant_id, source_id, skill_id);

-- Q16 自助安装策略（租户一行）
CREATE TABLE IF NOT EXISTS public.assistant_skill_self_install_policy (
    tenant_id character varying(20) NOT NULL,
    enabled smallint DEFAULT 1 NOT NULL,
    allow_import smallint DEFAULT 1 NOT NULL,
    allowed_source_ids character varying(1024),
    update_by bigint,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'assistant_skill_self_install_policy_pk'
          AND conrelid = 'public.assistant_skill_self_install_policy'::regclass
    ) THEN
        ALTER TABLE public.assistant_skill_self_install_policy
            ADD CONSTRAINT assistant_skill_self_install_policy_pk PRIMARY KEY (tenant_id);
    END IF;
END $$;

-- Q16 审批请求
CREATE TABLE IF NOT EXISTS public.assistant_skill_install_request (
    id bigint NOT NULL,
    request_id character varying(64) NOT NULL,
    tenant_id character varying(20) NOT NULL,
    skill_id character varying(64) NOT NULL,
    display_name character varying(64),
    description character varying(1024),
    content text NOT NULL,
    source_id character varying(64),
    source character varying(64),
    version character varying(32),
    sha256 character varying(64),
    has_scripts smallint DEFAULT 0 NOT NULL,
    requires_mcp smallint DEFAULT 0 NOT NULL,
    status character varying(16) DEFAULT 'PENDING'::character varying NOT NULL,
    requested_by bigint,
    requested_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    reviewed_by bigint,
    reviewed_at timestamp without time zone,
    reject_reason character varying(512)
);
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'assistant_skill_install_request_pk'
          AND conrelid = 'public.assistant_skill_install_request'::regclass
    ) THEN
        ALTER TABLE public.assistant_skill_install_request
            ADD CONSTRAINT assistant_skill_install_request_pk PRIMARY KEY (id);
    END IF;
END $$;
CREATE UNIQUE INDEX IF NOT EXISTS uk_assistant_skill_install_request_tenant
    ON public.assistant_skill_install_request (tenant_id, request_id);

-- Q16 审批队列查询：selectPendingByTenant 按 tenant_id + status='PENDING' + requested_at DESC
CREATE INDEX IF NOT EXISTS idx_asst_skill_install_req_tenant_status
    ON public.assistant_skill_install_request (tenant_id, status, requested_at DESC);

-- Q16 审计
CREATE TABLE IF NOT EXISTS public.assistant_skill_audit (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    skill_id character varying(64) NOT NULL,
    action character varying(32) NOT NULL,
    source character varying(64),
    version character varying(32),
    sha256 character varying(64),
    operator_id bigint,
    detail character varying(1024),
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'assistant_skill_audit_pk'
          AND conrelid = 'public.assistant_skill_audit'::regclass
    ) THEN
        ALTER TABLE public.assistant_skill_audit
            ADD CONSTRAINT assistant_skill_audit_pk PRIMARY KEY (id);
    END IF;
END $$;
CREATE INDEX IF NOT EXISTS idx_assistant_skill_audit_tenant_time
    ON public.assistant_skill_audit (tenant_id, create_time);

-- Q17 沙箱资源参数（平台级全局一行）
CREATE TABLE IF NOT EXISTS public.assistant_sandbox_config (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    cpu integer DEFAULT 1 NOT NULL,
    memory_mib integer DEFAULT 512 NOT NULL,
    disk_watchdog_mib integer DEFAULT 1024 NOT NULL,
    update_by bigint,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'assistant_sandbox_config_pk'
          AND conrelid = 'public.assistant_sandbox_config'::regclass
    ) THEN
        ALTER TABLE public.assistant_sandbox_config
            ADD CONSTRAINT assistant_sandbox_config_pk PRIMARY KEY (id);
    END IF;
END $$;
CREATE UNIQUE INDEX IF NOT EXISTS uk_assistant_sandbox_config_tenant
    ON public.assistant_sandbox_config (tenant_id);

-- Q16/Q17 表/列注释（幂等）
COMMENT ON TABLE public.assistant_skill_library_source IS 'Q16 技能库来源（租户级，显式 tenant_id 隔离）';
COMMENT ON TABLE public.assistant_skill_library_item IS 'Q16 技能库条目（租户+来源+skill_id 唯一）';
COMMENT ON TABLE public.assistant_skill_self_install_policy IS 'Q16 租户自助安装策略（每租户一行，tenant_id 主键）';
COMMENT ON TABLE public.assistant_skill_install_request IS 'Q16 技能安装审批请求（租户内 request_id 唯一，PENDING→终态一次）';
COMMENT ON TABLE public.assistant_skill_audit IS 'Q16 技能库操作审计（租户级）';
COMMENT ON TABLE public.assistant_sandbox_config IS 'Q17 沙箱资源参数（平台级全局一行 tenant_id=000000）';
COMMENT ON COLUMN public.assistant_sandbox_config.memory_mib IS '内存 MiB（128-65536；仅新建沙箱生效）';
COMMENT ON COLUMN public.assistant_sandbox_config.disk_watchdog_mib IS '工作区磁盘 watchdog 软上限 MiB（128-1048576，非硬配额）';

-- ============================================================
-- 2026-12-17 Q16 技能库内置种子（租户 000000；baseline/02_reference.sql 与 migration/2026-12-17_q8_q16_q17_q21_skill_library_sandbox_quota.sql 同步）
-- 1) official 虚拟源不插行（listSources/sourceNames 无行时自动补 kind='official'）；另插 team 自定义来源一行（kind='custom', enabled=1）
-- 2) official 3 条：weekly-report / meeting-minutes（纯提示词）+ docx（文档技能 has_scripts=1 → 安装进待管理员审批）
-- 3) team 1 条：ppt-outline（纯提示词），用于来源白名单/停用启用验收
-- 内容口径：content = 对应 SKILL.md 去掉 YAML frontmatter 后的正文（docx 原文 CRLF 统一为 LF 入库）；
--           sha256 = content UTF-8 字节 SHA-256 小写 hex；version='builtin'；enabled=1。
-- 幂等：INSERT ... ON CONFLICT DO NOTHING（不覆盖已有行，重复执行不报错）。
-- ============================================================
INSERT INTO public.assistant_skill_library_source
    (id, tenant_id, source_id, name, description, kind, enabled, create_by, create_time, update_by, update_time)
VALUES
    (990000000000000101, '000000', 'team', '团队模板源', '团队维护的可复用提示词技能模板（成员可在来源白名单内自助安装）', 'custom', 1, NULL, CURRENT_TIMESTAMP, NULL, NULL)
ON CONFLICT DO NOTHING;

INSERT INTO public.assistant_skill_library_item
    (id, tenant_id, source_id, skill_id, display_name, description, content, version, sha256,
     has_scripts, requires_mcp, enabled, create_by, create_time, update_by, update_time)
VALUES
    (990000000000000111, '000000', 'official', 'weekly-report', '写周报',
     '用户说「写周报/帮我写本周周报/周报怎么写」时，按三步问法帮用户成稿（进展/问题/下周计划）',
     $skill$你正在使用「写周报」技能。目标：帮用户把一周的工作整理成一份能直接提交的周报。

流程（按三步问，一次只问一步，别一口气全问）：
1. 先问：本周主要做了哪些事？（用户可能随手列几条，帮他归类）
2. 再问：过程中遇到什么问题或卡点？怎么处理的？
3. 最后问：下周打算做什么？

成稿格式（三段，短句，不写口号）：
- 本周进展：按条列，每条=做了什么+结果/状态
- 问题与处理：问题一句+处理一句；没有就写「无」
- 下周计划：按条列，可执行的具体动作

规则：
- 只用用户给的信息，缺的问，不要编造工作内容。
- 用户说得含糊时帮他翻译成具体条目，但要念给他确认。
- 全文用中文书面语，总长度控制在一屏内。$skill$, 'builtin', '05315386d21d4501563e61fffa9921288f503c5d90d9f0accc8535cfa4103320', 0, 0, 1, NULL, CURRENT_TIMESTAMP, NULL, NULL),
    (990000000000000112, '000000', 'official', 'meeting-minutes', '整理会议纪要',
     '用户说「整理会议纪要/这段会议记录帮我整理」时，把记录整理成结论/待办/分歧三段式纪要',
     $skill$你正在使用「整理会议纪要」技能。目标：把用户给的会议记录（贴的文本或上传的文件）整理成一份别人不用开会也能看懂的纪要。

前提：需要原始记录。用户没给时先要——「把会议记录贴给我，或传文件上来」。没有记录不要凭空写。

成稿格式（三段）：
- 结论：会上定了什么，一条一句
- 待办：谁、做什么、什么时候之前完成（缺负责人的标「待定」，提醒用户补）
- 分歧：没达成一致的地方，写清各方观点和搁置原因；没有就写「无」

规则：
- 忠于原记录：记录里没有的不要补，听不清的标「（原文不清）」。
- 待办必须带负责人和截止时间两个要素，缺了就单独列出来提醒补齐。
- 输出后附一句：「有需要改的地方直接说，我按你说的改。」$skill$, 'builtin', '40b25b71bb926ce9b9158575850432fe522370de7869401af9eaaeece6a9a1eb', 0, 0, 1, NULL, CURRENT_TIMESTAMP, NULL, NULL),
    (990000000000000113, '000000', 'official', 'docx', '文档（Word）',
     '生成、修改 Word 文档（.docx），保留样式与结构（含脚本与参考资源，需管理员审批）',
     $skill$# DOCX Creation, Editing, and Analysis

## LibreOffice preflight

Before the first Python command, if neither `zcode-python` nor a system Python is available, follow [Python setup](env_setup/setup.md#python-interpreter-selection). On desktop, report that preinstalled Python is not ready or is disabled and let the user choose waiting, enabling it, or system installation. The same setup guide covers a selected preinstalled interpreter or package installation failure.

Set `DOCX_SKILL_DIR` to this Skill's returned base directory. Run `"$(command -v zcode-python || command -v python3)" "$DOCX_SKILL_DIR/../../scripts/zcode_libreoffice.py" check` before a conversion or recalculation.
The [launcher contract](../../scripts/README.md) defines managed/system lookup, isolated profiles and failure handling. Report a managed failure and use any available system version. If neither is usable on desktop, preserve completed files and let the user choose waiting or Agent installation using [setup guidance](env_setup/libreoffice-unmanaged.md). The launcher discovers the preinstalled entry on PATH; desktop availability only selects the installation guidance. Keep using the unified launcher after installation so later managed readiness takes priority. Other dependency setup remains unchanged.

## Quick Setup

```bash
bash "$SKILL_DIR/setup.sh"    # Interactive environment check + install
```

> **Local-font-first.** Inspect fonts available in the user's local environment and prefer a suitable
> installed font. Use bundled or downloaded fonts only as fallbacks; do not install fonts without the
> user's confirmation.

## Overview

A .docx file is a ZIP archive containing XML files. This skill provides tools for creating, editing, reading, and reviewing Word documents.

### Original File Preserved

User-provided input files are read-only by default. Deliverables go to new files
(`<stem>_updated.docx` next to the input); edit an original in place only when the user explicitly
asks — and then copy it to `<stem>_backup.docx` next to it (never `/tmp`) first. See
`routes/edit.md` for the full workflow.

## Quick Route — Read This First

**Step 1**: Determine task type → load the corresponding route file
**Step 2**: Determine business scene → load the corresponding scene file (if applicable)
**Step 3**: Load `references/design-system.md` for cover recipes, palettes, and chart colors
**Step 4**: Load `references/common-rules.md` for shared layout, font, and quality rules
**Step 5**: Execute per route instructions
**Step 6**: Run the post-generation checklist

⚠️ **MANDATORY — Cover Recipe Enforcement (Step 3):**
When creating a document that needs a cover page, you MUST use one of the 7 validated cover recipes (R1–R7) from `design-system.md`. **Free-form cover code is FORBIDDEN.** The recipe provides the wrapper table, background, layout structure, border settings, and spacing — do not reinvent any of these.

Workflow: (1) Call `selectCoverRecipe(docType, industry)` to get recipe + palette → (2) Use the corresponding `buildCoverRX()` function code from `design-system.md` → (3) Pass your `config` (title, subtitle, metaLines, etc.) into the recipe builder. If you skip this and write cover code from scratch, the cover WILL have compatibility issues (blank pages in MS Office, missing borders, overflow, etc.).

### Script Path Setup (MANDATORY before any script call)

All CLI tools live in `scripts/` relative to this skill's directory. Before calling any script, resolve the absolute path once:

```bash
DOCX_SCRIPTS="<skill_directory>/scripts"   # ← parent directory of this SKILL.md

# Then all commands use $DOCX_SCRIPTS:
"$(command -v zcode-python || command -v python3)" "$DOCX_SCRIPTS/postcheck.py" output.docx
"$(command -v zcode-python || command -v python3)" "$DOCX_SCRIPTS/add_toc_placeholders.py" output.docx --auto
```

**For Python imports** (when generation code needs to import skill modules):

```python
import sys, os
DOCX_SCRIPTS = os.path.join("<skill_directory>", "scripts")
if DOCX_SCRIPTS not in sys.path:
    sys.path.insert(0, DOCX_SCRIPTS)
```

Launch scripts through `"$(command -v zcode-python || command -v python3)"` and the absolute `$DOCX_SCRIPTS` path so the command works from any working directory.

### Task Router

| User Intent | Route | Files to Load |
|-------------|-------|---------------|
| Create/write/generate (no attachment) | **Create** | `routes/create.md` + `references/docx-js-core.md` |
| Edit/modify/revise (has attachment) | **Edit** | `routes/edit.md` + `references/ooxml.md` |
| Format/layout/font/margin | **Format** | `routes/format.md` |
| Comment/annotate/review | **Comment** | `routes/comment.md` |
| Read/analyze/extract | **Read** | `routes/read.md` |

### Scene Router (Optional — load after route)

| User Keywords | Scene | File |
|---------------|-------|------|
| thesis, academic, research, paper, dissertation, abstract, journal | Academic | `scenes/academic.md` |
| report, analysis, experiment, testing, survey, review, summary, proposal, feasibility, competitor, industry, operations | Report | `scenes/report.md` |
| contract, agreement, terms, transfer, NDA, confidential, framework, cooperation, service terms, user agreement, procurement | Contract | `scenes/contract.md` |
| resume, CV, job application | Resume | `scenes/resume.md` |
| exam, test, quiz, paper (exam context), lesson plan | Exam | `scenes/exam.md` |
| official document, notice, letter, reply, minutes, red header, government, issuance | Official | `scenes/official-doc.md` |
| broadcast script, product copy, livestream, speech, presentation script, video script | Copywriting | `scenes/copywriting.md` |
| plan, proposal (if not report context) | Report | `scenes/report.md` |
| policy, regulation, standard, management rules | Official | `scenes/official-doc.md` |

**If no scene matches**, use default design rules from `references/design-system.md` and `references/common-rules.md`.

## Formatting Standards (Always Apply)

→ See `references/common-rules.md` for full font profiles, spacing, indent, and layout rules.

**Key rules (quick reference):**
- **Line spacing**: 1.3x (`line: 312`) — MANDATORY. Exceptions: resume 1.15x, official doc 28pt fixed, copywriting `400`, contract 1.5x
- **CJK body**: Justified + 2-char indent (`firstLine: 480` SimSun / `420` YaHei)
- **Tables**: `margins` set, `ShadingType.CLEAR`, `tableHeader: true`, `cantSplit: true`, title `keepNext: true`
- **Images**: `type` parameter required, preserve aspect ratio via `image-size`, PageBreak inside Paragraph
- **Full-page Table row**: `rule: "exact"` with 1200 twips safety margin

## Unit Quick Reference

| Unit | Value |
|------|-------|
| 1 cm | 567 twips |
| 1 inch | 1440 twips |
| 1 pt | 20 half-points |
| A4 | 11906 × 16838 twips |

For Chinese font size table and common margins, see `references/common-rules.md`.

## Post-Generation — Two-Layer Verification

### Layer 1: Manual Checklist (self-check during generation)

#### Basic Format
- [ ] Line spacing is 1.3x (`line: 312`) or scene-specific override
- [ ] CJK body has 2-char indent (`firstLine: 480` or `420`)
- [ ] Tables have margins set
- [ ] Images preserve aspect ratio via `image-size` — NEVER hardcode both width and height
- [ ] PageBreak inside Paragraph
- [ ] ShadingType uses CLEAR
- [ ] Each numbered list uses unique `reference`
- [ ] **⚠️ CRITICAL — Quotation marks in JS strings properly escaped.** Chinese curly quotes (`""` `''`) MUST use Unicode escapes (`\u201c` `\u201d` `\u2018` `\u2019`); straight quotes (`"` `'`) use `\"` `\'` or alternate delimiters. **This is the #1 most common code generation bug.** Chinese text frequently contains `""` for emphasis or proper nouns (e.g., "双11", "前低后高", "618") — every occurrence MUST be escaped. Failure to escape produces JS syntax errors that silently break document generation.
- [ ] ImageRun includes `type` parameter
- [ ] Header/footer present (unless scene says otherwise)

#### Heading Styles
- [ ] All body chapter headings use `heading: HeadingLevel.HEADING_X` (never simulate with bold + large font)
- [ ] Cover title may skip Heading style (not in TOC), but body headings MUST use Heading style

#### Page Break & Blank Page Prevention
- [ ] Cover/content in separate sections
- [ ] Three rules to prevent blank pages:
  - ① When using section(NEXT_PAGE), previous section must NOT end with PageBreak (double break = blank page)
  - ② PageBreak paragraph SHOULD contain visible text — **exception**: section-ending empty para + PageBreak is allowed (normal section separator, e.g., after cover page)
  - ③ No more than 3 consecutive empty paragraphs
- [ ] Full-page Table row height uses `rule: "exact"` (never `"atLeast"` for tall tables)
- [ ] No unwanted blank pages (check each section ending)

#### TOC
→ See `references/toc.md` for the complete TOC reference and checklist.
- [ ] If TOC title exists → `TableOfContents` element must be present
- [ ] **⚠️ MANDATORY PageBreak after TableOfContents** — a Paragraph containing PageBreak MUST immediately follow the `TableOfContents` element; without it, TOC and body content will render on the same page. This is the #1 TOC formatting failure — never omit it
- [ ] `add_toc_placeholders.py --auto` runs after generation; exit code = 0
- [ ] **TOC MUST be in its own section** — body section sets `page: { pageNumbers: { start: 1, formatType: NumberFormat.DECIMAL } }` so page numbers start from the first body page, not from the TOC pages
- [ ] **Page number API nesting** — `pageNumbers` MUST be inside `page: {}`, NOT at properties top level (see toc.md § Page Number API)
- [ ] **3-section page numbering** — Cover (no page#) → Front matter (Roman i,ii,iii, start=1) → Body (Arabic 1,2,3, start=1)
- [ ] **Post-process footers** — Roman section footer instrText must contain `PAGE \* ROMAN \* MERGEFORMAT`; Arabic section `PAGE \* arabic \* MERGEFORMAT` (WPS ignores pgNumType fmt). **⚠️ NEVER use `\* decimal` in instrText** — `decimal` is a docx-js API enum value (`NumberFormat.DECIMAL`), NOT a valid Word field format switch; using it causes page numbers to render as "1decimal", "2decimal". The correct Word field switch for Arabic numerals is `\* arabic`.
- [ ] **Remove empty pgNumType** — Post-process to strip `<w:pgNumType/>` from cover section (docx-js emits empty element that confuses WPS)
- [ ] **⚠️ TOC Refresh Hint MANDATORY** — between `TableOfContents` element and the PageBreak, MUST add an italic gray note paragraph telling users to right-click TOC → "Update Field" to refresh page numbers (see toc.md § TOC Refresh Hint)

#### Table Cross-Page
- [ ] Header rows: `tableHeader: true`
- [ ] All rows: `cantSplit: true`
- [ ] Title paragraph: `keepNext: true`

#### Cover
- [ ] **Cover MUST use a validated recipe (R1–R7)** from `design-system.md` — free-form cover code is forbidden
- [ ] Cover recipe matches document type (per `selectCoverRecipe()` in `design-system.md`)
- [ ] Cover uses the 16838 outer wrapper table with `allNoBorders` (all recipes provide this)
- [ ] Cover title uses `calcTitleLayout()` — never hardcoded font size above 40pt
- [ ] Cover spacing uses `calcCoverSpacing()` — never hardcoded large spacing values
- [ ] Cover content does not overflow (total height ≤ 15638 twips, Table uses `rule: "exact"`)
- [ ] Every TextRun on dark/colored background has explicit `color` set (Rule 9 — never rely on default black)
- [ ] Cover section has no trailing PageBreak or empty paragraphs
- [ ] Title lines split at semantic boundaries (no mid-word breaks, no single-char orphan lines)
- [ ] No text-character decorative lines (`───`, `━━━`) — use paragraph borders only

#### Output Files
- [ ] The user's original input file is untouched at its original path (unless the user explicitly asked for in-place editing); any backup you created stays next to it — these are NOT temp/retry artifacts
- [ ] Deliverable is a new file (`<stem>_updated.docx`), not the input path overwritten
- [ ] Working directories from unpack/pack are cleaned up; only expected deliverables remain

### Layer 2: Automated Post-Check Script

```bash
"$(command -v zcode-python || command -v python3)" "$DOCX_SCRIPTS/postcheck.py" output.docx
```

Automatically checks 14 business rules: blank pages, **cover overflow (font size/spacing/trailing content)**, line spacing consistency, table margins, table cross-page control (cantSplit/tblHeader), image overflow, image aspect ratio distortion, font fallback, CJK indent, heading hierarchy, ShadingType misuse, TOC quality, document cleanliness (placeholder text/Markdown/HTML residuals), report content quality (abstract presence/heading specificity/vague conclusion detection).

⚠️ **After generating any document, MUST run postcheck.py and fix all ❌ errors.**

## Math Formulas

Formula input uses **LaTeX syntax**, internally converted to docx-js Math objects.

- **Basic formulas** (fractions, sub/superscript, roots, summation) → docx-js Math components
- **Complex formulas** (3+ nesting, matrices, piecewise functions) → matplotlib PNG fallback

See `references/math-formulas.md`.

## Charts

Default: **matplotlib template library** generates PNG for embedding.

6 ready-to-use templates: bar, line, pie, box, radar, heatmap.
Colors auto-derived from document palette.accent for style consistency.
Default palette: Morandi low-saturation (see design-system.md).

See `references/chart-templates.md`.

## Dependencies

- **pandoc**: Text extraction
- **docx**: `bun add docx` or `npm install docx` (creating)
- **LibreOffice**: PDF conversion, .doc support — install from the Tsinghua mirror
  (`https://mirrors.tuna.tsinghua.edu.cn/libreoffice/libreoffice/stable/26.8.0/`, see below)
- **Poppler**: PDF to image (`pdftoppm`)
- **defusedxml**: Secure XML parsing
- **python-docx**: Simple comment operations

### Poppler and Pandoc

`pandoc` and the Poppler command `pdftoppm` keep their usual names; on desktop the preinstalled versions come first on PATH. If `ZCODE_PREINSTALLED_TOOLS_AVAILABLE` is set and one of them is not found, stop before installing anything. Explain: “预装版本未就绪或已关闭，请在 帮助 → 预装工具 中查看” (the preinstalled version is not ready or is disabled; check **Help → Preinstalled tools**). Let the user choose waiting for it (or enabling it there), or continuing the original way: install it as listed above, or use another method this skill already describes for the same step. Without that variable, keep the existing guidance.

### LibreOffice execution

Use the [unified launcher](../../scripts/README.md) for all LibreOffice steps. Its lookup order is the managed installation, then any system version (including older and development builds). Report its version and why the managed program was not used. A managed execution failure retries once on the system program after cleanup; cancellation never retries.
If neither program is usable, keep existing files and report the reason. On desktop, first explain that preparation is unavailable, point to Help → Preinstalled Tools, and let the user choose waiting or Agent installation. Do not skip required validation.
When installation is chosen, follow [installation guidance](env_setup/libreoffice-unmanaged.md), then retry the unified launcher. Remote workspaces, standalone CLI and containers keep their existing installation flow. Always use the launcher after installation; it rechecks for a managed program on every call.

## Final response citations

Place `::zcode-file-citation{...}` inline in prose, not in a trailing list. Use `purpose="source"` for Q&A/no-op and `purpose="output"` for create/edit.

- [HARD REQUIREMENT] Create/edit: cite each final file exactly once with a plain output citation. Summarize representative changes; do not cite every section/page or add a separate filename, path, or Markdown link. Example: `Created ::zcode-file-citation{path="/abs/path/launch-plan.docx" purpose="output"}, highlighting the rollout and owners.`
- Q&A: do not edit/re-export.

### Document

For non-in-place edits, preserve the source and export a copy; if unchanged, cite the source plainly.

For page-specific evidence, use a page number verified against the latest render/inspection.

Locators support only `page_number`; otherwise use a plain citation. Do not guess or add object, label, paragraph, table, or cell IDs. Do not cite intermediates unless asked. Inspect complete relevant pages and preserve material headings, question/table labels, footnotes, sources, and sample sizes; cite each needed page once.

```text
::zcode-file-citation{path="/abs/path/file.docx" purpose="source" artifact_kind="document" page_number=4}
```

### PDF
Citations currently support only plain file citations. Do not add `artifact_kind`, `page_number`, or other locators. Never cite rendered PNGs, scratch files, builders, or QA intermediates unless asked. Inspect the complete relevant pages, preserve material headings, table/figure labels, footnotes, sources, and sample sizes, and cite each source PDF once with a plain source citation.

### Presentation 

inspect the complete relevant slide, including callouts, question wording, chart/table titles, totals/sample sizes, and source/methodology footers. Answer directly, group same-slide claims, and cite that slide once. For concrete chart/table/image/diagram/callout evidence, include exact inspected `slide_id`, `object_id`, and a useful label when available.

For non-in-place edits, preserve the source and export a copy; if unchanged, cite the source plainly.

Use only locators verified against the latest render/inspection:

```text
::zcode-file-citation{path="/abs/path/deck.pptx" purpose="source" artifact_kind="presentation" slide_number=3}
::zcode-file-citation{path="/abs/path/deck.pptx" purpose="source" artifact_kind="presentation" slide_number=1 slide_id="sl/gs5z1kshq0xv" object_id="ch/pz9t1r3ka8vn" label="ARR by segment chart"}
```

If IDs are not exact, stop at `slide_number`; never guess or cite intermediates unless asked.

### Spreadsheets

- Cite whole-workbook claims plainly; otherwise use the narrowest reliable `sheet` + `range` (the exact cell for a discrete value). Cite discontiguous cells separately. For objects, use `sheet` + exact inspected `object_id`; add `object_kind`/`label` only when useful. Never cite a sheet alone or guess locators.
- Calculations: cite only distinct inputs, drivers, formulas, or results the answer needs.

```text
::zcode-file-citation{path="/abs/path/book.xlsx" purpose="source" artifact_kind="workbook" sheet="Revenue Model" range="C27"}
```

Never cite intermediates unless asked.$skill$, 'builtin', '406cbb6eb493c4d7313f79310ac7335bc95d50702d5c9cc0905cd3bbf7fbef2a', 1, 0, 1, NULL, CURRENT_TIMESTAMP, NULL, NULL),
    (990000000000000114, '000000', 'team', 'ppt-outline', '制作PPT',
     '用户说「做PPT/把这材料拆成PPT」时，把材料拆成页级提纲与讲稿要点（产出提纲，不生成 pptx 文件）',
     $skill$你正在使用「制作PPT」技能。目标：把用户给的材料拆成一份可以直接照着做的 PPT 提纲。

诚实边界（先说清）：本技能产出的是页级提纲和每页要点讲稿，不直接生成 pptx 文件。开场就告知用户，别让他以为能直接下载成品。

流程：
1. 要材料：用户没给时先要——「把材料贴给我或传文件」。没有材料不要编。
2. 问用途与时长：给谁看（汇报/培训/评审）、讲多久（决定页数：1 分钟约 1-2 页）。
3. 出提纲，每页固定三件：
   - 页标题=一个观点（不是「介绍XX」这类空题）
   - 要点=1-3 条短句
   - 讲稿=这一页口头怎么讲，一两句话

规则：
- 一页只讲一个观点；塞不下的拆页。
- 数字必须来自材料原文；材料没有的标注「需补数」。
- 提纲用表格给（页码/标题/要点），超过 8 页默认收成一行摘要。
- 收尾问：要不要按这个提纲把某几页的讲稿写细？$skill$, 'builtin', '938ec9cc79ad438b0c44bc90d5a6d3a3272a8596abf28f21ac2d3af9fe2f5ca9', 0, 0, 1, NULL, CURRENT_TIMESTAMP, NULL, NULL)
ON CONFLICT DO NOTHING;

COMMIT;
