# AGENTS.md

这份文件约束 AI 编程代理在 smart-dock 项目里的工作方式，用来减少常见的 AI 编程失误，可在此基础上继续补充项目专属规则。

**术语**：拍板页 = 方案确认页（选择题写成 HTML，答案由维护者在对话里明说）；回执 = 维护者对拍板页的确认结果；本地工作区 = 仓内 gitignored 的 `.workshop/` 目录（可选，只有主工作树里有）。

## 工作区与路径口径

- 本文所有仓内路径都**相对当前 Git 工作树根**（主仓、普通 clone、`git worktree` 及各 AI 编程工具自带的 worktree 功能都一样）；用 `git rev-parse --show-toplevel` 确认当前根，`git worktree list` 看主工作树与其它工作树。
- `.workshop/`（本地工作区）、各工具自己的本地配置目录这类 gitignored 目录**只在主工作树**里：在 worktree 里找不到时回主工作树处理，或跳过依赖它们的步骤，不在 worktree 里另建。普通 clone / 外部读者本来就没有这些目录，直接跳过启动 Checklist 里的本地资料步骤。
- 仓外目录（参照库、沙箱宿主目录）一律写占位符（`<仓库根目录>` / `<参照目录>` / `<宿主目录>`），替换成你自己的实际目录；真实绝对路径只放进 gitignored 的本机配置，不写进跟踪文件。
取舍说明：这些规则偏向谨慎和可验证，而非最快完成。遇到很小的简单任务时，可按实际情况简化流程。

## 启动 Checklist（任何新会话 / 切换模型开始前必跑）

0. **环境自检**（与具体 AI 编程工具无关）：
   - 按当前任务定**必要能力**——Git、语言运行时与构建工具、任务直接依赖的数据库 / 浏览器 / 服务，用通用命令验证（如 `git --version`、`java -version`、`node -v`）。缺了且会阻断任务 → **停手**，告诉用户缺什么、为什么影响任务、通用的初始化方向，由用户按自己的工具与系统准备；不替用户自动安装。
   - skill / MCP / 插件 / OCR 这类扩展是**推荐项**：当前 AI 编程工具支持且已加载就用；不支持或没加载不阻断，按「工具降级」口径写明替代做法（CLI / 脚本 / 直接读文档）并记进日志。
   - 不写死某个 AI 工具的名称或配置路径；报告缺项时不打印密钥或令牌。
   - 多工作树 / 多 clone：先用 `git rev-parse --show-toplevel` 确认当前根、`git worktree list` 找主工作树——`.workshop/` 与工具本地配置只在主工作树里，「当前目录没有」不等于「没配过」。
1. 读本文件 AGENTS.md；改后端再读 `backend/AGENTS.md`，改前端再读 `frontend/AGENTS.md`
2. 读本地工作区 `.workshop/plans/` 文件名内嵌日期最新的一组计划（同日多份都读；`ls -t .workshop/plans/ | head` 辅助定位；没有该目录就跳过本步与第 4 步）；二期权威计划是 `phase2-development-plan.html`
3. `git log --oneline -10` 对齐最近锚点——完成度一律以 git log 为准，禁止凭旧文档/旧快照推断当前状态
4. 读 `.workshop/logs/phase2-profile-analytics.md` 尾部两节（最近做了什么 / 下一步）
5. grep 验证当前阶段要动的方法 / 文件确实存在
6. 若本次是新需求/新批次：确认**拍板 HTML 已出并过自检**（口径见 §6 前置铁律与三道内容关）——**没板不开工**；板还没出就先出板
7. 报告："已读完 X，准备做 Y，已确认 Z 存在"

---

## 工作区目录结构

```
<仓库根目录>/                  # 单仓：前端 + 后端（= 当前 Git 工作树根，见文首「工作区与路径口径」）
├── backend/                  # 后端 (Spring Boot 3.5 + Java 21 + PostgreSQL 17, RuoYi-Vue-Plus 5.6.1 底座)
│   └── AGENTS.md             # 后端详细规则 ← 改后端前必读
├── frontend/                 # 前端 (Vue 3 + Vite + Element Plus + TypeScript, Node>=20.19)
│   └── AGENTS.md             # 前端详细规则 ← 改前端前必读
├── .workshop/                # 本地工作区（gitignored，可选，只在主工作树有；内容永不进 git）
│   ├── plans/                #   计划 HTML/MD、拍板页、验收提示词、设计文档
│   ├── logs/                 #   人话施工日志（做了什么/为什么/怎么验证的）
│   ├── tmp/                  #   临时脚本/工程/命令日志——删此目录即全净
│   ├── scripts/              #   常驻运维脚本（启停/打包/重置）
│   ├── evidence/  shots/     #   证据截图 / 演示数据种子
│   └── BLUEPRINT.md / BOOT_PROMPT.md / HANDOFF_PROMPT.md ...  # 历史施工资料
├── docs/                     # 对外文档（README 体系、架构/使用/部署）
└── README.md
```

---

## 产物归置铁律（违反即返工）

**一切 agent 产物只能放在本仓 `.workshop/` 下的专属子目录，禁止到处乱放。**

| 产物类型 | 规范路径 | 说明 |
|---------|---------|------|
| 计划 HTML / 计划 MD / 拍板页 / 验收提示词 / 设计文档 / 决策记录 | `.workshop/plans/` | gitignored，不提交 |
| 人话施工日志 | `.workshop/logs/` | 每批收口必追加 |
| 临时脚本、临时工程（node/playwright 等）、命令日志、验证输出 | `.workshop/tmp/` | 命名带日期+用途，用完即删 |
| 常驻运维脚本（启停/打包/重置） | `.workshop/scripts/` | |
| 证据截图、对账快照 | `.workshop/evidence/` | |
| 演示数据种子 | `.workshop/shots/` | |
| 会话可视化 HTML（拍板页/前后对比图） | **只写** `.workshop/plans/`（唯一权威） | 不写会话可视化目录 / 家目录 / C 盘任何位置；要预览就 `file://` 打开仓内文件 |
| Playwright `take_screenshot` 默认输出 | `frontend/.playwright-mcp/` | gitignored，不提交 |

### 禁止行为

- 禁止写系统 `/tmp`（含 `C:\Users\<user>\AppData\Local\Temp`）、家目录、其它盘根、仓外任意位置——**含 ZCode 会话可视化目录 `C:\Users\<user>\.zcode\cli\artifacts\…`**（该目录虽由宿主提供、但不是本仓产物目录，一律不往里写 HTML）
- 禁止把产物平铺在仓库根或 `.workshop/` 根——新类型产物没有对应目录时，在 `.workshop/` 下**新建专门子目录**
- 禁止把 `.workshop/` 本地工作区的内容提交进 git
- 禁止把拍板页 / 前后对比页写进会话可视化目录或家目录（只认 `.workshop/plans/`；给用户的链接一律给仓内路径）
- 禁止把内网 IP、密码、真实人名/公司/校名/邮箱写进任何 git 追踪文件（含本文件）

### 对外可见性

- **`.workshop/` 保持全量 gitignore，不开任何「只推一部分」的例外。** git 里删不掉：`git rm` 只删工作区，`git log -S` 照样翻得出来。真删需 `filter-repo` + force push，代价远大于收益。
- **想让人知道「接下来做什么 / 明确不做什么」→ 只改 `docs/roadmap.md` 一页**，状态用文字徽章（已完成 / 正在做 / 等开工 / 在讨论 / 明确不做）。不推未完成计划原件。
- **想让人知道「为什么这么设计」→ 只改 `docs/design-decisions.md`**（按主题组织，不按时间）。
- **精选决策板归档**：只有结论具备长期参考价值时才脱敏后进 `docs/decisions/`，并在 `docs/decisions/README.md` 索引加一行。脱敏 = 去掉内网地址、本机路径、内部代号（含沿用旧系统的名字）、内部协作语境。
- **允许出现的**：真实代码标识符（可运行的表名 / agentId / 配置键）不是内部代号；dcs 六层已清零，新代码一律不再用 dcs 前缀，有意保留的例外见「代码落点与结构门禁」的数据面白名单。
- **每批收口必做**：回刷 `docs/roadmap.md`（状态变更 ≤5 行）。

