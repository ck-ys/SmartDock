<p align="center">
  <img src="docs/images/hero-r7.png" alt="SmartDock：把 AI 助手，接进你的业务系统。开源智能体工作台，能查真实数据、能走真实流程；右侧是当前版本的真实工作台界面" width="100%">
</p>

<p align="center">
  <b><a href="#快速开始">10 分钟跑起来 →</a></b> ｜
  <a href="docs/project-summary.html">当前版本一页看懂</a> ｜
  <a href="README.en.md">English summary</a>
</p>

**SmartDock 是一个开源的智能体工作台**：在对话里查真实数据、走真实业务流程；技能用 Markdown 写，点一下就能开工；写操作默认先确认再执行。同一进程里还带一套可独立使用的用户画像与行为分析引擎。Apache-2.0。

## 六个能落地的能力

### 1. 对话查真实数据

提问「我有哪些待办？」，模型调业务查询工具，流式给出回答；工具步骤、耗时与积分消耗全程可见。

<p align="center">
  <img src="docs/images/screenshots/01-workspace-ask.gif" width="760" alt="工作台真实问答：输入「我有哪些待办？」，助手调待办查询工具后回答当前没有待办，并显示工具步骤与积分消耗">
  <br><sub>图上实际发生：提问 → 调待办查询工具 → 回答「您目前没有待办任务。」→ 展开工具步骤。</sub>
</p>

实现与接入方式见 [智能体引擎](docs/agent-engine.md)。

### 2. 技能：点一下，填好问法

技能是一个 `SKILL.md`：`description` 常驻目录，正文用到才读；在能力中心改完，下一轮会话直接生效。

<p align="center">
  <img src="docs/images/screenshots/02-workspace-skill.gif" width="760" alt="技能卡真实操作：点击「写周报」卡片后，输入框自动填好该技能的问法，但不会替用户发送">
  <br><sub>图上实际发生：点击「写周报」技能卡 → 输入框自动填入完整问法，发送键仍然留给使用者。</sub>
</p>

技能格式、三层装载与角色/租户双闸见 [智能体引擎](docs/agent-engine.md)。

### 3. 写操作先确认再执行

默认「先问」档下，写工具在真正落库前停下来出确认卡，写明这一步将改什么；取消不会产生变更，确认后才执行并留审计。

<p align="center">
  <img src="docs/images/screenshots/03-workspace-hitl.png" width="100%" alt="写操作确认卡：创建任务草稿时先停下来等待确认，卡片写明确认后会修改真实数据，提供取消与确认执行按钮">
  <br><sub>图上实际发生：请求创建任务草稿 → 等待确认 → 出现「确认要执行这个操作吗」卡片与取消 / 确认执行按钮。</sub>
</p>

运行模式（先问 / 自主 / 计划 / 完全访问）与确认中断机制见 [智能体引擎](docs/agent-engine.md)。

### 4. 自动化：到点只读跑一轮

用一句话描述任务、选一个时间；到点只用只读工具跑一轮，结果进通知和会话。写操作不执行，失败可在页面看原因，连续 3 次失败自动停用。

<p align="center">
  <img src="docs/images/screenshots/04-workspace-automation.gif" width="760" alt="自动化真实操作：从「写周报」模板新建自动化，表单自动填好任务说明与每周五 17:00 的定时计划">
  <br><sub>图上实际发生：自动化页 → 点击「写周报」模板 → 新建表单自动填好说明、执行时间与后续五次运行日期。</sub>
</p>

入口与用法见 [使用说明](docs/usage.md)。

### 5. 文件夹任务：选目录，只传副本

把本地文件夹直接变成一个带工作区的任务：每个文件上传副本、子目录拍平，右侧文件面板列出文件并支持预览与引用，原文件夹不会被改动。

<p align="center">
  <img src="docs/images/screenshots/05-workspace-folder.gif" width="760" alt="文件夹任务真实操作：选择本地文件夹后确认上传 3 个文件副本，创建文件夹任务并在右侧文件面板列出 action-plan.md、follow-up.csv、meeting-notes.md">
  <br><sub>图上实际发生：点「＋」选文件夹 → 命名「周会材料」并确认 3 个文件 → 创建任务 → 右侧文件面板出现 3 个文件。</sub>
</p>

文件夹任务与文件面板说明见 [使用说明](docs/usage.md)。

