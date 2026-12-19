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
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/panorama-dark.svg">
    <img src="docs/images/panorama.svg" alt="SmartDock 产品全景：智能体工作台、企业后台与业务系统三个入口；AI 助手引擎与用户画像引擎同进程且互不依赖；工具 SPI 与业务事件是两条连接线" width="100%">
  </picture>
</p>

两条引擎同进程、互不依赖：业务系统把事件喂给画像引擎，业务能力通过工具 SPI 接进助手引擎。核心链路：

- **一次请求**：接入 → ReAct 工具循环 → 工具执行 / 确认卡 → AGUI/SSE 流式输出；模型装饰器链与权限闸贯穿同一次请求。
- **写操作确认**：只读工具直接执行；默认「先问」档写工具停在确认卡，确认后执行，取消保留草稿，全程审计。
- **沙箱执行（默认关闭）**：脚本在一次性容器里跑。本机 Docker 路线有断网与只读根；OpenSandbox 路线只限 CPU / 内存 / 进程数，两条路线的隔离差异以 [沙箱文档](docs/sandbox.md) 为准。
- **技术架构**：后端 Spring Boot 3.5 + Java 21 + PostgreSQL 17 + Redis 7；前端 Vue 3.5 + Vite + Element Plus + TypeScript。

更多图与分层判定顺序：[架构设计](docs/architecture.md) ｜ [可缩放架构图册](docs/diagrams.html) ｜ [后端架构详解](docs/backend-architecture.md) ｜ [前端架构详解](docs/frontend-architecture.md)。

## 快速开始

**先决条件**：JDK 21、Maven 3.8+、Node.js ≥ 20.19、PostgreSQL 17、Redis 7（MinIO 可选）。以下按 Linux/macOS 终端书写；后端默认连本机 `127.0.0.1:5432/smartdock` 与 `127.0.0.1:6379/0`，连接不同时用启动参数覆盖（见 [部署指南](docs/deploy.md)）。Windows 推荐 WSL2 + Docker Desktop，或原生后端 8090（差异见 [部署指南](docs/deploy.md)）。

### 1. 建库并执行基线 SQL

```bash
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
```

生产首装跳过 `05_demo_data.optional.sql`（干净空库）；想在本地看演示数据，可手工再执行它加载可选演示账号与一条演示任务。

### 2. 配密钥并启动后端（8090）

这一步准备两把加密钥匙和首次开机口令，再把后端打包并启动在 `8090`。

**为什么这样干**

- 模型厂商 API Key、MCP 请求头令牌会**加密后**存进 PostgreSQL。加密钥匙放在 gitignored 的外部 YAML `backend/config/smartdock.yml`：它只留在本机或可信服务器，不进仓库、不被打包进 jar。部署环境是可信的即可这样放；仓库里跟踪的 `application.yml` 仍只留空占位符，真实密钥不要提交。
- `smartdock.encrypt.ai-config-key` 负责模型厂商 API Key；`smartdock.encrypt.mcp-headers-key` 负责 MCP 请求头令牌。两把必须**不同**，每把只能是 16、24 或 32 个半角字符（字母、数字或符号）；缺失或格式不对，后端会拒绝启动。
- `smartdock.bootstrap.token`（至少 16 位）是全新空库的「首次开机口令」：下一步打开页面时用它创建第一个管理员；已有数据的库不需要它。
- 仍兼容环境变量：`SMARTDOCK_AI_CONFIG_KEY`、`SMARTDOCK_MCP_HEADERS_KEY`、`SMARTDOCK_BOOTSTRAP_TOKEN`（适合容器/CI）；不创建 YAML 时脚本也认这几个变量。
- **为什么是 8090**：前端开发服务器跑在 5188，它会把接口请求转给后端 8090（`frontend/vite.config.ts` 已配好）；后端固定 8090，前后端不抢端口。
- **升级旧库**：沿用原来的两把加密钥匙，不要重新随机，否则库里的历史密文解不开；换钥匙步骤见 [部署指南](docs/deploy.md)。

**怎么做（在仓库根目录的同一个终端里依次执行）**

1. 生成外部配置文件 `backend/config/smartdock.yml`（仅全新空库；已有数据的库请把原来的两把密钥填进该文件，不要重新随机。字段说明见 `backend/config.example.yml`）：

```bash
mkdir -p backend/config
cat > backend/config/smartdock.yml <<EOF
smartdock:
  encrypt:
    ai-config-key: $(openssl rand -base64 24)
    mcp-headers-key: $(openssl rand -base64 24)
  bootstrap:
    token: $(openssl rand -hex 16)
EOF
chmod 600 backend/config/smartdock.yml
```

2. 打包并启动后端。第一次体验用 `-DskipTests` 跳过测试以加快速度；正常开发/提交前请按测试说明跑测试。`start-backend.sh` 会自动加载 `backend/config/smartdock.yml` 并启动 8090：

```bash
cd backend
mvn clean package -DskipTests
./script/bin/start-backend.sh
```

3. 确认启动成功：终端保持运行并出现 `Started DromaraApplication`；另开一个终端访问 `http://127.0.0.1:8090/` 应返回 200。不要关掉后端终端，继续第 3 步。

### 3. 启动前端（5188）并完成首启

```bash
cd frontend
npm install
npm run dev
```

打开 `http://localhost:5188`：全新库会进入 `/bootstrap`，用配置里的 `smartdock.bootstrap.token`（或环境变量 `SMARTDOCK_BOOTSTRAP_TOKEN`）建第一个负责人并改密；登录后到企业后台「平台运营 → 平台设置 → AI 模型与钥匙」录入一个模型供应商 Key（基线不含任何 Key，未配置时助手会明确提示），即可回到「智能体工作台」对话、点技能卡、看工具步骤。

需要 Docker Compose 部署（postgres / redis / minio / backend / frontend）、演示数据脚本（`seed-internal-ops-demo.js --days 30`）与完整环境变量清单，见 [部署指南](docs/deploy.md) 与 [使用说明](docs/usage.md)。更短的命令块：

```bash
# 先构建产物（backend/ruoyi-admin/target/ruoyi-admin.jar 与 frontend/dist/）
cd deploy && docker compose up -d --build
```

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