---

## 开始任何工作前：必须先读

1. **业务定位** → `README.md`（画像 + AI 助手双引擎，多任务采集仅作内置 demo）
2. **当前阶段计划** → `.workshop/plans/` 最新一组（二期权威：`phase2-development-plan.html`）
3. **改后端** → `backend/AGENTS.md`
4. **改前端** → `frontend/AGENTS.md`
5. **命令/环境/验证口径** → `.workshop/plans/acceptance-prompt-*.md`（含工具降级五件套与服务启停；连接串等敏感信息只在本地工作区内，永不进 git）

---

## 项目简介

**SmartDock** — 内部数据采集系统的开源改造版，基于 RuoYi-Vue-Plus 5.6.1。
定位：**用户画像 + AI 助手双引擎**的通用平台；原多级任务转发采集退为内置 demo 能力。

核心子系统：
- **画像引擎**（`ruoyi-profile-engine` 的 `com.smartdock.profile`）：通用事件协议 v1 → 身份图谱 → 评分模型/RFM/分群/低分复核，快照链可追溯
- **行为分析中心**（`com.smartdock.analytics`）：会话重建、日汇总、流量/页面/漏斗/留存/自定义分析、CSV 补录（外部网站公开采集口与 SDK 已移除）
- **AI 助手**（`ruoyi-assistant` + `ruoyi-assistant-spi`）：AgentScope 管主链，Spring AI 只管后台任务
- **多任务采集 demo**（内置 demo 模块）：保留任务/待办/审计最小闭环

技术栈：Spring Boot 3.5 / Java 21 / PostgreSQL 17 / MyBatis-Plus / Sa-Token / Redisson + Vue 3 / Vite / Element Plus / Pinia / TypeScript。

## SmartDock 领域概念速查（防新会话重蹈覆辙）

> 改画像/分析/采集前先过一遍。口径错了，统计数字全错。

| 概念 | 一句话口径 |
|------|-----------|
| 事件信封 | `ProfileEventBo`：eventName/eventUid/主体/会话/上下文/属性；一切业务喂事件只走 `ProfileEventPublisher` 门面 |
| eventUid 幂等 | (tenant, source, event_uid) 重复投递返回 false 不报错；事务内调用返回 true=已受理（提交后才落账、重复也在那时判），精确对账走 `publishBatchDetailed`；事件账本 append-only，重放可补齐 |
| 身份图谱 | 匿名 ID ↔ 登录主体经 `resolveAndLink` 归并；共享浏览器换账号只改挂匿名链接，**绝不搬走对方身份**；分析优先认登录人 |
| 会话口径 | 显式 sessionId 优先，否则 30 分钟无操作切分；隐式会话键**锚定首事件**；新访客=该源首次会话；跳出=单页会话（有搜索不算跳出；page_leave 不算"继续"） |
| 评分模型 | 指标→分箱→权重→等级，整份 JSON 配置；每次计算进快照，`prev_snapshot_id` 串趋势链；RFM 只是内置预设 |
| 分群 | 规则分群（条件树+预览）与静态名单（CSV/逐行）两种；成员快照可追溯 |
| 低分复核 | 低于阈值进队列；确认/忽略后除非分数继续下降，不重复打扰 |
| 数据导入 | 外部网站接入（公开采集口/SDK/siteKey）已移除；数据进系统只有两条路：业务系统走 `ProfileEventPublisher`，离线数据走 CSV 补录 |
| 自动汇总 | 事件写入 → 2s 去抖 → 会话重建（锁+事务、读取窗口左移 30 分钟）→ 日汇总 |
| 演示基线 | 内部协作故事口径（旧访客六数字 531/135/316/40/29.63%/2.34 已作废）：事件 ~292 / 用户 4 / 会话 81 / 单页离开 28.4% / 周活 4 / 新同事 1 首周激活 100% / 两步上手 100%——**测试后复原到这组数**（自监控在跑会自然小幅漂移，±10% 内算复原；种子=seed-internal-ops-demo.js，uid 前缀 demo-io-） |

## DDL 与部署口径

`backend/script/sql/` 下：
- `baseline/01..07_*.sql` — 全量基线（01 schema 为权威结构，07 为分析中心）
- `migration/*.sql` — 增量迁移（按文件名日期顺序执行）

**新增表/字段/索引/触发器/视图时必须同步写 DDL**：baseline 对应文件 + 新建 migration 一份（可重复执行：IF NOT EXISTS / ON CONFLICT），否则新环境部署失败。

## 历史完成度声明

任何历史阶段完成度**一律以 `git log` 与 `.workshop/` 归档为准**，本文件不记录历史清单；禁止凭旧文档/旧快照推断当前状态。

---

## 跨仓库（前后端）协作规则

凡是涉及以下情况，**前后端必须同时改**：

| 触发条件 | 后端要改 | 前端要改 |
|---------|---------|---------|
| 新增 API 接口 | Controller + Service + BO/VO | `src/api/**` 对应业务目录 + TypeScript 类型 |
| BO 字段增删/改名 | BO 类 + Validation 注解 | Form 的 model + rules |
| VO 字段增删/改名 | VO 类 | Table 列定义 + TS 接口 |
| 新增权限字符串 | `@SaCheckPermission("a:b:c")` | `sys_menu` 表 perms + `v-hasPermi="['a:b:c']"` |
| 新增菜单/页面 | `sys_menu` SQL（baseline + migration 同步） | 后端驱动动态路由，无需手注册 |
| 新增表/字段 | Entity + Mapper + DDL 沉淀 | — |

### 前后端关键路径对照

| 后端 | 前端 |
|------|------|
| `analytics/query/AnalyticsController.java` | `profile/analytics.vue` + `core/analytics.ts` |
| `profile/query/ProfileQueryController / ProfileDimensionController` | `profile/{index,studio,detail}.vue` + `core/profile.ts` |
| `profile/query/ProfileScoreModelController` | `profile/rfm.vue` |
| `profile/query/ProfileSegmentController` | `profile/segments.vue` |
| `profile/query/ProfileReviewController` | `profile/review/ReviewPanel.vue` |
| `profile/protocol/ProfileProtocol|SchemaController` | 画像管理页「协议与 Schema」页签（`profile/ops/AdminPane.vue`） |
| 采集 demo 任务 Controller（demo 模块内） | `mission/todo` 页 + `core/task.ts` |

---

## 跨栈通用架构约束