### 6. 数据分析与用户画像

业务动作变成事件后，可做会话重建、页面与路径、漏斗、留存、活跃与自定义分析；画像侧按配置维度计算评分、分群与低分复核，每次计算保留快照。

<p align="center">
  <img src="docs/images/screenshots/06-profile-analytics.png" width="100%" alt="数据分析中心真实界面：近 30 天区间，顶部六张指标卡与使用趋势折线图，左侧为画像与分析导航">
  <br><sub>图上实际发生：数据分析中心「使用概览」页，展示周活、活跃用户、单页离开率、平均停留与使用趋势（演示数据）。</sub>
</p>

画像与行为分析细节见 [用户画像引擎](docs/profile-engine.md) 与 [使用说明](docs/usage.md)。

## 架构与关键流程

<p align="center">
  <a href="docs/images/architecture-system.png"><img src="docs/images/architecture-system.png" width="100%" alt="SmartDock 系统架构：浏览器经 Web 前端节点接入后端 ruoyi-admin 组合根；同进程运行 AI 助手引擎、用户画像引擎、内置采集 demo 与平台基线；右侧连接 PostgreSQL、Redis、MinIO、模型供应商、第三方 MCP 与可选 Docker 组件；底部为端口、连接类型与组件说明"></a>
  <br><sub>系统架构（点击看原图）：浏览器 → Web 前端 → 后端组合根（AI 助手引擎 / 用户画像引擎 / 内置 demo / 平台基线）→ 数据与外部服务；含端口、连接类型与组件说明。</sub>
</p>

两条引擎同进程、互不依赖：业务系统通过事件协议把数据喂给画像引擎，通过工具 SPI 把业务能力接进助手引擎；平台基线提供多租户、权限、计费、审计、文件安全与调度。核心链路：

- **一次请求**：接入 → 模型装饰器链 → ReAct 工具循环 → 工具执行 / 确认卡 → AGUI/SSE 流式输出；模型装饰器链与权限闸贯穿同一次请求。
- **写操作确认**：只读工具直接执行；默认「先问」档下写工具停在确认卡，允许后才执行，取消保留草稿，全程审计。
- **沙箱执行（默认关闭）**：脚本在一次性容器里跑。本机 Docker 路线有断网与只读根；OpenSandbox 路线只限 CPU / 内存 / 进程数，两条路线的隔离差异以 [沙箱文档](docs/sandbox.md) 为准。
- **技术栈**：后端 Spring Boot 3.5 + Java 21 + PostgreSQL 17 + Redis 7；前端 Vue 3.5 + Vite + Element Plus + TypeScript；智能体引擎 AgentScope 2.1.0-beta2 + Spring AI 1.1.5。

<p align="center">
  <a href="docs/images/capability-map.png"><img src="docs/images/capability-map.png" width="100%" alt="SmartDock 能力全景与技术生态：左侧交互入口、接入协议与部署形态；中间双引擎运行时包含 AI 助手交互会话、六层模型调用链、技能记忆文件与工具生态，画像引擎包含事件身份、评分运营、分群复核与行为分析，以及平台基线和内置 demo；右侧模型供应商、工具扩展与 Docker 可选能力；底部数据存储、安全治理与生态接入方式"></a>
  <br><sub>能力全景与技术生态（点击看原图）：双引擎分层能力、平台基线、数据存储与安全边界，以及模型 / 工具 / 扩展市场等可替换生态。</sub>
</p>

<p align="center">
  <a href="docs/images/request-flow.png"><img src="docs/images/request-flow.png" width="100%" alt="SmartDock 智能体请求链路：前端输入经统一请求层与 aguiClient 发起 POST /agui/run/{agentId}；后端完成鉴权、AGUI 协议编排与 AssistantAgentFactory 装配；ReAct 循环内六层模型装饰器链由外到内为 Billing、PII、Memory、Date、Skill、Thinking，只读工具直接执行，写操作经三层门控停在确认卡；结果经 AGUI 事件、SSE 回前端，并落会话状态、审计、计费账本与会话工作区"></a>
  <br><sub>智能体请求链路（点击看原图）：输入 → 鉴权与 Agent 装配 → 六层模型装饰器 → ReAct 工具循环与写操作确认卡 → AGUI/SSE 回包、持久化与计费。</sub>
</p>

