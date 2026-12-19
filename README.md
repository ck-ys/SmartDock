# <img src="docs/images/brand-mark.svg" width="30" height="30" alt="SmartDock 标"> SmartDock

<p align="center">
  中文 ｜ <a href="README.en.md">English (summary)</a>
</p>

<p align="center">
  <b>一个能查真实数据、能走真实流程的智能体工作台。</b><br>
  <sub>会话 + 工作区 ｜ 技能 + 工具 SPI ｜ 写操作默认先确认</sub><br>
  <sub>Java 21 · Spring Boot 3.5 · Vue 3.5 · PostgreSQL 17 · 多租户 · Apache-2.0</sub>
</p>

<p align="center">
  <img alt="License" src="https://img.shields.io/badge/License-Apache_2.0-blue?style=flat-square">
  <img alt="Java" src="https://img.shields.io/badge/Java-21-orange?style=flat-square&logo=openjdk&logoColor=white">
  <img alt="Spring Boot" src="https://img.shields.io/badge/Spring_Boot-3.5.14-6DB33F?style=flat-square&logo=springboot&logoColor=white">
  <img alt="AgentScope" src="https://img.shields.io/badge/AgentScope-2.1.0--beta2-0F766E?style=flat-square">
  <img alt="Vue" src="https://img.shields.io/badge/Vue-3.5-42B883?style=flat-square&logo=vuedotjs&logoColor=white">
  <img alt="PostgreSQL" src="https://img.shields.io/static/v1?label=PostgreSQL&message=17&color=4169E1&style=flat-square&logo=postgresql&logoColor=white">
</p>

<p align="center">
  <img src="docs/images/banner.svg" alt="SmartDock 智能体工作台：在对话框里描述任务，技能点一下就能开工，写操作等待确认。" width="100%">
</p>

**最短路径（Linux 本机）**

```bash
cd backend && mvn clean package -DskipTests && cd ..
java -Duser.timezone=GMT+8 -jar backend/ruoyi-admin/target/ruoyi-admin.jar --server.port=8090
cd frontend && npm ci && npm run dev   # http://localhost:5188
```