1. **ID 用雪花算法** — `ASSIGN_ID`，不用自增不用 UUID
2. **PostgreSQL 方言** — 禁止反引号 / `LIMIT offset,n` / `GROUP_CONCAT`，用 `string_agg`
3. **Sa-Token 登录 ID 格式**：`userType:userId`（如 `"00:1"`），用 `LoginHelper.getUserId()` 解析
4. **前端 API 必须走 `src/utils/request.ts`** — 不要裸用 axios
5. **前端权限用 `v-hasPermi`** — 权限串必须**三段式**（如 `analytics:center:edit`）；两段式匹配不上超管 `*:*:*`
6. **多租户**：业务表带 `tenant_id`；跨租户操作走 `TenantHelper`（注意 `TenantHelper.dynamic` 会删超管切换态，先存后还）；手写 SQL 被租户插件注入报"列不存在"时，加 `@InterceptorIgnore(tenantLine="true")` 且 SQL 内自带租户条件
7. **表结构变更必须沉淀 DDL**（见上文「DDL 与部署口径」）
8. **时区铁律**：后端固定 GMT+8（启动参数 `-Duser.timezone=GMT+8`）；种子/测试数据按 UTC+8 墙上时间生成
9. **安全密钥铁律**：真实加密密钥禁止写进仓库跟踪文件（源码 / classpath yml / SQL / 种子 / 文档示例）；本机或可信服务器可放已 gitignore 的外部 YAML（模板 `backend/config.example.yml`；全新空库可跑 `backend/script/bin/init-backend-config.sh` 或 Windows 原生 `backend/script/bin/init-backend-config.ps1` 生成，复制为同级 backend/config/smartdock.yml，启动脚本自动加载），或沿用环境变量
   - 配置项 `smartdock.encrypt.ai-config-key` / `smartdock.encrypt.kb-credential-key` / `smartdock.bootstrap.token` 也可由外部 YAML 覆盖；环境变量 `SMARTDOCK_AI_CONFIG_KEY` / `SMARTDOCK_MCP_HEADERS_KEY` / `SMARTDOCK_KB_CREDENTIAL_KEY` / `SMARTDOCK_BOOTSTRAP_TOKEN` 兼容
   - `smartdock.encrypt.ai-config-key` → 保护 `ai_config.api_key`、`ai_provider_access.api_key`（历史表名带 `dcs_` 前缀）
   - `smartdock.encrypt.mcp-headers-key` → 保护 `mcp_server.headers`（第三方 MCP 请求头令牌）
   - `smartdock.encrypt.kb-credential-key` → 保护 `kb_connection.credential_ciphertext`（外接知识库 API Key）；配置外接知识库连接前必须配置；存在已启用知识库连接时缺失会拒绝启动（`KbCredentialKeyStartupRunner`），尚无启用连接时可启动但保存连接被拒
   - 三把必须互不相同，16/24/32 位可见 ASCII；AI/ MCP 两把未配置 / 长度错 / 仍用旧版内置钥匙 → 服务**拒绝启动**（`EncryptKeyStartupRunner`）
   - `@EncryptField` 的 password 只写占位符 `${smartdock.encrypt.*}`，由框架运行时解析；新增加密字段照此办理，禁止字面量
   - 旧版内置钥匙保护的 AI / MCP 历史密文由 `EncryptKeyMigrationRunner` 启动时自动换锁（旧钥匙只解密、绝不加密）；迁移走原生 SQL，绕开 MyBatis 加解密拦截器。外接知识库表无旧内置钥匙密文，不参与该迁移
   - 轮换流程：更换环境变量后，AI / MCP 旧密文不会自动重加密，需到页面重新保存对应 Key / 令牌；外接知识库连接也需重新保存 API Key → 到厂商后台把对应 Key / 令牌也换新（旧钥匙已公开则必须换，清 git 历史无效）

---

## 代码落点与结构门禁

- 新代码只进 `com.smartdock.<域>.<层>`；`com.smartdock.assistant.legacy` 是 legacy（由旧根整棵改名而来，改名记录见 git log），只许改、不许新增文件
- 四层一句话：controller 只做门卫 / service 编排 / domain 放实体与接口 / infrastructure 放实现
- gateway 只在三类边界建：跨模块、流式长连接、外部服务；自有单表 CRUD 不建
- 改结构前读 `backend/AGENTS.md`「包卫生与分层门禁」；收口跑 `PackageHygieneTest` + `LayeringTest`
- **dcs 六层已清零，新代码不许再出现 dcs**：`Dcs*` 类名、`com.smartdock.dcs` 包、`dcs_` 表、`/dcs` 路径、`dcs:` 权限串、`dcs-assistant` agentId、`dcs.*` 配置键一律不写（权限用 `smartdock:` 三段式、配置键按域裸名如 `assistant.*`）。**数据面白名单例外**（有意保留，不改不迁）：`dcs_changelog` / `dcs_mid` / `dcs_assistant_conversation_title_bak_*` 表、画像 source `'dcs'`（`ProfileSources.UNIFIED`，历史数据不迁移）、烧录密钥名 `DcsAiCfgEncKey16` / `DcsMcpHeadersK16`（`EncryptKey*Runner` 识别旧钥匙用）、`PackageMigrationGuardTest` 钉死的迁移前旧全名、代码注释里带「批9 前名为」字样的历史叙述（保留的字面量，不改）、`backend/script/sql/migration/` 历史迁移文件（已统一改写为新名表名/权限串，原文见 git 历史——保证「新 baseline + 全量迁移重放」自洽；存量旧库升级走 `2026-11-21_b9_strip_dcs_prefix.sql`）。守卫：`PackageMigrationGuardTest.batch9LegacyTreeMustBeAbsentFromClasspath`（classpath 整树缺席）+ `PackageHygieneTest`（legacy 双树 0 文件）
- **前端 `.dcs-*` 类名与 `--dcs-*` 设计令牌暂不改名，留给专门的视觉批统一处理**。理由与边界写清楚，别再重复讨论：357 处类名 / 75 文件 + 1094 处令牌 / 82 文件是**样式系统改名**，不是文字替换。**实测的绑定面**：
  - **JS 类名选择器 11 处 / 6 个文件**：`querySelector*` 9 处（含 3 处 TS 泛型写法 `querySelectorAll<HTMLElement>(`，旧口径漏报）—— `AssistantDrawer.vue:1129`、`AssistantWorkspace.vue:762`、`MsgFlow.vue:266/288/962`、`StatPanel.vue:442/461`、`TurnBlock.vue:943`、`util.ts:27`；`closest` 2 处 —— `ConfirmCard.vue:449`、`MsgFlow.vue:948`。**另有属性选择器 1 处**（`TurnBlock.vue:1735` 的 `[data-dcs-link]`）——属性名与类名是两套东西，改名时不受影响，但 `data-dcs-*` 若一并清理需同批处理。
  - **按类名做字符串匹配的前端测试只有 1 个文件**：`components/Assistant/md.test.ts:153/207`（断言 `class="dcs-link"` / `class="dcs-chart"`）。**它是响亮失败，不是静默地雷**——改名漏了它必红（把 `md.ts` 的 `dcs-link` 改成 `sd-link` → 该文件 1 红 40 绿）。
  - **`vite build` 与 `vitest` 都不报错的只有 JS 选择器那一半**（`HitlDock.vue` 类名改掉、`util.ts:27` 选择器不动 → build EXIT=0、vitest 278/278 全绿，但待确认停靠区静默失效）。
  - **`tokens.test.ts` 从不检查令牌名**：它的判定是 `if (/^\d/.test(v) && !FONT_OK.has(v))`——`var(--任何名字)` 不以数字开头，一律放行。真正钉住 `--dcs-` 的是 `tokens-baseline.json` 的 allow 键，而那是 **`.scss` 文件路径**（如 `src/assets/styles/dcs-ui-kit.scss|radius|0`）：**改 `.scss` 文件名会红，改令牌变量名不会红**。
  
  视觉批改名时必须：① 先补一条 **「`.dcs-*` 已清零」门禁（改前红 → 改名后绿）**，外加「每个被改类名必须同批改掉其选择器」的一一配对断言——**别写成「改前改后都绿」**，那种断言对「改漏了」零检出能力；② 同批改 JS 选择器与截图脚本；③ 走「样式改动必须视觉验收」全套（DOM 断言 + 截图 + 原生读图 + ≥2 种数据规模）。**在那之前，新代码允许继续用 `.dcs-*` 与 `--dcs-*`**（注意：这条开口本身没有门禁兜底，改名面只会越来越大，视觉批开工前先补 ①）。

---

## 数据面口径（PG / Redis）

> 本仓自带两个数据面 MCP：`dock-pg` / `dock-redis`（服务端本体在 `tools/mcp/`，随仓开源）。
> 连接信息永远只写进 gitignored 的 `.zcode/config.json`，绝不写进任何 git 追踪文件；
> 真实环境的地址与口令另见 `.workshop/plans/acceptance-prompt-*.md`（gitignored）。

**首次搭建（用户还没配过时，按此流程，不要跳步）：**

1. 检查 `.zcode/config.json` 是否已存在且含 `dock-pg`/`dock-redis`；`tools/mcp/*/dist/` 是否已构建。都在则直接用，跳过本流程。
2. **先向用户要连接信息再动手**，缺一不可：PG 的 host/port/库名/用户名/密码；Redis 的 host/port/db 索引/密码（可无）。禁止臆测地址、禁止拿其它项目的连接凑数。
3. 拿到后依次：`dist/` 缺失则进对应目录 `npm install && npm run build`（Node ≥ 20.19）→ 按两包 README 的模板写 `.zcode/config.json`（路径用仓库绝对路径）→ 提醒用户重启会话生效。
4. 装好后冒烟：`pg_query` 跑 `select current_database()`、`redis_command` 跑 `PING`，确认连的是用户给的库。