<p align="center">
  <a href="docs/images/project-tree.png"><img src="docs/images/project-tree.png" width="100%" alt="SmartDock 项目结构：backend 包含 ruoyi-admin 组合根、ruoyi-modules 业务模块（mission、profile-engine、assistant、assistant-spi、ai-billing、file-security、system 等）、ruoyi-common 与扩展；frontend 为 Vue 3 单页应用；另有 deploy、docs、tools、scripts 与 .workshop 目录"></a>
  <br><sub>项目结构（点击看原图）：后端 Maven 多模块、前端 Vue 3 单页应用、部署与文档目录；模块依赖单向，跨模块协作走端口接口与 admin 组合根。</sub>
</p>

更多说明：[架构设计](docs/architecture.md) ｜ [可缩放架构图册](docs/diagrams.html) ｜ [后端架构详解](docs/backend-architecture.md) ｜ [前端架构详解](docs/frontend-architecture.md)。

## 快速开始

先按你的环境选一条路线。三条路线跑的是同一套前后端，区别只在 PostgreSQL / Redis 怎么提供，以及 Docker 相关的可选能力能不能用。

| 你的环境 | 推荐路线 | 初始化方式 | 能用到哪些功能 |
|---|---|---|---|
| Linux / macOS，或 Windows 10/11 + WSL2 + Docker Desktop | **路线 A：Docker Compose 全栈** | 构建 jar/dist 后 `docker compose up -d --build` | 核心功能全可用；沙箱、文档转换可选（默认关，需按部署指南开启） |
| 只有 Windows，没有 WSL2 + Docker Desktop | **路线 B：Windows 原生（PowerShell）** | 原生 JDK/Maven/Node + 本机或远程 PostgreSQL 17、Redis 7 | 核心功能全可用；不能跑 Docker 沙箱、PPT 转 PDF / PPT 预览 |
| 有 WSL2 但没有 Docker Desktop | **路线 C（在 WSL2 里按 Linux 原生装）**，或路线 B | 原生安装依赖后执行 shell 脚本 | 同路线 B；不能跑 Docker 沙箱、文档转换 |
| Linux / macOS 裸机，不想用 Docker | **路线 C：Linux / macOS 原生** | 原生 PostgreSQL 17 / Redis 7 + shell 脚本 | 同路线 B；不能跑 Docker 沙箱、文档转换 |

**功能边界先说清**（避免装到一半才发现）：

| 能力 | 路线 A（Docker Compose） | 路线 B / C（无 Docker 原生） |
|---|---|---|
| 对话、技能、写操作确认卡、自动化、MCP 外部工具 | ✓ | ✓ |
| 会话文件夹（上传副本、文本 / Word / Excel / PDF 预览） | ✓ | ✓ |
| 文档工具箱 `doc_toolbox`（读取 / 修改 Excel、Word、PPT、PDF，另存与存成 Word） | ✓ | ✓（在后端 JVM 内完成，不依赖 Docker） |
| 用户画像、数据分析、企业后台 | ✓ | ✓ |
| 助手跑脚本（运行环境沙箱） | 可选，默认关；需按 [运行环境与沙箱](docs/sandbox.md) 配置 OpenSandbox 或 Docker 通道 | ✗（无 Docker；Windows 想用需 Docker Desktop + WSL2） |
| PPT / PPTX 转 PDF、PPT 在线预览 | 可选，默认关；需按 [部署指南](docs/deploy.md) 启用转换工人 | ✗（需要 Docker 转换工人；legacy `.ppt` 也先另存为 `.pptx`） |
| 会话附件上传 / 用户头像（对象存储） | ✓（Compose 自带 MinIO） | 可选：另装或连接 MinIO / S3 兼容服务；不启用时核心对话与会话文件夹仍可用 |

> 三条路线都需要 PostgreSQL 17 与 Redis 7。模型厂商 Key 不在仓库里，启动后到企业后台「平台运营 → 平台设置 → AI 模型与钥匙」录入。MinIO、沙箱、文档转换都是可选件，按需再开。

**必填配置项**（路线 B/C 写入 `backend/config/smartdock.yml`；路线 A 写入 `deploy/.env` 的同名环境变量）