> 需先备好 PostgreSQL 17 / Redis 7；起后端前设好两把加密密钥（见下方「10 分钟跑起来」的「方式一」第 2 步），否则会拒绝启动。
> 访问 http://localhost:5188 后，全新库先走 `/bootstrap`，用环境变量 `SMARTDOCK_BOOTSTRAP_TOKEN`（≥16 位）建第一个负责人；
> 生产基线不预置演示账号，要演示数据需手工加载 `05_demo_data.optional.sql`。
> Windows 走 WSL2 + Docker Desktop，或原生后端 8090；差异见 [10 分钟跑起来](#10-分钟跑起来)。

<p align="center">
  <a href="#一张图看懂-smartdock">一张图看懂</a> ｜
  <a href="#能做什么">能做什么</a> ｜
  <a href="#三条关键流程">三条关键流程</a> ｜
  <a href="#10-分钟跑起来">10 分钟跑起来</a> ｜
  <a href="#智能体工作台">智能体工作台</a> ｜
  <a href="#运行环境沙箱可选">运行环境</a> ｜
  <a href="#把自己的业务接进来">业务接入</a> ｜
  <a href="#技术架构">技术架构</a> ｜
  <a href="docs/diagrams.html">架构图册</a> ｜
  <a href="docs/architecture.md">分层与判定序</a>
</p>

## 一张图看懂 SmartDock

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/panorama-dark.svg">
    <img src="docs/images/panorama.svg" alt="SmartDock 产品全景：智能体工作台、管理台与业务系统三个入口；AI 助手引擎与用户画像引擎同进程、互不依赖；平台底座承托；工具 SPI 与业务事件是两条连接线" width="100%">
  </picture>
</p>

两套可独立复用的引擎跑在同一个进程里：业务系统把事件喂给画像引擎，业务能力通过工具 SPI 接进助手引擎，两者互不依赖。点开看分层与判定顺序 → [docs/architecture.md](docs/architecture.md)

## 能做什么

底座是两套可独立复用的引擎：**AI 助手引擎**（按 `agentId` 注册、走 ReAct 工具循环，业务能力通过「工具 SPI」接入）和**用户画像引擎**（事件 → 指标 → 快照），两者互不依赖。有工作台权限的账号登录后默认落在智能体工作台（`/agent`），没有的落企业后台；工作台管日常对话与设置页（`/agent/settings`），企业后台是唯一重管理台与专业业务页，两边右上角一键互切。

| 能力 | 一句话 | 细节 |
|------|--------|------|
| 智能体会话 | ReAct 工具循环、AGUI/SSE 28 类事件、多会话历史；`@` 带文件、`/` 调技能 | [agent-engine.md](docs/agent-engine.md) |
| 技能 + 工具 SPI | `SKILL.md` 三层装载、角色与租户双闸；一个 `BizToolProvider` Bean 接一套工具，写操作默认先确认 | [agent-engine.md](docs/agent-engine.md) |
| 自动化 + 沙箱 | 一句话 + 一个时间，到点只读跑一轮；脚本在一次性沙箱里跑，默认关闭 | [sandbox.md](docs/sandbox.md) |
| 扩展市场 | 只做声明式资产：技能包 / 连接器 / 主题三类扩展（不做可执行 / UI 代码插件）；技能包与主题按租户安装，连接器是平台级、只由超管安装；卸载保留数据 | [architecture.md](docs/architecture.md) |
| 用户画像与行为分析 | 事件 → 维度 → 评分 → 分群 → 复核；会话重建、漏斗、留存、CSV 补录，快照可回放 | [profile-engine.md](docs/profile-engine.md) |
| 平台形态与模块开关 | 一个安装包，五种业务模块按开关启用（新装默认全关，只留核心）；Solo / Shared / Org 三种部署形态 | [architecture.md](docs/architecture.md) |
| 平台基线 | 多租户、权限、计费、审计、文件安全、调度、监控 | [architecture.md](docs/architecture.md) |

<details>
<summary><b>展开 7 条能力细节</b></summary>

SmartDock 的底座是两套可独立复用的引擎：**AI 助手引擎**（按 `agentId` 注册多智能体、走 ReAct 工具循环，业务能力通过「工具 SPI」接入）和**用户画像引擎**（事件 → 指标 → 快照），画像不依赖助手，助手也不依赖画像。界面左侧是会话、右侧是工作区：技能点一下就能开工，工具调用全程可见，写操作默认先确认再执行。

**智能体工作台**

- **智能体会话**：ReAct 工具循环、AGUI/SSE 28 类事件、多会话历史；`@` 带文件、`/` 调技能与命令
- **技能**：Markdown `SKILL.md`，三层装载，按角色与租户双重闸；能力中心改完下一轮生效
- **工具 SPI**：一个 `BizToolProvider` Bean 接一套业务工具，写操作默认自动进 HITL 确认（输入条运行模式可放宽）
- **自动化**：一句话 + 一个时间，到点用只读工具跑一轮，结果进通知和会话
- **运行环境（沙箱）**：助手可在一次性沙箱里跑脚本，默认关闭；Windows / Linux 教程见 [docs/sandbox.md](docs/sandbox.md)

**引擎与平台底座**

- **用户画像与行为分析**：事件 → 维度 → 评分 → 分群 → 复核；会话重建、漏斗、留存、CSV 补录，快照可回放、可对账
- **平台基线**：多租户、权限、计费、审计、文件安全、调度、监控

</details>

> 深入看：[智能体引擎](docs/agent-engine.md) ｜ [用户画像引擎](docs/profile-engine.md) ｜ [架构与分层](docs/architecture.md)

<p align="center">
  <b>活跃开发</b> ｜ 暂无正式发行版 ｜ Gitee + GitHub ｜ master 可直接跑 ｜ 最近验证 2026-12-10 ｜ <a href="docs/roadmap.md">下一步：docs/roadmap.md</a>
</p>

> 为什么这样分层、为什么不做多 agent 自主编排 → [docs/design-decisions.md](docs/design-decisions.md) ｜ 安全边界 → [安全与上线前检查](#安全与上线前检查)

## 三条关键流程

三条最容易讲错的流程各配一张图；源文件在 [`docs/diagrams-src/`](docs/diagrams-src/)，明暗两版都入仓。

### 写操作默认先确认（HITL）

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/hitl-flow-dark.svg">
    <img src="docs/images/hitl-flow.svg" alt="写操作确认流程：模型选工具 → 风险闸 → 只读直接执行 / 写操作出确认卡 → 确认后落库或取消 → 审计留痕" width="100%">
  </picture>
</p>

只读工具直接执行；默认「先问」档下，写操作在落库前停下来出确认卡，写明将改什么；确认才执行，取消则草稿保留；每次调用都留审计。输入条「运行模式」可切到「自主」（写 / 改文件直接执行，自动留底、可撤回；其它同类问过一次后不再问）、「计划」（先交计划，确认前不写）或「完全访问」（全部写类工具直接放行，开启前需勾风险确认）；旧档 `fileauto` / `auto` / `once` 仍兼容。

### 沙箱执行（默认关闭）

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/sandbox-flow-dark.svg">
    <img src="docs/images/sandbox-flow.svg" alt="沙箱执行：助手请求执行脚本 → 一次性容器（非 root、只挂本会话文件）→ 命令白名单、限时限内存（本机 Docker 路线另有断网与只读根）→ 结果回传 → 容器销毁" width="100%">
  </picture>
</p>

打开开关后，脚本在一次性容器里跑：非 root、只挂本会话的文件、命令白名单、限时 / 限内存，跑完即拆。两条路线的隔离能力不同：本机 Docker 路线有 `--network none`、`--read-only`、`--pids-limit 128`；OpenSandbox 服务路线没有断网与只读根、进程上限 4096，只限 1 CPU / 512 MiB（页面「加固清单」如实标）。未打开时明确拒绝，不会静默降级。

### 部署拓扑

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/deploy-topology-dark.svg">
    <img src="docs/images/deploy-topology.svg" alt="部署拓扑：浏览器 → 前端 → 后端 8090 → PostgreSQL / Redis / MinIO；后端在 PII 脱敏后访问模型供应商；沙箱为可选独立容器" width="100%">
  </picture>
</p>

浏览器只连前端；后端连数据面与模型供应商（PII 脱敏后出网）；沙箱是独立容器、可选。完整步骤见 [docs/deploy.md](docs/deploy.md)。

## 它和同类项目有什么不同

| 项目 | 主要定位 | SmartDock 的差异 |
|------|----------|------------------|
| Dify | LLM 应用开发平台 | 不要求把业务搬进平台；业务能力通过工具 SPI 接进来 |
| n8n | 工作流自动化 | 以会话和工作区为主，不画流程画布 |
| LibreChat | 多用户 AI 聊天 | 带真实业务工具、写操作确认与画像引擎 |
| Open WebUI | 本地模型前端 | 面向业务系统接入，不是模型管理面板 |

> 只比定位与边界，不比功能数量，也不评价谁更好；信息核对于 2026-12。适合谁 / 不适合谁见 [使用边界与适合谁](#使用边界与适合谁)。

## 10 分钟跑起来

> **只想最快看到效果？** 按「方式一」起好后端与前端（约 3 分钟），全新库先打开 `/bootstrap`，
> 用部署时配的 `SMARTDOCK_BOOTSTRAP_TOKEN` 建第一个负责人（首登强制改密），随后进「智能体工作台」——
> 先在企业后台「平台运营 → 平台设置 → AI 模型与钥匙」录入一个供应商 Key，就能在工作台里对话、点技能卡、看工具调用链。
> 想用 `admin / admin123` 这组演示账号，先手工加载 `05_demo_data.optional.sql`（生产基线不预置）。
> 画像侧想看满数据，再跑一次造数脚本、点一次「重建汇总」（4 位同事 30 天的合成演示口径；具体事件与会话数以当次造数与重建结果为准；
> 实时看板只统计最近 5 分钟，演示种子是历史数据、显示为空属正常）。画像 Java 接入 10 分钟指南见
> [docs/profile-integration.md](docs/profile-integration.md)，协议字段表见
> [docs/profile-engine.md](docs/profile-engine.md#2-通用接入协议)。

### 前置条件

- JDK 21、Maven 3.8+
- Node.js ≥ 20.19.0、npm ≥ 8.19.0
- PostgreSQL 17、Redis 7
- 本机演示建议可用内存 ≥ 4G；浏览器需支持 ES2020
- 可选：MinIO（附件存储）

<details>
<summary><b>Linux：本机开发 / Docker Compose（命令、配置与运维要点）</b></summary>

### Linux

#### 方式一：本地开发

**1. 建库执行 SQL**

```bash
export PGCLIENTENCODING=UTF8
createdb -U postgres -E UTF8 smartdock

psql -U postgres -d smartdock -f backend/script/sql/baseline/01_schema.sql
psql -U postgres -d smartdock -f backend/script/sql/baseline/02_reference.sql
psql -U postgres -d smartdock -f backend/script/sql/baseline/03_identity.sql
psql -U postgres -d smartdock -f backend/script/sql/baseline/04_role_menu.sql
# 可选：演示账号 + 一条演示任务（生产首装跳过；跳过即为干净空库）
psql -U postgres -d smartdock -f backend/script/sql/baseline/05_demo_data.optional.sql
psql -U postgres -d smartdock -f backend/script/sql/baseline/06_profile_protocol.sql
psql -U postgres -d smartdock -f backend/script/sql/baseline/07_analytics.sql
# 增量迁移：baseline 之后必须按文件名顺序补跑；每份都可重复执行
for f in backend/script/sql/migration/*.sql; do psql -v ON_ERROR_STOP=1 -U postgres -d smartdock -f "$f" || break; done
```

Windows CMD 用 `set PGCLIENTENCODING=UTF8`，PowerShell 用 `$env:PGCLIENTENCODING='UTF8'`。

**2. 启动后端**

启动前先设置两把加密密钥（16/24/32 位可见 ASCII，两把必须不同；未配置会拒绝启动）：

```bash
export SMARTDOCK_AI_CONFIG_KEY=$(openssl rand -base64 24)
export SMARTDOCK_MCP_HEADERS_KEY=$(openssl rand -base64 24)
```

> 前者保护 AI 厂商 Key（`ai_config.api_key` / `ai_provider_access.api_key`），
> 后者保护 MCP 服务器请求头令牌（`mcp_server.headers`）。禁止写进源码或提交进仓库。
> 从旧版本升级时，首次启动会自动把历史密文换成新钥匙；之后请到厂商后台把对应 API Key/令牌
> 也换新——旧版内置钥匙已随公开源码泄露，换锁救不回已经流出去的凭证。

全新库还要设置首启口令（建第一个负责人用，至少 16 位；请自行生成随机值，不要提交真实值）：

```bash
export SMARTDOCK_BOOTSTRAP_TOKEN=$(openssl rand -hex 16)
echo "$SMARTDOCK_BOOTSTRAP_TOKEN"   # 记下这个值，/bootstrap 页要填
```

```bash
cd backend
mvn clean package -DskipTests
java -Duser.timezone=GMT+8 -jar ruoyi-admin/target/ruoyi-admin.jar --server.port=8090
```

默认连接 PostgreSQL `127.0.0.1:5432/smartdock`（`postgres` / `postgres`）、Redis `127.0.0.1:6379` db0 无口令。
口令不同时用启动参数覆盖：

```bash
java -Duser.timezone=GMT+8 -jar ruoyi-admin/target/ruoyi-admin.jar \
  --spring.datasource.dynamic.datasource.master.password=你的库口令 \
  --spring.data.redis.password=你的Redis口令
```

**3. 启动前端**

```bash
cd frontend
npm ci
npm run dev
```

访问 http://localhost:5188：**全新库第一次打开会引导到「首次启动」页**（没配口令时登录页会给出部署说明），用环境变量
`SMARTDOCK_BOOTSTRAP_TOKEN`（≥16 位）建第一个负责人即可。想要 `admin / admin123` 这组演示账号，
先在库里手工执行 `backend/script/sql/baseline/05_demo_data.optional.sql`（默认不自动加载）。
端口冲突时，前端改 `frontend/.env.development` 的 `VITE_APP_PORT`，后端用 `--server.port=` 覆盖。

> 需要浏览器里的 Vue 调试面板时（默认关闭，避免向页面注入调试浮层）：`VITE_DEVTOOLS=1 npm run dev`（Windows PowerShell：`$env:VITE_DEVTOOLS='1'; npm run dev`）。

**4. 造一份演示数据（可选）**

空库也能跑，但界面没数据。想快速看到截图里的效果（脚本默认用 `admin / admin123` 登录，先手工加载 05 演示数据，或用 `--username/--password` 指定已有管理员）：

```bash
node backend/script/demo/seed-internal-ops-demo.js --base http://localhost:8090 --days 30
```

脚本走管理员登录 + CSV 导入端点写入合成事件（4 位同事 30 天的登录/发布/提交/审核/关闭），再到「数据分析 → 重建汇总」跑一次重建，即可得到内部协作演示口径（事件与会话数以当次造数与重建结果为准）。同一天重复执行幂等；跨天重播请先清掉旧的 `demo-io-` 前缀数据，否则会叠加。

#### 方式二：Docker Compose（Linux 服务器推荐）

编排文件在 **`deploy/docker-compose.yml`**，包含 postgres / redis / minio / backend / frontend 五个服务。
Dockerfile 的构建上下文是**仓库根目录**，镜像会直接拷 `backend/ruoyi-admin/target/ruoyi-admin.jar`
与 `frontend/dist/`——所以**必须先构建产物**，再启动编排。

**1. 准备环境**

- Docker Engine 24+ 与 Docker Compose v2（按官方文档安装：<https://docs.docker.com/engine/install/>）
- 构建工具：JDK 21、Maven 3.8+、Node.js ≥ 20.19
- 也可以在本地构建好 `ruoyi-admin.jar` 与 `dist/` 后上传到服务器，只装 Docker

**2. 构建产物**

```bash
# Gitee（国内）
git clone https://gitee.com/rickie182/smart-dock.git smart-dock
# 或 GitHub
# git clone https://github.com/ck-ys/SmartDock.git smart-dock
cd smart-dock

cd backend && mvn clean package -DskipTests && cd ..
cd frontend && npm ci && npm run build:prod && cd ..
```

**3. 配置口令并启动**

在 `deploy/` 下新建 `.env`（compose 会自动读取，勿提交）：

```bash
POSTGRES_PASSWORD=换成强口令
REDIS_PASSWORD=换成强口令
MINIO_PASSWORD=换成强口令
HTTP_PORT=80
# 两把加密密钥：各执行一次 openssl rand -base64 24 生成，必须不同，勿提交
SMARTDOCK_AI_CONFIG_KEY=换成32位随机串
SMARTDOCK_MCP_HEADERS_KEY=换成另一个32位随机串
# 首启口令：全新库首次启动建第一个负责人（owner）用；请自行生成随机值（如 openssl rand -hex 16，至少 16 位），不要提交真实值
SMARTDOCK_BOOTSTRAP_TOKEN=<请自行生成随机值，至少 16 位；不要提交真实值>
```

```bash
cd deploy
docker compose up -d --build
docker compose ps        # 五个服务应为 running / healthy
```

**4. 访问与首启配置**

全新库不预置任何账号：浏览器打开 `http://<服务器IP>/bootstrap`，用 `.env` 里的
`SMARTDOCK_BOOTSTRAP_TOKEN`（`openssl rand -hex 16`，≥16 位）建第一个负责人（owner），
首登强制改密。再到企业后台「平台运营 → 平台设置 → AI 模型与钥匙」录入供应商 Key 与 CNY 价格行，在「AI 助手 → 管理 → 规则与预算 → 模型选择」设为默认模型
（基线不含任何 Key，未配置时助手会明确提示）。老库升级（已有账号）跳过首启页直接登录。

**5. Linux 运维要点**

- **端口**：`HTTP_PORT`（默认 80）对外；MinIO API `9000` 对外供附件直链；管理台 `9001` 只绑 `127.0.0.1`，远程用 `ssh -L 9001:127.0.0.1:9001 user@host` 访问。
- **防火墙**：只放行 80/443 与 9000；不要暴露 9001 与数据库/Redis 端口。
- **数据**：持久化在 `deploy/data/{postgres,redis,minio}`，日志在 `deploy/logs/`；备份直接打包 `deploy/data`。
- **升级/回滚**：重新构建产物后 `docker compose up -d --build`；`docker compose down`（不加 `-v`）保留数据，可回退镜像。
- **初始化 SQL**：首次启动自动执行 `deploy/sql/initdb/` 的 00→08：00 扩展、01..04 + 06/07 基线、08 为 `backend/script/sql/migration/` 全部迁移按文件名序合并；**05 演示数据默认不执行**（compose 只把它挂到容器的 `/opt/smartdock/demo/`），要演示时手工 `docker compose exec -T postgres psql -U postgres -d smartdock -f /opt/smartdock/demo/05_demo_data.optional.sql`。修改 SQL 后需清空 `deploy/data/postgres` 才会重放。
- **HTTPS**：compose 只监听 80，生产建议在前面加 Nginx/Caddy 终止 TLS，再反代到 `HTTP_PORT`。
- 裸机部署、健康检查与更多细节见 [docs/deploy.md](docs/deploy.md)。

</details>

<details>
<summary><b>Windows：WSL2 + Docker Desktop / 原生后端</b></summary>

### Windows

推荐 **WSL2 + Docker Desktop（Linux 容器）**：在 WSL2 终端里按上面的 Linux 方式一或方式二执行。

```powershell
# 管理员 PowerShell；未装 WSL2 时执行一次，装完重启
wsl --install
```

```bash
# 以下在 WSL2 终端里执行
git clone https://github.com/ck-ys/SmartDock.git smart-dock
cd smart-dock
# 之后与 Linux 相同
```

> WSL2 路径尚未在本机逐条复跑；端口或路径有差异时，以 [docs/deploy.md](docs/deploy.md) 为准。

原生 Windows（不装 WSL2）也能跑：用 Docker Desktop 起 PostgreSQL/Redis，后端按上面的方式一原生启动（`--server.port=8090`），前端 `npm run dev`。沙箱在 Windows 原生后端下需要额外两步——`deploy/opensandbox/config.toml` 加 `eip = "127.0.0.1"`，并用防火墙挡掉 8080 的局域网入站；完整命令与原因见 [docs/sandbox.md](docs/sandbox.md)。该沙箱路径已于 2026-12-10 实测，其余 Windows 原生步骤未逐条复跑。

</details>

## 智能体工作台

<p align="center">
  <img src="docs/images/screenshots/27-workspace-ask.gif" width="760" alt="工作台：一次完整问答（录屏）">
  <br><sub>一次完整问答（真实录屏，加速播放）：提问 → 思考 → 调 <code>query_my_todos</code> → 流式回答 → 标注来源与用量</sub>
</p>

会话页长这样：左边是会话历史，中间是消息流。工具调用不是黑盒——「已完成 · 用了 1 个工具 · 37 秒」点开就是每一步的耗时和参数。

### 技能：点一张，直接开工

<p align="center">
  <img src="docs/images/screenshots/28-workspace-skill.gif" width="760" alt="技能卡：点一下自动填好问法">
  <br><sub>点技能卡 → 输入框自动填好完整问法（不是替你发送，你可以先改）</sub>
</p>

技能是一个 Markdown 文件（官方 SKILL.md 格式，YAML frontmatter + 正文），业务和运维同学可以直接在能力中心改，不用发版。本仓内置 10 个技能，其中 4 个依赖业务模块（创建任务、创建模板、催办话术依赖「任务」，分析数据依赖「画像」）；新装默认五个业务模块全关，这 4 个在技能库里标灰并说明所属模块，成员默认能用其余 6 个核心技能：

```markdown
---
name: weekly-report
description: 用户说「帮我写周报/周报怎么写/本周总结」时，按三步问法帮用户成稿（进展/问题/下周计划）
displayName: 写周报
minRole: member
---
你正在使用「写周报」技能。目标：帮用户把这一周的事整理成一份能直接发出去的周报。
1. 先问：本周主要做了哪些事？（用户可能随手列几条，帮他归类，不要追问细节）
2. 再问：过程中遇到什么问题或卡点？怎么处理的？
3. 最后问：下周打算做什么？
成稿要求：三段式，进展写结果不写过程，问题写「卡在哪 + 谁来解决」，计划写具体动作。
```

- **渐进披露**：只有 `description` 常驻技能目录（模型靠它判断何时调用），正文默认不占上下文、用到才读——单技能正文上限 20000 字符
- **三层装载**：内置 classpath → `config/skills/` 部署期覆写 → 能力中心在线编辑（优先级最高，下一轮会话生效）
- **权限双重闸**：`minRole` 控制谁能用，租户工具开关矩阵控制是否启用（停用后对所有角色整技能遮罩，超管也看不见）
- **可度量**：每个技能的使用次数与最近使用时间都落在能力中心

<table>
<tr>
<td width="50%"><img src="docs/images/screenshots/22-workspace-skills.png" alt="技能库"><br><sub>能力中心 · 技能：左边目录只放一句话说明，右边是完整步骤、谁能用、怎么用，还能「试一句」直接填进输入框</sub></td>
<td width="50%"><img src="docs/images/screenshots/23-workspace-tools.png" alt="工具清单"><br><sub>能力中心 · 工具：21 个工具，按查询 / 交互 / 写操作 / 执行分类，标注风险与「谁能用」；要停用去「管理 › 能力与权限」</sub></td>
</tr>
</table>

<details>
<summary><b>自动化：到点自己跑一轮（截图 + 说明）</b></summary>

### 自动化：到点自己跑一轮

<p align="center">
  <img src="docs/images/screenshots/26-workspace-automation-new.png" alt="新建自动化" width="100%">
</p>

写一句要它做什么，选个时间；到点用**只读工具**跑一轮，结果放通知和会话里。写操作一律不执行——这是自动化与「定时脚本」的区别，也是它敢在生产环境跑的原因。失败不会静默：页面上能看原因，连续 3 次失败自动停用。

<table>
<tr>
<td width="50%"><img src="docs/images/screenshots/25-workspace-automation.png" alt="自动化列表"><br><sub>自动化列表：全部 / 进行中 / 已完成 / 已暂停 / 失败五档筛选，下方四张模板一点即建；内置一条「每日未交摘要」可直接开关</sub></td>
<td width="50%"><img src="docs/images/screenshots/24-workspace-mcp.png" alt="MCP 外部服务"><br><sub>MCP 服务：平台级注册、启停、header 令牌加密存储；外部工具调用单独限频</sub></td>
</tr>
</table>

</details>

<details>
<summary><b>设置与能力开关（截图 + 说明）</b></summary>

### 设置与能力开关

<p align="center">
  <img src="docs/images/screenshots/29-workspace-caps.gif" width="760" alt="设置页：个人五项与智能体六项（子智能体 / 行为与工具 / 技能 / 工具 / MCP / 沙箱环境）">
  <br><sub>设置页：个人五项（常规 / 外观 / 记忆 / 账号与安全 / 用量与成本）自己调；智能体六项（子智能体 / 行为与工具 / 技能 / 工具 / MCP / 沙箱环境）成员只读、管理员可操作</sub>
</p>

工具清单对所有人只读（工具不可单独启停，只受接口权限与租户开关控制）；技能与 MCP 成员只读查看，管理员可启停、导入或新建技能，登记 / 编辑 MCP 服务。接口权限与工具开关矩阵仍在「管理 → 能力与权限」里配：使用者不该在会话页里改权限。

</details>

## 运行环境（沙箱，可选）

「跑脚本」默认关。打开后助手在一次性沙箱里执行命令：非 root、只挂本会话的文件、限时 / 限内存，跑完即拆。两条路线隔离能力不同：本机 Docker 路线有 `--network none`、`--read-only`、`--pids-limit 128`；OpenSandbox 服务路线没有断网与只读根、进程上限 4096，只限 1 CPU / 512 MiB（以 `docs/sandbox.md` 与页面「加固清单」为准）。
完整教程（Windows Docker Desktop + 原生后端 / Linux Docker Compose、防火墙、排错、六道墙）见
**[docs/sandbox.md](docs/sandbox.md)**。

最短路径（Linux 单机，后端也在 compose 里）：

1. `cd deploy && cp opensandbox/config.toml.example opensandbox/config.toml`，填 `api_key` 和 `allowed_host_paths`；
2. `docker compose --profile tools build tools`，把 `docker image inspect --format '{{.Id}}' smartdock-tools:1.0`
   的输出填进 `.env` 的 `SMARTDOCK_RUNTIME_SANDBOX_IMAGE`；
3. `.env` 里把 `SMARTDOCK_RUNTIME_SANDBOX_URL` 设为 `http://172.17.0.1:8080`，再起 server：

   ```bash
   docker compose --profile tools -f docker-compose.yml -f docker-compose.local-sandbox.yml up -d opensandbox
   ```

4. 「管理 → 运行与存储」点「重新检测」，三步全绿后打开开关。

> Windows 本机（Docker Desktop + 原生 8090）多两步：`config.toml` 加 `eip = "127.0.0.1"`，
> 并用防火墙挡掉 8080 的局域网入站。命令与原因见 [docs/sandbox.md](docs/sandbox.md)。

## 用户画像（配套）

1. 业务系统通过 `ProfileEventPublisher` 发送事件（见 [把自己的业务接进来](#把自己的业务接进来)）；
2. 在「画像工作室」配置维度、权重与覆盖度；
3. 触发重算，查看主体画像与历史快照。

## 把自己的业务接进来

### 智能体：一个 Bean 就是一套工具

把业务能力暴露给助手，实现 `BizToolProvider` 即可；工具注册、权限校验、审计留痕、计费与 HITL 确认由引擎自动完成（确认行为按输入条运行模式，默认「先问」），不改引擎核心。

```java
@Component
public class OrderToolProvider implements BizToolProvider {

    @Override
    public String namespace() { return "order"; }

    @Override
    public List<BizToolSpec> tools() {
        BizToolSpec query = BizToolSpec.readOnly("order_query", "查询订单", "按手机号或订单号查最近订单");
        query.getParams().add(BizParamSpec.string("keyword", "手机号或订单号", true));
        BizToolSpec refund = BizToolSpec.write("order_refund", "订单退款", "对指定订单发起退款", "确认要发起退款吗");
        refund.getParams().add(BizParamSpec.string("orderNo", "订单号", true));
        return List.of(query, refund);
    }

    @Override
    public BizToolResult execute(BizToolCall call) {
        if ("order_query".equals(call.getToolName())) {
            return BizToolResult.ok(orderService.query(call.getArgs().get("keyword")));
        }
        return BizToolResult.fail("该操作未实现");
    }
}
```

只读工具直接执行；写工具默认「先问」档下在真正落库前会停下来出确认卡，确认后才执行（「自主」/「完全访问」档按档位放行）。工具名全局唯一（建议加 `namespace` 前缀），权限门槛写在 `BizToolSpec` 里，模型看不到越权工具。

### 画像：三步，不改评分链路（配套）

画像引擎只认一种东西：**事件**。业务动作 → 事件 → 指标 → 快照，接入只需三步。

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/profile-flow-dark.svg">
    <img src="docs/images/profile-flow.svg" alt="画像事件流水线：业务动作 → 事件 → 指标 → 快照" width="100%">
  </picture>
</p>

**第 1 步：在业务代码里发一条事件**

```java
@RequiredArgsConstructor
@Service
public class BizEventReporter {

    private final ProfileEventPublisher eventPublisher;   // 唯一入口

    public void onOrderPaid(String orderNo, Long userId, int amountFen, String channel) {
        ProfileEventBo e = new ProfileEventBo();
        e.setEventName("order.paid");                    // 点分小写：实体.动作
        e.setEventUid(ProfileUids.uid("myapp.order", "paid", orderNo)); // 幂等键，第一段带模块名
        e.setSubjectType("member");                      // 主体类型，缺省 user
        e.setSubjectId(String.valueOf(userId));
        e.getProps().put("amountFen", amountFen);         // 数值放数字类型，不能放字符串
        e.getProps().put("payChannel", channel);
        eventPublisher.publish(e);                        // false = 重复被幂等跳过，不是错误
    }
}
```

**第 2 步：配一个维度**（管理台「画像工作室 → 新建维度」，或插入一条 JSON）

```json
{
  "metric": { "operator": "SUM", "target": { "eventName": "order.paid", "prop": "amountFen" } },
  "window": { "type": "all" },
  "score": { "type": "linear", "direction": "higher", "lo": 0, "hi": 100000 },
  "missing": "neutral"
}
```

**第 3 步：触发重算，看画像**——主体详情、分群、漏斗与行为分析自动出数；每次计算进快照，历史可回放、可对账。

> 三条接入红线（踩了会静默丢数/错算）：事件编号第 1 段必须带模块名（防跨模块撞车）；异步/定时/MQ 线程必须用 `TenantHelper.dynamic` 包住租户上下文；`props` 数值放 JSON number、布尔放 1/0。
>
> 完整字段表、编号规则、HTTP 接入方式见 [业务接入指南（10 分钟）](docs/profile-integration.md)。

## 一次请求怎么跑

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/ai-flow-dark.svg">
    <img src="docs/images/ai-flow.svg" alt="智能体运行时：一次请求的完整链路" width="100%">
  </picture>
</p>

接入 → ReAct 推理循环 → 工具行动 → AGUI 流式输出；模型装饰器链与权限闸贯穿同一次请求。分层细节、模块边界与判定顺序见 [docs/architecture.md](docs/architecture.md)；逐层代码地图看 [后端架构详解](docs/backend-architecture.md) 与 [前端架构详解](docs/frontend-architecture.md)；带流程图与清单的网页版是 [后端开发手册](docs/backend-dev-manual.html) 和 [前端开发手册](docs/frontend-dev-manual.html)。

## 技术架构

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/architecture-overview-dark.svg">
    <img src="docs/images/architecture-overview.svg" alt="SmartDock 技术架构" width="100%">
  </picture>
</p>

客户端只调 REST/SSE；智能体引擎与画像引擎同进程、互不依赖——智能体通过「工具 SPI」接业务能力，画像通过「业务事件」收业务动作；平台能力（多租户、权限、计费、文件安全、风控、调度、监控、对象存储）全部来自底座。

## 核心能力

<details>
<summary><b>核心能力详版：智能体引擎 / 用户画像引擎 / 平台基线</b></summary>

### 🧩 智能体引擎（主打）

- **多智能体注册**：按 `agentId` 注册与路由，共用工具注册、权限、记忆、技能与计费
- **ReAct 工具循环**：模型自主决策调用工具，全程流式输出（AGUI/SSE，28 类事件）
- **工具 SPI 机制**：业务能力通过 `BizToolProvider` 扩展，无需修改引擎核心
- **写操作默认先确认**：默认「先问」档下，`readOnly=false` 的工具在落库前停下来出确认卡，写明将改什么；待确认期间输入暂停、草稿保留（「自主」档放行写 / 改文件，「完全访问」档放行全部写类工具）
- **会话能力**：多会话历史、`@` 引用文件与业务对象、`/` 调技能与命令、计划卡（多步任务先列计划）、结构化反问（缺信息时给选项而不是瞎猜）
- **安全防护**：PII 出网脱敏、工具结果注入打标、16K 输入闸、权限三态与工具开关矩阵
- **计费系统**：钱包/积分双轨、19 家预置供应商 + 自定义、多 Key 池

### 📊 用户画像引擎（配套）

- **事件源评分**：业务动作 → 事件 → 规则 → 版本化快照，可回放、可对账
- **配置化维度**：六种算子 + 时间窗 + 打分映射 + 缺失策略，80% 维度零代码
- **通用接入**：任意业务源通过同构事件接入，配置维度即可产出画像

画像的完整界面与运营细节见 [画像引擎文档](docs/profile-engine.md)。

### 🏢 平台基线

继承 RuoYi-Vue-Plus 5.6.1，多租户、权限、字典、OSS、文件安全、风控、调度、监控一应俱全。

</details>

## 核心模块

| 模块 | 职责 |
|------|------|
| `ruoyi-admin` | 启动模块，聚合全部运行时；首启建 owner（`/auth/bootstrap`） |
| `ruoyi-assistant` | 智能体运行时：ReActAgent、工具注册、AGUI 事件；市场里的技能包 / 连接器处理器 |
| `ruoyi-assistant-spi` | 业务工具 SPI 契约 |
| `ruoyi-ai-billing` | AI 计费：供应商配置、钱包、积分、价格 |
| `ruoyi-profile-engine` | 画像引擎（配套）：事件源、维度计算、快照版本化 |
| `ruoyi-mission` | 内置 Demo：任务/提交/审核/通知/画像事件 |
| `ruoyi-system` | 平台基座：用户/租户/部门/角色/菜单/字典；平台转向共享件（模块闸、部署形态、强制改密）+ 扩展市场 |
| `ruoyi-file-security` / `ruoyi-risk` / `ruoyi-job` | 文件安全、风控、调度 |

## 平台形态与模块开关

一个安装包，工作台与企业后台分工：

- **业务模块按开关启用**：画像 / 计费 / 风控 / 任务 / 文件安全五块都编在同一个包里，新装默认全关、只留核心；在企业后台「平台运营 → 平台设置 → 业务模块」按需打开。关掉的模块连超管也进不去（接口直接拒绝，`body.code=403`、`errorCode=MODULE_DISABLED`；菜单不进路由），开关即时生效、不重启、不删数据；每次开关有审计，可恢复到上次「全部关闭」之前的组合（之后再改过就需手动重开）。老库升级按现有授权回填开关状态。
- **三种部署形态**：Solo（单人）/ Shared（小团队）/ Org（组织），只决定展示哪些管理入口，不换代码、不迁数据。新装预选 Solo，由首启向导确认；升级随时可做，回退逐级检查（成员数、租户数、owner 之外的角色，按目标形态该查的都满足才放行）。
- **工作台与企业后台分工**：工作台是默认首页（`/agent`），管日常对话与设置页（`/agent/settings`：个人五项（常规 / 外观 / 记忆 / 账号与安全 / 用量与成本）与智能体六项（子智能体 / 行为与工具 / 技能 / 工具 / MCP / 沙箱环境））；企业后台是唯一重管理台与专业业务页，管用户、角色、租户、AI 模型与钥匙、计费、业务模块与系统参数；两边右上角一键互切。企业后台「系统」下的「系统设置」菜单跳到部署形态页（`/agent/deployment`），不复制第二套表单。

## 使用说明

### 工作台入口

登录后，有工作台权限的账号默认落在智能体工作台（`/agent`），其余账号落企业后台；两边右上角一键互切。工作台左栏除「新任务」与会话列表外，入口只有三行（按权限显示）：

- **自动化**：到点用只读工具跑一轮，结果进通知和会话
- **能力中心**：技能 / 工具 / MCP / 审计
- **扩展市场**：技能包 / 连接器 / 主题三类；连接器只由超管安装，卸载保留数据

业务模块、待审文件、成员、租户、AI 模型与钥匙等业务与管理入口都在企业后台：业务模块在「平台运营 → 平台设置 → 业务模块」，模型与钥匙在「平台运营 → 平台设置 → AI 模型与钥匙」，成员与角色在「系统 → 后台管理 → 用户管理」，待审文件在「风控中心 → 文件审核」。工作台设置页（`/agent/settings`）管个人五项（常规 / 外观 / 记忆 / 账号与安全 / 用量与成本）与智能体六项（子智能体 / 行为与工具 / 技能 / 工具 / MCP / 沙箱环境）；模型与钥匙、成员与角色、业务模块等入口仍在企业后台对应页面。企业后台首页的「开始使用」清单也按权限给出业务模块、AI 模型与钥匙、用户管理、部署形态四步入口，无权限时只提示「找管理员 / 联系 owner」。

工作台固定使用 ZCode 中性色板（原暖纸 / 冷灰已移除，旧值自动归一化为 ZCode）；**色板只作用于智能体工作台**，企业后台与登录页保持原样。工作台设置页「外观」节可选主题（跟随系统 / 浅色 / 深色，默认浅色）；浅色 / 深色仍是全站共用的开关。

<details>
<summary><b>抽屉模式 · 写操作确认截图 · 内置 Demo 状态机</b></summary>

### 抽屉模式

不想离开当前页面？业务页右侧的悬浮球打开助手抽屉，能力与工作台一致，只是收在一侧。

<p align="center"><img src="docs/images/screenshots/06a-assistant-demo.gif" width="360" alt="助手抽屉：一次完整问答"><br><sub>抽屉模式（早期录屏，界面细节以当前版本为准）：思考 → 调工具 → 引用来源 → 给结论；工具面之外就直说查不到</sub></p>

### 写操作确认

<p align="center">
  <img src="docs/images/screenshots/11-assistant-hitl.png" alt="AI 助手：写操作确认卡" width="100%">
</p>

默认「先问」档下，要写库之前先停下来问：卡片写明这一步会动真实数据，点「确认执行」才落库；待确认期间输入暂停、草稿保留。

### 内置 Demo

任务采集系统演示了两个引擎的接入方式：

- 任务发布 → 成员填报 → 审核 → 通知
- 每次状态迁移产生画像事件
- 助手可查询任务、待办、提交，甚至创建草稿任务

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/business-flow-dark.svg">
    <img src="docs/images/business-flow.svg" alt="内置 demo：任务与提交状态机" width="100%">
  </picture>
</p>

手工加载可选演示数据 `05_demo_data.optional.sql` 后可直接看到一条演示任务；跳过时 Demo 页为空，可自行创建任务体验。

</details>

## 更多界面

企业后台负责「配能力、定门槛、看账」，工作台管日常对话与设置页，两边分工明确。更新日志由数据库驱动：超管先存草稿，发布后目标租户的管理员收到通知；普通角色只读「已发布且推送名单含本租户」的版本。

<details>
<summary><b>管理端与能力中心 6 张截图</b>（技能库 / 能力与权限 / 总览 / 额度 / 工具清单 / MCP）</summary>

<details>
<summary><b>核心模块表</b>（8 个 Maven 模块的职责）</summary>

<table>
<tr>
<td width="50%"><img src="docs/images/screenshots/15-assistant-skill.png" alt="能力中心：技能库"><br><sub>技能库（能力中心）：编辑 SKILL.md 正文、指定最低角色、看使用统计</sub></td>
<td width="50%"><img src="docs/images/screenshots/14-assistant-toolgate.png" alt="能力与权限：工具与技能开关"><br><sub>能力与权限：平台工具、MCP 外部工具、技能统一按角色分档；1 项高危对全员开放会在顶部点出</sub></td>
</tr>
<tr>
<td width="50%"><img src="docs/images/screenshots/12-assistant-admin.png" alt="管理端"><br><sub>管理端总览：会话 / 消息 / 动作执行 / 反馈 / 本月费用五张数字卡、运行健康、「需要处理」与「最近在发生什么」；开关、每日回合上限、联网次数与租户日预算都在「规则与预算」页签（图为 12 测试库示例，21 个会话）</sub></td>
<td width="50%"><img src="docs/images/screenshots/19-assistant-quota.png" alt="每人每天额度"><br><sub>每人每天额度：企业设默认，再按人覆盖回合 / 联网 / 积分三项；今日用量、本月费用、谁能用一目了然</sub></td>
</tr>
<tr>
<td width="50%"><img src="docs/images/screenshots/17-assistant-panorama.png" alt="能力中心：工具清单"><br><sub>工具清单：助手会用哪些工具、能不能用、谁能用；开关统一回「管理」调</sub></td>
<td width="50%"><img src="docs/images/screenshots/18-assistant-mcp.png" alt="能力中心：MCP 服务"><br><sub>MCP 服务：平台级注册、启停、请求头令牌加密存储；工具调用日志在「能力中心 → 审计」</sub></td>
</tr>
</table>

</details>

</details>

## 扩展指南

<details>
<summary><b>扩展指南：新增业务工具 / 智能体 / 技能 / 画像维度（含代码）</b></summary>

### 新增业务工具

实现 `BizToolProvider` 的 `namespace()` / `tools()` / `execute()` 三个方法，注册成 Spring Bean 即可，完整可粘贴示例见 [把自己的业务接进来](#把自己的业务接进来)。工具声明里 `readOnly=false` 默认会自动走 HITL 确认卡（输入条切到「自主」/「完全访问」等档位时按档位放行）。

### 新增智能体

注册惰性工厂到 AGUI 注册表（工厂按登录身份建租户 agent）：

```java
@Bean
public AguiAgentRegistryCustomizer myAgentCustomizer() {
    return registry -> registry.registerFactory("my-agent", loginUser -> myAgentFactory.create(loginUser));
}
```

### 新增技能

在能力中心「技能」新建（`/ai/assistant-caps?s=skills`），或往 `config/skills/<技能名>/SKILL.md` 放一个文件：YAML frontmatter 写 `name/description/displayName/minRole`，正文写操作步骤。`description` 决定模型何时调用它，正文只在用到时进上下文。

### 新增画像维度（配套）

向 `profile_score_dimension` 插入配置（`prop` / `dedupKey` 键名需匹配 `^[A-Za-z][A-Za-z0-9_]{0,62}$`）：

```json
{
  "metric": { "operator": "COUNT", "target": { "eventName": "task.published" } },
  "window": { "type": "all" },
  "score": { "type": "linear", "direction": "higher", "lo": 0, "hi": 100 },
  "missing": "neutral"
}
```

</details>

## 技术栈

| 类别 | 组件 |
|------|------|
| 后端 | Java 21、Spring Boot 3.5.14、Spring AI 1.1.5、AgentScope 2.1.0-beta2（官方 BOM）|
| 框架 | Sa-Token、MyBatis-Plus、Redisson、Hutool、SnailJob |
| 前端 | Vue 3.5、TypeScript、Element Plus、Vite、Pinia、ECharts |
| 数据库 | PostgreSQL 17、Redis 7、MinIO |
| 基础 | RuoYi-Vue-Plus 5.6.1 (MIT) |

## 使用边界与适合谁

**适合**：想直接拿到一个能用、能改的智能体工作台的团队；需要多智能体注册、工具接入、权限与计费底座的项目；顺带想要用户画像与行为分析的团队。

**不适合**（先说清楚，省得白折腾）：

- 想要开箱即用的 SaaS 成品、不愿碰 Java/Spring 的团队；
- 只要一个聊天框套壳、不需要工具调用、权限与审计留痕的场景；
- 需要多智能体自主协商编排的复杂流程——本项目按 `agentId` 注册与路由，不做多 agent 自主协同。

**它是参考实现，不是装上就能用的成品。** 两条引擎可以拆开单独复用（画像引擎不依赖智能体，智能体也不依赖画像），平台基线可以直接当脚手架改。上线前需要接入自己的模型 Key、替换默认口令，并完成所在组织要求的安全与合规评估。

## 安全与上线前检查

- 基线**不包含任何真实 AI Key**；`assistant.websearch.key` 默认留空（联网搜索未启用）。
- **加密密钥只走环境变量**：`SMARTDOCK_AI_CONFIG_KEY`（保护 AI 厂商 Key）与 `SMARTDOCK_MCP_HEADERS_KEY`（保护 MCP 请求头令牌），两把必须不同、16/24/32 位；未配置/长度错/仍用旧版内置钥匙会**拒绝启动**。轮换后请同时到厂商后台更换对应 Key/令牌——旧钥匙一旦公开，换锁不能撤回已泄露的凭证。
- `application.yml` 的 `jwt-secret-key`、RSA/AES 密钥以及数据库/Redis/MinIO 默认口令均为演示值，**上线前必须全部替换**。
- **生产基线不预置任何账号**：全新库由「首次启动」页 + `SMARTDOCK_BOOTSTRAP_TOKEN` 建第一个负责人；
  下文的演示账号只在手工加载 `05_demo_data.optional.sql` 后存在。
- AI 只负责起草与建议：默认「先问」档下写操作经过 HITL 确认（「自主」/「完全访问」及兼容旧档会按档位放行），模型输出不保证正确，关键结论请保留证据链。
- 仓库提供的是技术实现，不构成等保、隐私或行业合规的认证或法律意见。

## 测试与质量

```bash
# 后端（根 pom 默认 skipTests=true；-P local 会跑 local 组）
cd backend && mvn test -DskipTests=false -P local

# 前端
cd frontend && npm test && npm run build:prod
```

测试覆盖权限矩阵、状态机、PII 脱敏、注入打标、HITL、AGUI 协议与计费。最近一次完整验证：2026-12-10（后端 local 组 0 失败；前端 0 失败；红队用例需完整 PostgreSQL/Redis，单独跑）。测试数会随批次变化，以当次命令输出为准。`RedteamCore8Test` 需要完整 PostgreSQL/Redis 才能启动 Spring 上下文，纯本地环境跑会报 context 加载错误，属预期。

README 的插图与锚点有独立门禁：`node scripts/check-readme-visuals.mjs`（图存在、明暗两版齐全、alt 非空、锚点可达）；流程图源文件在 `docs/diagrams-src/`（构建步骤见该目录 README；导出后会去掉 SVG 里的 `<style>`，否则 Gitee 会把图当纯文本、显示灰色占位图），改完再跑门禁。

README 引用的界面截图里，`frontend/scripts/readme-screenshots.mjs` 覆盖 12 张：11/12/14/15/17/18/19/22/23/24/25/26（1440×900、亮色、同一套演示数据）；02 是退役访客故事版的存档图，须 `SHOTS_LEGACY=02` 单独跑；06a 与 13、16、20、21、27–29 为手工截取或早期录屏。改版后先重跑这 12 张，再逐张核对未覆盖的图。

## 演示账号（仅演示库）

| 账号 | 密码 | 角色 |
|------|------|------|
| admin | admin123 | 超级管理员 |
| user001 | admin123 | 成员 |
| user002 | admin123 | 成员 |
| user003 | admin123 | 成员 |

> 这组演示账号**不在生产基线里**：只有手工加载 `backend/script/sql/baseline/05_demo_data.optional.sql`
> （Docker 部署用 `deploy/sql/initdb/05_demo_data.optional.sql`）后才会出现。生产首装用「首次启动」页建 owner。

## 文档导航

- [English summary（README.en.md）](README.en.md)
- [智能体引擎深度文档](docs/agent-engine.md)
- [用户画像引擎深度文档](docs/profile-engine.md)
- [业务接入指南（10 分钟）](docs/profile-integration.md)
- [架构设计](docs/architecture.md)
- [架构图册（可缩放）](docs/diagrams.html)
- [运行环境 / 沙箱（Windows + Linux）](docs/sandbox.md)
- [部署指南](docs/deploy.md)
- [路线图](docs/roadmap.md)
- [设计取舍](docs/design-decisions.md)
- [使用说明（按角色走读）](docs/usage.md)
- [基线 SQL 说明](backend/script/sql/baseline/README.md)
- [前端开发说明](frontend/README.md)
- [NOTICE（上游版权与署名）](NOTICE)

## 许可

本项目使用 Apache License 2.0，详见 [LICENSE](LICENSE)。

基础框架来自 [RuoYi-Vue-Plus](https://gitee.com/dromara/RuoYi-Vue-Plus) 5.6.1 (MIT)，AI 运行时基于 [AgentScope (Java)](https://github.com/agentscope-ai/agentscope-java) 2.1.0-beta2（官方 [io.agentscope](https://central.sonatype.com/namespace/io.agentscope) 坐标），模型访问基于 [Spring AI](https://spring.io/projects/spring-ai) 1.1.5。

## 🙏 特别鸣谢

> 感谢以下优秀的开源项目为本项目提供支持：

<details>
<summary><b>特别鸣谢名单</b></summary>

- [AgentScope（Java）](https://github.com/agentscope-ai/agentscope-java) — 智能体运行时框架：ReActAgent 工具循环、权限上下文与 AGUI 事件协议
- [RuoYi-Vue-Plus](https://gitee.com/dromara/RuoYi-Vue-Plus) — 成熟的企业级快速开发框架：多租户、权限与平台基座
- [Spring AI](https://spring.io/projects/spring-ai) — Spring 生态的模型访问网关与抽象
- [Vue 3](https://github.com/vuejs/core) & [Element Plus](https://github.com/element-plus/element-plus) — 现代化的前端框架与组件库
- [Sa-Token](https://sa-token.cc) / [MyBatis-Plus](https://baomidou.com) / [Redisson](https://redisson.org) / [Hutool](https://hutool.cn) — 认证鉴权、ORM、分布式协调与工具库

</details>

---

<p align="center">
  <sub>SmartDock · 让「接得进来、用得放心、看得明白」成为可运行的代码</sub>
</p>