**日常使用口径：**

1. 本机没有 5432 的 PG、也没有 6379 的 Redis；yml 里 `127.0.0.1` 是模板默认，起后端必须带覆盖参数（见验收提示词铁律）。
2. 查本仓数据面**一律用 `dock-pg` / `dock-redis`**；会话里若同时挂载了默认库不属于本项目的其它 PG/Redis 工具，一律不用。
3. 库分工（开发环境）：**正式库 = `smartdock_shots`**（后端 8090、演示、截图、验收全用它；画像/分析取数与演示基线见「领域概念速查」）；**实验库 = `smartdock_scratch`**（只在这里做重建/破坏性测试）。同实例上除 `smartdock_` 前缀的库一律不许读写。
4. MCP 纪律：先列清单、再看列定义、后写 SQL；`pg_query` 每次一条、参数 `$1/$2` 绑定；DDL/DML 前先同条件 SELECT 验证影响面并等用户确认；行数估算不作数，真数用 `count(*)`。

**正式库保护（硬规则）：**

- `smartdock_shots` 是**唯一正式库**：禁止 `DROP` / 重建 / 清空 / 用 baseline 重新初始化；结构变更只走 `backend/script/sql/migration/*.sql` 增量迁移；不要用 baseline 重建正式库（会把库里的模型配置清空）。
- 动正式库前必须先备份到 `.workshop/evidence/db-backups/`（gitignored）：至少导出 `ai_config` / `ai_provider_access` / `assistant_model_setting` 三张表，能整库 dump 就整库 dump。
- 正式库的模型配置 / 厂商接入 / 默认模型设置已从旧库恢复；历史快照库已备份后删除，不要再建。
- 恢复进来的钥匙密文与本机 `SMARTDOCK_AI_CONFIG_KEY` 不匹配时，需在「AI 模型与钥匙 → 钥匙管理」重填厂商钥匙（DeepSeek / MiniMax / OpenCode / OpenRouter）；模型配置本身不用重配。
- dcs 相关一律不动：`dcs_mid`、`dcs_server` 两个库，以及正式库内的 `dcs_changelog` 等白名单表。

---

## 分支与提交策略

### 角色与权限

| 角色 | 文档 / 错字 / 版本号 | 代码 / 接口 / DB / 配置 |
|------|--------------------|------------------------|
| 维护者 | 可直接提交 `master` | 建议短命分支 + PR 自审；急修可直推，事后补说明 |
| AI 代理（本文件的约束对象） | 仅当用户明确说「提交到 master」才可直推 | 一律走短命分支或 worktree；产出 diff + 验证证据，**合并由用户决定** |
| 外部贡献者 | fork + PR | fork + PR（流程见 `CONTRIBUTING.md`） |

### 硬规则

1. `master` 永远保持可发布；新会话启动先 `git branch --show-current` 确认。
2. **AI 代理未经用户明确授权，不得 push、不得合并**；「改完」「继续」「看看」都不算授权。
3. 分支从最新 `origin/master` 切出，命名 `<type>/<简短主题>`（type 取 Conventional Commits 的类型）；**合并即删，不长期驻留**。
4. **Worktree**：一任务一分支，提交前先 `git switch -c <type>/<主题>`（detached HEAD 不能直接提交）；不许在 worktree 里检出 `master`；合并后删分支和 worktree。
5. 提交信息用 **Conventional Commits**（`feat|fix|docs|chore|test|refactor|perf|ci`），按业务批次拆分并写清人话 subject。
6. **多窗口并行纪律**：只 `git add` 自己改的文件；禁止 `git add -A` / `git add .`；push 前自查 `git diff --cached` 只含自己本次改动的文件；他人正在改的文件（如前端壳层 index.html / layout / changelog / AI 助手组件 / vite 配置）不碰。
7. 不许 `force push`、不许改写已推送历史；jar 会被运行中的后端锁住，**先停进程再打包**。

## AI 协作规则

### 1. 写代码前先想清楚
不要假装已经理解，也不要把不确定性藏起来。明确写出假设；不确定就问。需求有多种理解时全部列出，不要悄悄选一个。有更简单的做法要主动说明。该反对时要反对。

### 2. 简单优先
只写解决当前问题所需的最少代码，不做猜测式扩展。不添加用户没要求的功能；不为只用一次的代码设计抽象层；200 行能改成 50 行就回头简化。自检：资深工程师看到会不会觉得过度设计？会就删减。

### 3. 外科手术式修改
只碰必须修改的地方，只清理自己造成的问题。不顺手"优化"旁边的代码、注释或格式；不重构没坏的部分；匹配项目现有风格。发现无关废代码可以提一句，不要直接删。检查标准：每一行改动都应能追溯到这次请求。

### 4. 目标驱动执行
把任务转成可验证的目标，再循环到验证完成。"加校验"→"先写非法输入测试，再让测试通过"；"修 bug"→"先写复现 bug 的测试，再修到测试通过"；多步骤任务先写简短计划：`步骤 → 验证方式`。**修复类必须走完红绿闭环：修前稳定变红（同一测试连跑 2 次都失败）→ 修后同条件变绿 → 撤回修复又能变红（只在工作区临时还原被修文件取证，跑完立即恢复，不进提交）**——少这一步就分不清「修好了」和「这条测试本来就没在测它」。纯视觉、或写不出测试的修复，用 §5 的 DOM 断言或活体断言做等价的「红」（修前跑一遍必须失败），并按「前端修复全流程」进对比页。

### 5. 质量门禁（每批收口必过）

**四条红线（结论）：**

1. 后端编译 + 单测全绿（新增功能必须配 `@Tag("local")` 纯函数单测，参照 `AnalyticsSessionizerTest`）
2. 前端 `vite build` 过
3. **活体验证**：起服务实测，禁止「API 通 = UI 可用」；浏览器**双视角**（超管 + 普通用户）权限实测，尺寸覆盖 **1920 / 1440 / 390** 三档；切账号先清 localStorage
4. 测试数据用独立 eventUid 前缀，验完删除并 rebuild，**口径复原到演示基线（见速查表该行）**；统计断言落到具体数字，不许「看起来有数据」

**配套细则：**

- **样式改动必须视觉验收**：改 CSS/样式/图表/颜色/布局，写完后走 DOM 断言（`getComputedStyle` 实际值，attribute 值≠渲染值）→ 截图 → **当前模型直接用 Read 打开图片目检**（模型支持图片输入时不调视觉 MCP）→ 至少 2 个不同数据规模回归，缺一不可。仅当模型不支持图片输入或用户明确要求时才降级到视觉 MCP。SVG 样式一律 `:style` CSS 对象（见 frontend/AGENTS.md 铁律）
- **界面验收固定三档**——**1920×1080 大屏 + 1440×900 桌面 + 390×844 手机**；出板门禁、对比页门禁与落地验收都跑 1920 档（`scrollWidth == innerWidth`、逐元素 right 扫描 0 越界、关键页/弹层截图 + 模型原生 Read 读图）。
- **防重复验收 / 双视角矩阵**：凡写进交付验收清单的步骤（哪个账号→哪个页面→点什么→应看到什么），交付前必须自己按**完全相同的步骤**走一遍，每个"应看到"亲眼确认；涉及权限/可见性/状态的改动至少验两个视角（超管 + 普通用户），只测超管等于只测一半；**首次路径**（清缓存冷启动）也要走
- **界面变了顺带刷 README 截图**：动了用户看得见的界面（壳层/首页/画像/分析/助手），收口前跑 `cd frontend && node scripts/readme-screenshots.mjs` 重拍 6 张（4 段核心动作 GIF + 2 张静态图，1440×900 亮色）并更新图注版本号；演示库用 `backend/script/demo/seed-internal-ops-demo.js --days 30` + 「数据分析→重建汇总」刷新（内部协作故事，uid 前缀 demo-io-），跨天/换参重播前先按 `demo-io-` 前缀清旧数据，口径回到新基线（见「领域概念速查·演示基线」行）。旧 seed-analytics-demo.js 是退役的访客故事版，仅留档不再作为基线
- **替换已用顺手的界面须满足五条**：零操作默认价值 / 旧能力不倒退 / 核心路径 ≤2 次点击 / 真人可用 / 并行灰度过渡——不满足就别替换
- 修复类提交必须在更新日志页补人话条目（≤3 条，类型=新增/优化/修复）并验收首位徽标；日志是数据库驱动（`dcs_changelog`，草稿→发布→通知），操作口径见 `frontend/AGENTS.md`「更新日志铁律」
- 人话日志追加 `.workshop/logs/`；选择题一律做 HTML 拍板页（归档 `.workshop/plans/`，不写会话目录），**答案唯一通道 = 用户在对话里明说**
- **改了 `deploy/converter/worker.py`（转换工人）就要手工跑它的测试**：`cd deploy/converter && python -m unittest discover -s tests`——它是 Python，不在 Maven / vitest 任何一道门禁里，仓里也没有 CI 替你跑。Windows 上「整组杀」那条按设计跳过，改动碰到它时到 Linux 机器上再跑一遍