| 配置项（YAML / 环境变量） | 作用 | 要求 |
|---|---|---|
| `smartdock.encrypt.ai-config-key` / `SMARTDOCK_AI_CONFIG_KEY` | 加密存库的模型厂商 API Key | 16/24/32 位半角 ASCII；两把必须不同 |
| `smartdock.encrypt.mcp-headers-key` / `SMARTDOCK_MCP_HEADERS_KEY` | 加密存库的 MCP 请求头令牌 | 同上；两把必须不同 |
| `smartdock.bootstrap.token` / `SMARTDOCK_BOOTSTRAP_TOKEN` | 全新空库首次开机口令（打开 `/bootstrap` 建第一个负责人） | ≥16 位；已有数据的库不需要 |

- 为什么放外部配置：模型厂商 Key、MCP 请求头令牌会先加密再存 PostgreSQL；真实密钥只留在本机/可信服务器的 gitignored 配置或环境变量，不提交、不进 jar。
- 已有数据的库：沿用原来的两把加密钥匙，不要重新随机，否则历史密文解不开（换钥匙见 [部署指南](docs/deploy.md)）。
- 路线 A 的 `.env` 容器变量与路线 B/C 的 YAML 字段是同一组配置的不同写法；容器/CI 也可以继续用这三个环境变量。

### 路线 A：Docker Compose 全栈（Linux / macOS / Windows + WSL2 + Docker Desktop）

先决条件：Docker Engine 24+ 与 Docker Compose v2；构建机还要 JDK 21、Maven 3.8+、Node.js ≥ 20.19。

在仓库根目录执行：

```bash
# 1) 构建产物（产出 backend/ruoyi-admin/target/ruoyi-admin.jar 与 frontend/dist/）
(cd backend && mvn clean package -DskipTests)
(cd frontend && npm install && npm run build:prod)

# 2) 生成配置并起栈
cd deploy
cp .env.example .env
# 编辑 .env，至少改：
#   POSTGRES_PASSWORD / REDIS_PASSWORD / MINIO_PASSWORD
#   SMARTDOCK_AI_CONFIG_KEY 与 SMARTDOCK_MCP_HEADERS_KEY（各跑一次 openssl rand -base64 24，两把不同）
#   全新库再设 SMARTDOCK_BOOTSTRAP_TOKEN（openssl rand -hex 16）
docker compose up -d --build
```

- 起完后 `docker compose ps` 确认五个核心服务为 running/healthy；打开 `http://localhost`（`.env` 的 `HTTP_PORT` 默认 80），全新库进入 `/bootstrap`，用 `SMARTDOCK_BOOTSTRAP_TOKEN` 创建第一个负责人并改密；已有库直接登录。
- Windows 走这条路线需要 **Docker Desktop + WSL2 后端（Linux containers）**；上面的命令在 WSL2 的 Linux 终端里执行。Compose 默认只起 postgres / redis / minio / backend / frontend 五个核心服务，沙箱与文档转换另按部署指南开启。
- 完整环境变量、数据目录、升级与备份见 [部署指南](docs/deploy.md)。

### 路线 B：Windows 原生（无 WSL2 / Docker Desktop）

先决条件：Windows 10/11、JDK 21、Maven 3.8+、Node.js ≥ 20.19、PostgreSQL 17、可达的 Redis 7。

- PostgreSQL 17 用官方 Windows 安装包，把 `C:/Program Files/PostgreSQL/17/bin` 加入 PATH（或运行 psql 时写完整路径）。
- Windows 没有官方 Redis 7 原生版：连接一台远程 Linux 的 Redis 7，或安装 Redis 7 兼容服务并让它监听本机/远程端口；下面按本机 `127.0.0.1:6379` 写。
- 对象存储（附件/头像）可选：不启用可跳过；需要时在 Windows 另起 MinIO 或连接远程 MinIO，并改 `sys_oss_config` 的 endpoint。

在 PowerShell（仓库根目录）依次执行：

```powershell
# 1) 建库并执行基线 SQL（05 演示数据是可选件，默认跳过）
$env:PGCLIENTENCODING = "UTF8"
createdb -U postgres -E UTF8 smartdock
$sqlFiles = @(
  'backend/script/sql/baseline/01_schema.sql',
  'backend/script/sql/baseline/02_reference.sql',
  'backend/script/sql/baseline/03_identity.sql',
  'backend/script/sql/baseline/04_role_menu.sql',
  'backend/script/sql/baseline/06_profile_protocol.sql',
  'backend/script/sql/baseline/07_analytics.sql'
)
$sqlFiles += (Get-ChildItem 'backend/script/sql/migration/*.sql' | Sort-Object Name | ForEach-Object { $_.FullName })
foreach ($f in $sqlFiles) {
  psql -v ON_ERROR_STOP=1 -U postgres -d smartdock -f $f
  if ($LASTEXITCODE -ne 0) { throw "SQL 执行失败：$f" }
}

# 2) 初始化配置、打包并启动后端（8090）
cd backend
./script/bin/init-backend-config.ps1
mvn clean package -DskipTests
./script/bin/start-backend.ps1
```