**取证与结论口径（审查报告 / 子智能体交付 / 缺陷定性适用，界面与文案微修豁免）：**

- **缺陷定性必须交叉实证——亲读代码 + git log + 存量数据 + 运行实证四路对质；结论按证据等级分四档**：①测试确认（附一个在当前主干上失败的测试）②测试证伪（有效产出，同样写进报告）③源码追踪确认（写明为什么写不成测试）④未验证（写明缺的具体条件，不许笼统写"需要环境"）。四档不许越级：静态推理只能说「存在这条路径」，测试只能说「给定输入下确实会错」，**只有运行时日志能说「线上真的发生过、多频繁、多大」**。审查报告（多席审查/子智能体）是**线索不是结论**，未经实证不得当 bug 修，也不得把未复现的问题谎报为已修。
- **档位必须落纸，不标 = 没验**：每条缺陷结论、每个修复提交，都要在人话日志 / 审查报告里写明四档中的哪一档 + 红绿闭环结果。各次评审攒下的「未验证」清单 = 测试基础设施的待办，不许当成"AI 能力不行"糊过去。
- **「无问题」结论必须可审计**：写「无问题 / 已确认安全」时，同条列出已检查路径（带行号）和**明确没查的高风险区**（没有就写「无已知未覆盖区」，不许留空、也不许用「看起来没问题」这类模糊话术替代——那是另一种谎报）；越权 / 注入 / 数据损坏类安全结论，还要说明最明显的反例为何不成立。
- **多席一致 ≠ 正确**：多个席位读同一份 diff、缺同一份背景，会在同一个地方错得一致——「N 席一致」只是重合度，不是通过标准，每条仍按上面四档逐条实证。机制级防法是**给各席不同视角的检查单**（并发 / 契约 / 事务 / 越权各一席）；同题多模型复算可以做交叉验证，但不能当验讫章。
- **审查报告必须写清两件事**：①**审的是哪份代码**——开头写基准 commit hash（或注明「含未提交工作区改动」），仓库状态断言（谁被纳管 / 是否已提交 / 有无冲突）必须附在真实分支上执行过的命令与输出，PR 网页 diff 只显示部分真实改动，评审前先在本地三方 diff 核验；②**检索有没有退化**——索引失败退化成 grep、或只读了部分文件就下结论，要在报告里写明（这是检索退化，与「常用命令」节的工具降级是两回事）。
- **测试变绿 ≠ 问题解决**：改断言、把依赖换成永远成功的替身、跳过用例，都会**改变验证范围**——必须写明理由和覆盖变化，并**至少再举一个同类输入 / 场景验证修复同样生效**（或写明为什么全仓只有这一处），确认修的是一类问题、不是一个 case。测试通过只证明给定环境与断言内的行为成立，既不能推出线上已发生，也不能推出系统整体正确。

### 6. 拍板页与计划文档规范（总-子两层 + 全程可见）

**文档分两层**：
- **总拍板 HTML + 总计划 MD**（每条工作线各一套，如 `20261021-ability2-master-plan.md`、`phase2-master-plan.md`）：跨批次路线图与唯一总账。**每批收口必须回刷总计划状态（打勾+提交锚点）**——只回填拍板页/日志、漏刷总账 = 与漏交代码同罪。
- **多个子拍板 HTML + 子计划 MD**（每批开工前各出一份，只写 `.workshop/plans/`，不写会话 viz 目录）。

**前置铁律**：**每次开发新需求，动手写代码前必须先出拍板 HTML**——没有板不开工；板的每道题（含纯后端题）都要**头脑风暴 2-3 个方案**比出最佳推荐，不是只有界面题才给选项。很小的修补可豁免，但「新需求/新批次/改口径/改交互」一律不豁免。

**子拍板页硬规矩（缺一即返工）：**
1. 每题头脑风暴 **2-3 案 + 标出推荐案 + 人话 why/risk**，禁止单案直接给推荐。**后端题同样适用**：接口设计/表结构/并发策略/迁移路径都要摆出候选方案对比后再推荐，写清每案代价与风险。
2. **零黑话**：面向用户全用大白话；术语要么不写，要么括号一句白话解释。问题清单、流程图、表格单元格全都要过这一关。
3. 出板前**先调研美化 skill**（如 design-taste-frontend）按其法则排版：手机档零横向溢出、状态用文字徽章、**模型原生读图验收**（Read 打开截图）后才发。
4. **涉前端的题必须带「修复前后模拟 UI」对比**（手绘 HTML/CSS mock 即可，标注"示意图，落地后换真机截图"）。
5. 板尾写修订记录（何时补过什么、为什么）。
6. **板结构必备**：①**执行流程节**（这批活按什么顺序做、每步怎么验收）；②**问题清单列表且可点击**（锚点导航，从清单点题号直达对应小节，答完可回看）；③题号/结论/已修复状态用文字徽章一目了然。
7. **选项编号一律用阿拉伯数字 1 / 2 / 3**：不用甲乙丙——对话里念得出、回执写得清（`Q1-3`、`Q2 改成 2`）。已拍板/弃用这类状态用文字徽章（`已拍 · 专家`、`弃`），不占用编号。
8. **每个选项都要有自己的真界面**：不许只给推荐那一案画图、其他案只写文字。同一题的各案用同一套数据、同一尺寸（1440×900），并排比得出"哪种看着舒服"；正文里说清差在哪几行，别让读者自己找。至少含一个「现状/原样」对照案时，明确标"不是推荐"。
9. **会话内浮层类方案要证明数量够了**：列表类入口不能只摆 3-4 条演示——按真实数据量摆满（本仓演示基线 8 位专家 + 通用），并给搜索/分组；截图里数得出条数。
10. **板 HTML 骨架照 `docs/agents/board-skeleton.md` 写**（header / 01 前后对照 / … / 10 修订记录 / footer 回执串，图片一律可点开原图）；图用真图形库（规矩 12），门禁必过（规矩 11）。
11. **出板门禁（每次必跑，脚本留 `.workshop/tmp/`）**：1920、1440 与 390 三档 `scrollWidth == innerWidth`、逐元素 right 扫描 `bad=[]`、`#q0..#qN` + `#qlist` 锚点全存在、所有 `<img>` `naturalWidth>0`、`pageerror`/console error 为空；再对改动节做分区截图，**模型原生 Read 读图**过一遍。门禁全绿后才发板；文件**只落 `.workshop/plans/`**（不写会话 viz 目录、不做双写、不校 md5 副本）；旧板顶部加"已被 vX 取代"横幅，只留档不收新回执。
12. **流程图必须用真图形库画，不许用文字节点凑**：本地已装 `drawio-skill`（另有 mermaid 可用）；每批证据节的执行流程图、调用链图一律导出 SVG 嵌板（`<img>` 指向 `.workshop/plans/assets-*/x.svg`），画完**原生 Read 打开 SVG/PNG 目检**一遍；用 `<div class="fnode">` 堆箭头只算草稿，不算交付。

**新需求三道内容关：**

> **为什么只钉产出**：拿一份真实需求的七题板实测 `before-you-build` / `opportunity-solution-tree` / `write-spec` / `strategy-red-team`（单一模型、单一需求）——照技能**没有多找出问题**，多给的只有下面三样板面原本缺的东西。所以表里钉的是产出，技能只是照着做的范本：技能没装、调不动，照「必须产出」那一列做即可。这三关只管出板、发板、写子计划，写代码 / 审查 / 验收用不上；很小的修补照前置铁律豁免。验过有效：同一做法在那份旧板上跑一次，17 处读原文就能定的问题查出 14 处——这类问题版面门禁一样也查不出来。

| 时刻 | 必须产出 | 照哪个技能做 |
|------|---------|-------------|
| **出板时** | ① 板头加一小节**「怎么算做成了」**：1-3 个量得出来的数（现在多少 → 目标多少 → 多久后量）；实在量不出来就写明为什么，换一个量得出来的。② 每题推荐案的 `.risk` 下加三句：**最可能先垮的一个假设**、**最便宜的验法**（半天内能做：读代码 / 跑探针 / 查数据）、**到什么程度就不做或换案** | `write-spec`（①）；`strategy-red-team`（②）；`before-you-build` 是红队的子集，不单独用 |
| **发板前**（先挑刺改板，改完再过硬规矩 11 的版面门禁——门禁认的是改完后的板） | 对全板推荐案**挑刺一轮**：先替推荐案把它说到最强（不许歪曲它），再写清「什么情况下它会垮」。查三类：板上前后打架、该写没写（权限 / 租户 / 并发 / 花费 / 清理 / 和 `docs/roadmap.md` 的「明确不做」对账）、和代码事实或 git log 打架。读原文能定的当场改板；要跑一次才知道的进问题清单并标「待实测」；改了什么记进板尾修订记录 | `strategy-red-team`，调用时**明说「全文中文大白话」**——它的模板带英文标签，会原样漏进产出，违反硬规矩 2 |
| **回执后写子计划** | 三节带齐：**成功指标**（板头那组数抄下来）、**不做清单**（板上「明确不做」+ 回执时新砍的）、**待答问题**（每条写谁来答、挡不挡开工）。成功指标同步抄进 `acceptance-prompt-*.md`，收口时逐条对数，还没到该量的时候，写明哪天量。不要整份照搬成需求文档——其余几节和子计划 / 工程拆解 / 验收提示词重复 | `write-spec`；它会让你「对话式追问用户」，追问一律并进板的待答问题，不单独弹问 |

题是「值不值得做 / 先做哪块」这一类时，出板时再加两样：一个可衡量的结果（现在多少 → 想到多少）、一个事先说好「指标到多少算成」的小实验（`opportunity-solution-tree`）；手里没有使用数据或访谈，就标明「这是假设」。

三道关的产出照这个填空（每项一行，缺项算没做）：

```
出板时，板头写：
现在：〈指标〉 = 〈现值〉 ｜ 目标：上线后 〈N〉 天到 〈X〉 ｜ 量法：〈哪张表 / 哪个页面 / 哪条 SQL〉
推荐案补三句：
最可能垮的假设：〈一句〉 ｜ 最便宜的验法：〈半天内能做的一件具体事〉 ｜ 放弃标准：〈出现什么就不再推它〉
发板前挑刺，逐项打勾：
- [ ] 板内前后打架
- [ ] 该写没写（权限/租户/并发/花费/清理/roadmap 对账）
- [ ] 与代码事实或 git log 打架
```

### UI 拍板、模拟对比与防返工硬规矩

1. **先信息架构，后数据结构**：涉及页面结构 / 导航的板，先写用户任务（在哪找、点几步、看到什么、改完影响谁）；数据作用域、权限、表结构只写进依据节。内部不存在的实体不得做成界面导航，不把后端概念直接变成左栏。
2. **一板一主题，≤8 题；审查只进附录**：超过 8 题必须拆板或先开子板；多席审查 / OCR 的 P0–P2 清单翻成一句人话后进附录 / 待办，不把类名、行号堆进题面，不靠追加题号把板撑大。
3. **同一时间只留一张主在办板**：新板发出时，其余板必须标《排队 / 暂缓 / 已被取代》；被取代的旧板顶部加横幅，正文只保留当前结论，旧话、审查过程和版本历史进修订记录或折叠区；页头 lede ≤5 行，先给结论和推荐。禁止两张板同时写「等回执」让用户和代理猜。
4. **必须交「全部按推荐后的整体界面」**：除每题选项图外，至少 1 张 1920 + 1 张 1440 + 1 张 390 的整合原型，按 5 个真实任务走查（找到 → 进入 → 修改 → 保存 → 切回），每步 ≤2 次点击；拿不出整版方案不发板。
5. **模拟修复前后五条**：
   - **修复前用真机截图，不用手绘**；新页面才允许纯模拟，并标注「示意图，落地后换真机截图」。
   - **同尺寸、同数据、同组件规格**：基于真实组件 / 样式 / 令牌画，禁止画当前组件做不出来的效果；需要新组件就在拆解里列出。
   - **模拟图只画方案，不冒充验收证据**：落地后必须换真机 1920 / 1440 / 390（管理员 + 成员）截图；对比页写清改了哪几行、每步点几下，不只看两张图。
   - **覆盖关键状态**：正常 / 空态 / 加载 / 失败 / 无权限至少各一，不能只画有数据的好看状态。
   - **数据与操作必须对得上真实接口 / 权限**：图上的按钮、字段、状态要能落到真实接口和权限；落不了地的不画。
6. **主观效果必须让用户提前看真机**：涉及页面结构或超过 3 题的大改，回执后先出 1 页「最终改法 + 改哪些页 + 不改什么」的复述，并拿一个真实分节做纵切原型（真实组件 + 真实接口 + 1920/1440/390 截图）给用户看；确认后才批量铺开。禁止全部做完再让用户第一次看到真机。
7. **用户原话先复述「我理解你要的是 X，不是 Y」**：对「只留个人设置」这类容易被字面放大的话，板上写清反例；新板与旧板冲突时回改旧板状态并标明取代关系，不让两版结论并存。
8. **回执与范围纪律**：「按推荐」只对板上明确列出的题生效，板外话题 / 审查新发现不算施工令；发现新问题只登记待办，不顺手塞进本次范围；施工前用一句话复述本次范围与不做清单。
9. **成功指标至少一条是体验结果**：不能只有「接口返回 X / 左栏 N 项 / 0 溢出」；要有「任务全走通、无嵌套旧面板、无重复说明卡、无『去××管理』死胡同」，收口按用户原话逐条打勾。
10. **能写成门禁的必须写成门禁**：出板门禁查题数、整合原型、模拟图标注、禁用词；落地门禁查真实路由 / 真实组件截图 / 双角色三尺寸（1920 / 1440 / 390）/ 空态错误态。规则文件只写通用规则，不写案例文件名、日期案例和长路径（案例留在 `.workshop/logs/`），避免每次会话把上下文带满。

**界面元素授权与对账铁律**：