- `init-backend-config.ps1` 会生成 `backend/config/smartdock.yml`（已 gitignore）并打印首次开机口令。已有数据的库不要运行它，把原来的两把密钥和可选口令手工填进该文件（模板 `backend/config.example.yml`）。
- 后端默认连本机 `127.0.0.1:5432/smartdock` 与 `127.0.0.1:6379/0`；用户名、密码、主机或端口不同时，在启动命令后追加 Spring 参数覆盖：

```powershell
./script/bin/start-backend.ps1 --spring.datasource.dynamic.datasource.master.password='你的库口令' --spring.data.redis.password='你的Redis口令'
```
- 后端终端保持运行并出现 `Started DromaraApplication`；另开一个 PowerShell 启动前端：

```powershell
cd frontend
npm install
npm run dev
```

打开 `http://localhost:5188`，全新库进入 `/bootstrap`，用首启口令建第一个负责人并改密。之后到企业后台「平台运营 → 平台设置 → AI 模型与钥匙」录入模型 Key，回到「智能体工作台」即可对话、点技能卡、看确认卡。核心功能不依赖 Docker；沙箱和文档转换在这条路线下不可用（页面会如实提示）。

### 路线 C：Linux / macOS 原生（无 Docker；也适用于只有 WSL2、没有 Docker Desktop 的情况）

先决条件：JDK 21、Maven 3.8+、Node.js ≥ 20.19、PostgreSQL 17、Redis 7。用系统包管理器安装并启动 PostgreSQL 与 Redis；WSL2 里就按 Ubuntu/Debian 等方式安装，命令全部在 WSL2 终端里执行。

```bash
# 1) 建库并执行基线 SQL（05 演示数据是可选件，默认跳过）
export PGCLIENTENCODING=UTF8
createdb -U postgres -E UTF8 smartdock
for f in backend/script/sql/baseline/01_schema.sql backend/script/sql/baseline/02_reference.sql \
         backend/script/sql/baseline/03_identity.sql backend/script/sql/baseline/04_role_menu.sql \
         backend/script/sql/baseline/06_profile_protocol.sql backend/script/sql/baseline/07_analytics.sql; do
  psql -v ON_ERROR_STOP=1 -U postgres -d smartdock -f "$f" || break
done
for f in backend/script/sql/migration/*.sql; do
  psql -v ON_ERROR_STOP=1 -U postgres -d smartdock -f "$f" || break
done

# 2) 初始化配置、打包并启动后端（8090）
cd backend
./script/bin/init-backend-config.sh
mvn clean package -DskipTests
./script/bin/start-backend.sh
```

后端终端保持运行并出现 `Started DromaraApplication`；另开终端启动前端：

```bash
cd frontend
npm install
npm run dev
```

打开 `http://localhost:5188`，全新库进入 `/bootstrap`，用首启口令建第一个负责人并改密；之后同样到企业后台录入模型 Key。连接参数不是本机默认值时，可在 `start-backend.sh` 后面追加 Spring 参数覆盖：

```bash
./script/bin/start-backend.sh --spring.data.redis.password='你的Redis口令'
```

没有 Docker 时不提供沙箱跑脚本与文档转换；需要这两项时改用路线 A，或另装 Docker 后按 [部署指南](docs/deploy.md) 配置。

## 接入自己的业务

- **智能体工具**：实现 `BizToolProvider`（`namespace()` / `tools()` / `execute()`）并注册成 Spring Bean；读写标记、权限门槛、审计、计费与确认卡由引擎接管。示例与完整字段见 [智能体引擎](docs/agent-engine.md)。
- **用户画像事件**：业务动作通过 `ProfileEventPublisher` 发事件（事件编号、租户上下文、数值类型三条红线），再在画像工作室配维度并重算；10 分钟接入指南见 [业务接入指南](docs/profile-integration.md)。
- **平台形态**：一个安装包装五种业务模块（画像 / 计费 / 风控 / 任务 / 文件安全），新装默认全关；Solo / Shared / Org 三种部署形态只决定展示入口，不换代码、不迁数据。