1. **来源只有两类**：用户本轮对话里的明确要求，或拍板 HTML 逐项列出的题面 / 选项文字。板上没有逐项写出的可见 UI（按钮、开关、徽标、角标、chip、标签、图标/logo、分组标题、额外说明文案、页签、菜单项、toast）一律不加。旧代码已有、参考产品（ZCode 等）有、旧 mock / 旧截图里有、执行计划里顺手补的拆解、模板占位——**都不构成授权**。
2. **「按推荐」不等于全权授权**：只对板上题号和该选项明确写的做法生效，不授权把 mock 图里混入的旧页面元素、旧基线组件、未列细节一起落地；板外发现 = 只登记待办，不塞进本次范围。用户先前已要求删除的界面元素不得因「旧基线里还在 / 仿 X / 1:1 照做」重新出现，加回必须用户本轮明确发令。
3. **施工前先写「可见元素来源表」**：本次新增或改动的每个用户可见元素逐项标注来源（板题号+选项 / 用户原话 / 既有基线且用户同意保留）；找不到来源就删掉或停手问，不能先做再说。执行计划与板逐项对账，计划里冒出的新 UI 先回板确认。
4. **后端概念不上界面**：作用域（个人 / 本租户 / 平台级 / 租户）、权限串、表名 / 字段名等后端概念不得自作主张变成页面徽标、角标、标题 chip、左栏分组或说明文案；界面只写用户任务语言（对齐本节第 1 条）。标题旁不补未经板上确认的角色 / 作用域 / 只读徽标（「只读」等状态说明按板面明确写法呈现，不叠额外 chip）。
5. **收口双对账（能写成门禁的必须写成门禁）**：对 `git diff` 新增/改动的模板做「元素 ↔ 来源」逐项对账，再用真机 DOM 断言 + 1920/1440/390 截图 + 模型原生 Read 读图复核是否有无来源元素；发现多出的先删再验并登记日志坑位。关键约束（如左栏无作用域徽标、工具栏无未授权开关）补成源码接线守卫测试，使复活时必红。

**前端修复全流程可见（三步缺一不可，收口硬门禁）：**
①拍板/计划阶段给修复前后**模拟 UI** 对比 → ②动手前先截**真机修复前**截图存 `.workshop/evidence/` → ③修完截**真机修复后**截图，出**前后对比 HTML**（落 `.workshop/plans/`）+ 人话描述改了什么。**修复收口 checklist 必含「对比页已出」一项**；纯后端修复无界面变化的，以单测/活体断言锚点在对比页中说明。

**踩坑登记与防再犯：**
- 每个坑（遗漏/假绿灯/静默失败/文档停更）登记人话日志「坑位」节，必须写**机制级防法**（硬门禁/断言/checklist 项），不接受"下次小心"。
- 已固化教训示例：总账停更→收口 checklist 加「回刷总计划」；单案题/缺 mock→本节硬规矩 1/4；收口承诺的交付物（如 PR 链接）逐条对照子计划勾销，防口头漏给；测试数字双计数（478）→一律以去重后真数（239）为准勿引旧数；vitest 时长突变=死循环探测器；五审漏对比页→收口 checklist 加「前后对比页」；**`@Tag("p0probe")` 探针组不在任何常规门禁里**（`backend/pom.xml` 两个 profile 的默认组只有 `local` / `dev`，必须显式 `-Dsurefire.groups=p0probe` 才跑）→ 探针测试可以红很久没人发现；**每批收口都必须显式跑一遍 `p0probe` 组**，跑完把失败清单与 `.workshop/plans/20261212-p0probe-known-red.md`（50 条环境性已知红基线：2026-12-12 的 47 条 + `G5QuotaTest` 2 条 + `G4SecurityTest` 1 条，2026-12-30 起口径）diff——新增红必须逐条解释，不许只看 `local` / `dev` 绿就宣布收口。

### 7. 子智能体节奏纪律

1. 除用户在对话里明确要求“催办 / 催交 / 问进度”，主代理不得主动向子智能体发送任何催促、催收或缩范围消息；包括“进度同步”“请汇报进度”“请交最终报告”“立即”“尽快”“不要继续扩展”“预计多久”等变体。
2. 等待期间主代理只做两件事：自主推进不依赖它的工作，或通过文件改动、进程、任务通知判断状态；不反复查，也不隔一会儿发一条消息。
3. 只有子智能体主动来问问题或报阻塞时才回复；只答问题、给决策，不夹带催促。
4. 防跑偏靠派工时写清范围、验收标准、必跑门禁和“完成后直接交最终报告，无需中途汇报”，不中途缩范围。
5. 误发催促后立即撤回，并明确告诉该子智能体“按原质量要求完成，不要为了交卷跳过步骤”。
6. 每次派工提示词末尾固定一句：“按原工单完成全部实现、红绿/撤回验证与门禁后再交最终报告，不需要中途汇报进度。”

---

## 常用命令与工具清单


> 环境变量、后端构建/启停、单测、前端命令、测试账号、连接串，全部见
> `.workshop/plans/acceptance-prompt-*.md`（gitignored，敏感信息只在 .workshop 内）。
> **端口铁律（开发机，多路并行例外）**：
> 默认 / 验收 / 云端固定：前端 **5188**、后端 **8090**；云服务器端口不得改。
> 本机四路并行时按路分配，允许范围：前端 **5188–5197**、后端 **8090–8099**；默认主仓 5188/8090，其余路登记在各自仓根的 `AGENTS-LOCAL.md`，不得两路占同一端口。
> 前端 `npx vite --port <本路端口> --host --strictPort` 直起（strictPort：端口被占就报错清理，不许自动跳号），并用 `VITE_API_PROXY_TARGET=http://localhost:<本路后端端口>` 指向本路后端；重启前端前确认旧实例进程已退（Windows 下 npx 的 vite 子进程会残留占端口）。
> 后端用 `SMARTDOCK_SERVER_PORT=<本路后端端口>` 覆盖 `backend/script/bin/start-backend.sh` / `backend/script/bin/start-backend.ps1` 的默认 8090，或直接给 java 命令传 `--server.port=<本路后端端口>`（不要重复追加同一参数）；每路测试/部署完必须停掉本路前后端端口并复核无监听。未说明多路的文档 / 提示词 / 验收步骤只写 5188 / 8090。
> **进程卫生铁律**：ZCode 每开一个会话/子智能体会拉起一套
> `cmd → npx → node` MCP（vision/z_ai/playwright/context7/dcs-pg/dcs-ssh），Windows 下
> 子智能体结束后包装器不一定回收；多席审查/工作流跑多了会堆出上百个孤儿进程。
> 每批收口/长会话结束必须跑 `.workshop/scripts/cleanup-stale-mcp.ps1 -Hours 6`
> （默认只清 npx 系、保留当前会话；连旧 dcs-pg/dcs-ssh 一起清加 `-IncludeDcs`），
> 并 `netstat` 复核本路前后端端口已无监听（未跑多路时除 5188/8090 外无项目监听）。
> **禁止**用 `python -m http.server` 等临时静态服务看拍板页——直接 `file://` 打开，
> Playwright 用 `page.goto('file:///...')`；此类服务既违反端口铁律，也会留孤儿进程。
> 高频入口：`.workshop/tmp/package-backend.ps1`（mvn 打包，内部已带本地仓+JDK21）、
> `.workshop/tmp/start-backend-8090.ps1`、前端 `npx vite --port 5188 --host` 直起。
> 文档一致性门禁：改过本文件 / README 截图口径后跑 `cd frontend && npm run check:agents`
> （机械核对 AgentScope 版本锚点、截图张数、文档里的文件路径是否真实存在；红=有过期描述）。
> 工具降级（默认无 MCP/skill）：数据库 node+pg 或 psql（`PGCLIENTENCODING=UTF8`）、HTTP curl/node fetch、
> 浏览器优先 playwright MCP 否则 .workshop/tmp 自建、调研 fetch 官方文档站；选型结论写人话日志。
> **读图铁律**：当前模型支持图片输入时，截图核验直接用 `Read` 打开 PNG/JPG，禁止默认绕道视觉 MCP；仅当模型不支持图片或用户明确要求时才调用视觉 MCP。

## 常用推荐 skill 清单（按场景，实战检验过的优先）

> 用法：Skill 工具按名调用；本清单是「常用+推荐」不是全集。标「必用」的是本仓硬性要求或高频必用。

| 场景 | 推荐 skill | 一句话说明 |
|------|-----------|-----------|
| 必用 · 改前端 UI / 出拍板页 | `design-taste-frontend` | 每波动前端 UI 必先读（管理台走 app-screens 模式：安静边框/小标签，禁渐变辉光） |
| 写/改 Element Plus 组件 | `el-dialog` `el-form` `el-table` `el-select` `el-date-picker` `el-drawer` `el-upload` `el-tabs` `el-message-box` | 每个部件一页坑谱（props 静默降级/teleport 样式/空串当空值等，都是本仓踩过的） |
| EP 主题与设计语言 | `element-plus-design-color` / `-typography` / `-layout` / `-border` / `element-plus-theming` | 动主题令牌/字号档位前先过一遍，防半像素字号回潮 |
| Vue 代码质量 | `vue-best-practices` `vue-pinia-best-practices` `vue-router-best-practices` | 改 store/路由/组件前扫一眼，少走弯路 |
| 调 Vue 疑难 | `vue-debug-guides` | 响应性/生命周期类怪象先查这里再动手 |
| 必用 · 出拍板页前头脑风暴 | `brainstorming` | 每题 2-3 案的素材来源；配合 §6 出板规范 |
| 必用 · 新需求出板 / 发板前挑刺 | `strategy-red-team`（`before-you-build` 是它的子集，不单独用） | 做法与必须产出见 §6「新需求三道内容关」；调用时明说「全文中文大白话」，它的模板带英文标签 |
| 必用 · 回执后写子计划 | `write-spec` | 只借三节（成功指标 / 不做清单 / 待答问题谁来答）；它的追问并进板的待答问题，不单独弹问 |
| 值不值得做 / 先做哪块的题 | `opportunity-solution-tree` | 可衡量的结果 + 一个事先说好「到多少算成」的小实验；没有使用数据就标明是假设 |
| 必用 · 自我 grill / 审查自己 | `grill-me` `grilling` `grill-with-docs` | 收口前拿这三把刀拷问自己的方案与 diff |
| 代码审查协作 | `requesting-code-review` `receiving-code-review` `review-agent` | 派审查席/接审查报告时的姿势（报告是线索不是结论） |
| E2E / 活体验证 | `webapp-testing` | Playwright 走查、断言、截图的套路 |
| 调试系统性问题 | `systematic-debugging` `verification-before-completion` | 先复现再修；完成前逐条验证不靠感觉 |
| 计划与执行 | `writing-plans` `executing-plans` `planning-with-files-zh` | 批次计划/跨会话续作时用 |
| 截图还原成代码 | `image-to-code` | 拿设计稿/竞品截图还原页面 |
| 会话内可视化 | `visualize` | 出 HTML 可视化卡片（对比页/示意图），落 `.workshop/plans/` |
| 必用 · 画真流程图 / 架构图 | `drawio-skill` | 流程图必须用图形库画（drawio 导 SVG 嵌板），不许拿文字节点凑；另有 mermaid 可用 |
| 文档协作 | `documents:docx` `doc-coauthoring` | 交付 Word 类材料 |
| 工作流编排 | `dynamic-workflows`（先读 skill 再写脚本）`dispatching-parallel-agents` `subagent-driven-development` | 多席并行审查/跑批时用；工作流必须用户明说才开 |
| 造轮子 | `skill-creator`（做新 skill）`mcp-builder`（做 MCP 工具） | 沉淀可复用能力时 |
| 物料图 | `imagegen` `banner-design` `brand` | README banner/图标类 |

**纪律**：skill 是参考输入不是挡箭牌——结论仍要落到「计算样式断言 + 截图 + 原生读图」三件套；调用了什么 skill、采纳/拒绝了哪条要写进人话日志。

---

## 外部智能体源码参照库（本机只读）

> 已移到 `docs/agents/external-code-references.md`：外部参照仓清单（放在仓外的 `<参照目录>`，本机只读）、版本锚点、各自对应本仓哪里、按任务速查与「不纳入」清单，全在这一页。
> 三条纪律（**只读**、**许可证分层**、**版本只作对照**）随页搬走，口径不变：AGPL-3.0 / GPL-3.0 / Open WebUI 自定义许可的仓只读，**严禁把代码转录进本仓**（本仓 Apache-2.0）。
> 改 AI 助手、智能体引擎、会话 UI、模型渠道之前先看这一页；目录不存在就跳过，不写进 CI / 脚本 / pom。

---

## 当前入口（新会话先看）

- 仓库根 = 当前 Git 工作树根（见文首「工作区与路径口径」）；默认开发分支：`master`；维护者可直接提交，AI 代理走短命分支/草稿、合并由用户决定（见「分支与提交策略」）
- 二期计划入口：本地工作区的 `.workshop/plans/phase2-development-plan.html`（二期各批次 + 一期遗留清零表；仅主工作树有）
- 最近发生了什么：`git log --oneline -10` + 本地工作区的 `.workshop/logs/phase2-profile-analytics.md` 尾部
- 每批开工前先出拍板页（选择题进 HTML，不弹问答、不臆测；出板规范与三道内容关见 §6）；二期批次顺序：采集质量 → 分析深度 → 画像运营化 → 多实例 → 安全合规 → 体验交付

---

---

## 命名与令牌规矩

> 落地口径写在这里；与本节冲突的旧写法一律以本节为准。

### 包名与目录：域优先

- **后端**（Q1=1、Q2=1）：新代码只进 `com.smartdock.<域>.<层>`。
  - 域：`profile` / `analytics` / `aibilling` / `filesecurity` / `assistant` / `shared`
  - 层：`controller` / `service` / `mapper` / `domain/bo` / `domain/vo` / `config` / `query` / `protocol` / `engine` / `tools` / `support`
  - **禁止新开层优先包**：`com.smartdock.controller.*`、`com.smartdock.service.*`、`com.smartdock.mapper.*`、`com.smartdock.domain.*` 是 ai-billing / file-security 的历史形态，**冻结**——不新增文件、不把别的域往里搬。
- **两套根包隔离**（Q2=1）：`org.dromara.*` 是底座与助手主线，**老的不搬、只在必要处改**；新域代码进 `com.smartdock.*`。不要为了「统一」做一次 600 文件的大搬迁。
- **前端**：`views/<域>/<页>.vue`、`api/<域>/<资源>.ts`；跨页复用件进 `components/`，域内专用件留在域目录下。

### 入参 / 出参后缀：四件套

（Q3=1）`*Bo` 进（接口入参）、`*Vo` 出（接口出参）、`*DTO` 跨模块传输、`*Query` 查询条件。
不再新增 `*Request` / `*Response` / `*Command`；存量文件名不动（改名的收益是零，代价是 import 全线变红）。

### 令牌：六档字号、四档圆角（有测试守着）

（Q4=1）规矩在三个文件里，缺一不可：

- 定义：`frontend/src/assets/styles/dcs-tokens.scss`（字号 12/13/14/15/20/26；圆角 2/4/8/12，胶囊 999px）
- **门禁**：`frontend/src/assets/styles/tokens.test.ts` —— 扫 `src/**/*.vue` 的 `<style>` 与 `*.scss`，命中档外**字面量 px** 就失败并报 `文件:行`（`var(--dcs-*)` 令牌写法放行）
- 存量豁免：`frontend/src/assets/styles/tokens-baseline.json`，**只减不增**——修掉一处就删一行（残留行会被第二条用例抓出来），**新代码不许往这里加**

### 视觉落地范围（Q6=1）

范围只含**独立工作台三页**（`/agent`、`/agent/settings`、`/agent/automation`）与设置页记忆节；`/ai/*` 业务壳不在范围内（除品牌标与全局主色外，视觉一律不动）。

### 工具 / 技能 / MCP 权限（Q12=1）

停在「接口 + 角色 + 租户」三层，**不做按人开关**：接口层 `@SaCheckPermission`，运行时层 `ToolIdentity` 三档 + 租户 `tool_gate`（执行点 3 处：`AssistantSkillGateMiddleware` / `AssistantSkillUsageMiddleware` / `AssistantMcpController`）。要收紧能力就改角色或租户闸，不给个人开口子。

## 兜底提醒

- 切到弱模型时，强约束已是 checklist / 编号列表形式，不易遗漏
- 用户偏好 / 项目记忆写到 ZCode 记忆目录（feedback、project 类型）
- 大决策同时反映到 commit message，不只留在对话里
- **三句判断**（引自美团技术团队《分布式存储 AI Coding 实践与边界》）：AI 把瓶颈从「写」移到「验证」；AI 的错误大多不在代码里，而在代码之外（运维流程、设计决策、团队约定）；流畅不是证据、一致不是正确、变绿不是解决——后两条已固化为 §5 规则。