## 使用边界与诚实说明

- **这是可运行的开源参考实现，不是装上即用的 SaaS 成品**：上线前需接入自己的模型 Key、替换默认口令并完成所在组织的安全与合规评估；仓库不构成任何合规认证或法律意见。
- **沙箱默认关闭**：开启后脚本在一次性容器执行；两条路线隔离能力不同（本机 Docker 有 `--network none`、`--read-only`、pids 128；OpenSandbox 无断网与只读根，只限 1 CPU / 512 MiB / pids 4096），以 [沙箱文档](docs/sandbox.md) 和页面「加固清单」为准。
- **生产基线不预置任何账号**：全新库用 `/bootstrap` + `SMARTDOCK_BOOTSTRAP_TOKEN` 建第一个负责人。只有手工加载 `05_demo_data.optional.sql` 才会出现演示账号；演示数据是合成数据，不是业务成果。
- **AI 只负责起草与建议**：默认「先问」档写操作经确认卡，其他运行模式按档位放行；模型输出不保证正确，关键结论请保留证据与审计链。
- **真实加密密钥不进仓库**：只放在环境变量或已 gitignore 的外部 YAML（如 `backend/config/smartdock.yml`），不写进被跟踪的源码/配置/SQL；轮换后需到厂商后台同步更换对应 API Key 或令牌。
- **不做的事**：不做多 agent 自主协商编排；不把业务搬进平台；不含真实用户数、性能数字或排名。

## 技术栈与模块

| 类别 | 组件 |
|------|------|
| 后端 | Java 21、Spring Boot 3.5.14、Spring AI 1.1.5、AgentScope 2.1.0-beta2（官方 BOM） |
| 框架 | Sa-Token、MyBatis-Plus、Redisson、Hutool、SnailJob |
| 前端 | Vue 3.5、TypeScript、Element Plus、Vite、Pinia、ECharts |
| 数据 | PostgreSQL 17、Redis 7、MinIO（可选） |
| 基础 | RuoYi-Vue-Plus 5.6.1 (MIT) |

核心模块：`ruoyi-admin`（启动聚合）、`ruoyi-assistant`（智能体运行时）、`ruoyi-assistant-spi`（工具 SPI 契约）、`ruoyi-ai-billing`（计费）、`ruoyi-profile-engine`（画像引擎）、`ruoyi-mission`（内置任务 demo）、`ruoyi-system` / `ruoyi-file-security` / `ruoyi-risk` / `ruoyi-job`（平台底座）。

## 文档索引

- [当前版本总览（含 12 张架构与流程图）](docs/project-summary.html)
- [架构设计](docs/architecture.md) ｜ [架构图册](docs/diagrams.html) ｜ [设计取舍](docs/design-decisions.md) ｜ [路线图](docs/roadmap.md)
- [智能体引擎](docs/agent-engine.md) ｜ [用户画像引擎](docs/profile-engine.md) ｜ [业务接入指南](docs/profile-integration.md)
- [部署指南](docs/deploy.md) ｜ [运行环境与沙箱](docs/sandbox.md) ｜ [使用说明](docs/usage.md)
- [后端架构详解](docs/backend-architecture.md) ｜ [前端架构详解](docs/frontend-architecture.md) ｜ [后端开发手册](docs/backend-dev-manual.html) ｜ [前端开发手册](docs/frontend-dev-manual.html)
- [基线 SQL 说明](backend/script/sql/baseline/README.md) ｜ [前端开发说明](frontend/README.md) ｜ [NOTICE](NOTICE)

## 许可

Apache License 2.0，详见 [LICENSE](LICENSE)。基础框架来自 [RuoYi-Vue-Plus](https://gitee.com/dromara/RuoYi-Vue-Plus) 5.6.1（MIT），AI 运行时基于 [AgentScope (Java)](https://github.com/agentscope-ai/agentscope-java) 2.1.0-beta2（官方 `io.agentscope` 坐标），模型访问基于 [Spring AI](https://spring.io/projects/spring-ai) 1.1.5。

<p align="center">
  <sub>SmartDock · 把 AI 助手接进你的业务系统</sub>
</p>
