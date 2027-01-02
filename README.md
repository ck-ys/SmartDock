<h1 align="center">
  <img src="docs/images/hero-r7.png" alt="SmartDock：把 AI 助手，接进你的业务系统。开源智能体工作台，能查真实数据、能走真实流程；右侧是当前版本的真实工作台界面" width="100%">
</h1>

<p align="center">
  <b><a href="#快速开始">三步跑起来 →</a></b> ｜
  <a href="#6-跑脚本沙箱里跑跑完即拆默认关闭">跑脚本（沙箱，默认关闭）</a> ｜
  <a href="docs/project-summary.html">当前版本一页看懂</a> ｜
  <a href="README.en.md">English summary</a>
</p>

**SmartDock 是一个开源的智能体工作台**：在对话里查真实数据、走真实业务流程；技能用 Markdown 写，点一下就能开工；写操作默认先确认再执行。同一进程里还带一套可独立使用的用户画像与行为分析引擎。Apache-2.0。

**适合谁**：想把 SOP 做成技能的业务成员 ｜ 想知道谁活跃、哪里卡住的运营 ｜ 要管权限、成本与审计的管理员 ｜ 要把业务接进来的开发者。

**怎么试**：两种方式都要先在本机打包（JDK 21 / Maven 3.8+ / Node.js ≥ 20.19），外加 PostgreSQL 17 + Redis 7（Docker 方式由容器起）；启动后用你自己的模型 Key 登录即用 → [快速开始](#快速开始)。

## 能落地的能力

> 新装默认只有核心能力：五个业务模块（画像 / 计费 / 风控 / 任务 / 文件安全）、跑脚本沙箱和文档转换默认关闭，在企业后台「平台运营 → 业务模块」里按需打开。

[1 处理文件](#1-处理文件选一个项目让助手把活干了) · [2 对话查数](#2-对话查真实数据) · [3 技能](#3-技能点一下填好问法) · [4 写操作先确认](#4-写操作先确认再执行) · [5 自动化](#5-自动化到点只读跑一轮) · [6 跑脚本（沙箱，默认关闭）](#6-跑脚本沙箱里跑跑完即拆默认关闭) · [7 数据分析与画像](#7-数据分析与用户画像)

### 1. 处理文件：选一个项目，让助手把活干了

选一个本地文件夹，上传副本建一个项目：右侧文件面板列出项目文件，在对话里让助手处理（汇总、改文件、生成结果），结果写回这个项目的会话文件夹，在右侧文件面板里预览或下载。原文件夹不会被改动。

<p align="center">
  <img src="docs/images/screenshots/01-workspace-files.gif" width="760" alt="处理文件真实操作：选择本地文件夹上传副本建项目，在对话里让助手处理文件，结果写回会话文件夹并在右侧文件面板里预览或下载">
  <br><sub>图上实际发生：选项目 → 在对话里让助手处理 → 结果回到会话文件夹 → 在右侧文件面板里预览 / 下载；原文件夹不动。</sub>
</p>

项目与文件面板说明见 [使用说明](docs/usage.md)。

### 2. 对话查真实数据

开启「任务」模块后，提问「我有哪些待办？」，模型调业务查询工具，流式给出回答；工具步骤、耗时与积分消耗全程可见。

<p align="center">
  <img src="docs/images/screenshots/02-workspace-ask.gif" width="760" alt="工作台真实问答：输入「我有哪些待办？」，助手调待办查询工具后回答当前没有待办，并显示工具步骤与积分消耗">
  <br><sub>图上实际发生（演示库录制）：提问 → 调待办查询工具 → 回答当前没有待办 → 展开工具步骤。</sub>
</p>

实现与接入方式见 [智能体引擎](docs/agent-engine.md)。

### 3. 技能：点一下，填好问法

技能是一个 `SKILL.md`：`description` 常驻目录，正文用到才读；在能力中心改完，下一轮会话直接生效。

<p align="center">
  <img src="docs/images/screenshots/03-workspace-skill.gif" width="760" alt="技能卡真实操作：点击「写周报」卡片后，输入框自动填好该技能的问法，但不会替用户发送">
  <br><sub>2027-01-02 录制。点击「写周报」后，输入框会填好问法，等你确认再发送。同组里暂时用不了的技能排在后面，点「查看原因」可了解限制。</sub>
</p>

技能格式、三层装载与角色/租户双闸见 [智能体引擎](docs/agent-engine.md)。

### 4. 写操作先确认再执行

默认「先问」档下，写工具在真正落库前停下来出确认卡，写明这一步将改什么；取消不会产生变更，确认后才执行并留审计。示例里的创建任务需先开启「任务」模块。

<p align="center">
  <img src="docs/images/screenshots/04-workspace-hitl.png" width="100%" alt="写操作确认卡：创建任务草稿时先停下来等待确认，卡片写明确认后会修改真实数据，提供取消与确认执行按钮">
  <br><sub>图上实际发生：请求创建任务草稿 → 等待确认 → 出现「确认要执行这个操作吗」卡片与取消 / 确认执行按钮。</sub>
</p>

运行模式（先问 / 自主 / 计划 / 完全访问）与确认中断机制见 [智能体引擎](docs/agent-engine.md)。

### 5. 自动化：到点只读跑一轮

用一句话描述任务、选一个时间；到点只用只读工具跑一轮，结果进通知和会话。写操作不执行，失败可在页面看原因，连续 3 次失败自动停用。

<p align="center">
  <img src="docs/images/screenshots/05-workspace-automation.gif" width="760" alt="自动化真实操作：从「写周报」模板新建自动化，表单自动填好任务说明与每周五 17:00 的定时计划">
  <br><sub>2027-01-02 录制。在自动化页点击「写周报」模板，表单会填好任务说明和每周五 17:00 的执行时间，并列出接下来五次运行的日期。</sub>
</p>

入口与用法见 [使用说明](docs/usage.md)。

### 6. 跑脚本：沙箱里跑，跑完即拆（默认关闭）

把文件放进会话文件夹，对助手说「用脚本跑一下」：默认「先问」档先出确认卡给你看脚本原文，确认后脚本才在一次性容器里执行；新写出的文件交回会话文件夹，上传的原件不动，没交回的随容器一起销毁。

<p align="center">
  <a href="docs/images/sandbox-scenario.png"><img src="docs/images/sandbox-scenario.png" width="100%" alt="SmartDock 跑脚本沙箱场景：会话文件夹 → 确认卡 → 一次性容器 → 结果回写；本机 Docker 路线断网/只读根/非 root/去能力/禁提权；OpenSandbox 服务路线非 root/系统权限清零与资源限额但没有断网和只读根"></a>
  <br><sub>跑脚本场景（点击看原图）：文件进 → 确认卡 → 一次性容器 → 结果回写；两种部署路线的隔离墙并不相同，默认关闭。</sub>
</p>

两条路线的隔离能力不同：

| 路线 | 隔离与限制 |
|---|---|
| 本机 Docker 路线 | 断网、只读根、非 root、去能力、禁提权；1 核 / 512 MiB / 进程上限 128。代价是后端要能控制宿主机 Docker（等同最高权限）。 |
| OpenSandbox 服务路线（推荐） | 非 root（固定工具镜像）、系统权限清零、1 核 / 512 MiB / 进程上限 4096；**没有断网与只读根**。后端只发 HTTP，不碰 `docker.sock`。 |

<p align="center">
  <a href="https://github.com/opensandbox-group/OpenSandbox" target="_blank" rel="noopener"><img src="docs/images/opensandbox-logo.svg" width="22" height="22" alt="OpenSandbox logo"></a>
  <sub>OpenSandbox 服务路线基于开源项目 <a href="https://github.com/opensandbox-group/OpenSandbox">OpenSandbox</a>（Apache-2.0）</sub>
</p>

> 默认关闭，只有超级管理员能打开，开启前必须通过三步检测（见 [沙箱文档](docs/sandbox.md)）。两条路线都不是“完全不可信代码也能放心跑”的强隔离，高风险脚本仍需人工审核。

### 7. 数据分析与用户画像

开启「画像」模块后，业务动作变成事件，可做会话重建、页面与路径、漏斗、留存、活跃与自定义分析；画像侧按配置维度计算评分、分群与低分复核，每次计算保留快照。

<p align="center">
  <img src="docs/images/screenshots/06-profile-analytics.png" width="100%" alt="数据分析中心真实界面：近 30 天区间，顶部六张指标卡与使用趋势折线图，左侧为画像与分析导航">
  <br><sub>图上实际发生：数据分析中心「使用概览」页，展示周活、活跃用户、单页离开率、平均停留与使用趋势（演示数据）。</sub>
</p>

画像与行为分析细节见 [用户画像引擎](docs/profile-engine.md) 与 [使用说明](docs/usage.md)。

## 快速开始

装起来就三件事，按顺序做：

1. **准备数据库**：PostgreSQL 17（存数据）和 Redis 7（缓存 / 会话），两个都必须有。
2. **启动后端**：连上数据库，监听 8090。
3. **启动前端**：浏览器打开页面（Docker 方式是 80，原生方式是 5188），完成首次初始化、录入模型 Key。

按你的机器二选一：

- **有 Docker**（Linux / macOS，或 Windows 10/11 + WSL2 + Docker Desktop）→ 看「方式一」：数据库、Redis、MinIO、后端、前端都由容器起，不用自己装 PostgreSQL / Redis。
- **没有 Docker**（Windows 10/11，或 Linux / macOS / WSL2）→ 看「方式二」：先自己装好 PostgreSQL 17、Redis 7 和 JDK / Maven / Node。

两种方式的能力差别：

- 两条路都能用：对话、专家、技能、写操作确认卡、自动化、MCP、会话文件夹、文档工具箱、用户画像与分析、企业后台。
- 新装五个业务模块、跑脚本沙箱、文档转换（PPT 转 PDF 等）默认关闭，在企业后台「平台运营 → 业务模块」里按需打开；PDF / Word / Excel 等右栏预览可直接用。
- Docker 方式自带 MinIO 容器（附件 / 头像需要在首启后按 [部署指南](docs/deploy.md) 配置）；原生方式默认不带沙箱与文档转换，需要时另装 Docker 并配置（Windows 原生后端 + Docker Desktop 的做法见 [沙箱文档](docs/sandbox.md)）；对象存储可选，不装也能用核心功能。

> 模型厂商 Key 不放在仓库里：启动并登录后，到企业后台「平台运营 → AI 模型与钥匙」录入。

### 方式一：Docker Compose（有 Docker 时推荐）

开始前确认：

- Docker Desktop（Windows 需开启 WSL2 后端）或 Docker Engine 24+ 正常运行，`docker compose version` 有输出；
- JDK 21、Maven 3.8+、Node.js ≥ 20.19 已安装（第 1 步在宿主机打包，Docker 镜像直接装入打好的 jar 与 dist）；
- 80 端口空闲；如果被占用，启动前改 `deploy/.env` 里的 `HTTP_PORT`。

下面的命令在 **bash 终端**运行：Windows 请用 WSL2 或 Git Bash，不要在 PowerShell 里直接跑。

**第 1 步，打包后端与前端**（在仓库根目录执行）：

```bash
(cd backend && mvn clean package -DskipTests)
(cd frontend && npm install && npm run build:prod)
```

做完会得到 `backend/ruoyi-admin/target/ruoyi-admin.jar` 与 `frontend/dist/`。

**第 2 步，准备配置并启动 5 个容器**：

```bash
cd deploy
cp .env.example .env
```

编辑生成的 `deploy/.env`，至少改这几项：

- `POSTGRES_PASSWORD`、`REDIS_PASSWORD`、`MINIO_PASSWORD`：数据库、Redis、MinIO 的口令；
- `SMARTDOCK_AI_CONFIG_KEY`、`SMARTDOCK_MCP_HEADERS_KEY`：两把必填的加密钥匙，必须不同（各 16/24/32 个可见 ASCII 字符，不能含空格），各用 `openssl rand -base64 24` 生成一次；`SMARTDOCK_KB_CREDENTIAL_KEY`（第三把，外接知识库凭据加密用）配置外接知识库时必填，且与前面两把不同，也可用 `openssl rand -base64 24` 生成；
- `SMARTDOCK_BOOTSTRAP_TOKEN`：全新空库的首启口令，用 `openssl rand -hex 16` 生成；已有数据的库留空；
- `SMARTDOCK_CONVERTER_TOKEN`：即使不开文档转换也要填（Compose 会校验这个变量），用 `openssl rand -base64 24` 生成。

> `POSTGRES_DB` / `POSTGRES_USER` 目前写死在 Compose 里，保持模板默认值即可。构建机连不上 Docker 软件源或走 OpenSandbox 服务路线时，在 `.env` 里设 `INSTALL_DOCKER_CLI=false` 再启动。

然后在 `deploy/` 目录启动：

```bash
docker compose up -d --build
```

`docker compose ps` 看到 postgres / redis / minio / backend / frontend 都是 running 或 healthy 就差不多了；`backend` 没有 healthcheck，再看日志出现 `Started DromaraApplication` 才算就绪：

```bash
docker compose logs backend | grep "Started DromaraApplication"
```

首次启动时 PostgreSQL 会自动执行初始化 SQL（`deploy/sql/initdb/`，默认跳过 05 演示数据），不需要手动建表；初始化失败看 `docker compose logs postgres` 和 [initdb 说明](deploy/sql/initdb/README.md)。

**第 3 步，打开页面**：浏览器访问 `http://localhost`（改过 `HTTP_PORT` 就用你改的端口）。

- 全新库会进入 `/bootstrap`，输入 `SMARTDOCK_BOOTSTRAP_TOKEN` 创建第一个负责人并改密；已有数据的库直接登录。
- MinIO 管理台在本机 `127.0.0.1:9001`（API 9000）；附件 / 头像要在首启后按 [部署指南](docs/deploy.md) 配置 `sys_oss_config` 与桶策略。
- 完整环境变量、数据目录、升级与备份见 [部署指南](docs/deploy.md)。

### 方式二：原生安装（不用 Docker）

先确认这 4 件事：

1. **PostgreSQL 17 已启动**，`psql --version` 有输出，并且你知道一个超级用户的口令（模板默认用 `postgres`；Homebrew / Linux 安装常见默认是自己当前系统用户名，没有 `postgres` 角色时把下面命令里的 `-U postgres` 换成你的超级用户）。第 1 步要用它建库、建 `pg_trgm` 扩展。
2. **Redis 7 已可达**（本机 6379 或远程均可）；下面默认按本机 `127.0.0.1:6379`、无密码写。Windows 没有官方 Redis 7 原生版：连一台远程 Redis，或安装兼容服务。
3. **JDK 21、Maven 3.8+、Node.js ≥ 20.19** 已安装且在 PATH 里（`java -version`、`mvn -v`、`node -v` 都能输出）。
4. 你在**仓库根目录**操作。Windows 用 PowerShell，并把 PostgreSQL 的 bin 目录加入 PATH（如 `C:\Program Files\PostgreSQL\17\bin`）；Linux / macOS / WSL2 用 bash。

Windows 用 PowerShell；Linux / macOS / WSL2 用 bash。下面每一步两种命令一一对应。Windows 首次运行 `.ps1` 若被策略拦住，先执行 `Set-ExecutionPolicy -Scope Process Bypass`。

**第 1 步，初始化数据库**（空库只做一次）：

这一步会创建 `smartdock` 空库，再按顺序执行 `deploy/sql/initdb/` 下的建表、初始数据和增量迁移 SQL。Windows 先设置 UTF8 编码，避免中文乱码。

Windows（PowerShell）：

```powershell
$env:PGCLIENTENCODING = "UTF8"
createdb -U postgres -E UTF8 smartdock
if ($LASTEXITCODE -ne 0) { throw "建库失败：检查 PostgreSQL 服务、角色口令或 PGPASSWORD" }
$sqlFiles = @(
  'deploy/sql/initdb/00_extensions.sql',
  'deploy/sql/initdb/01_schema.sql',
  'deploy/sql/initdb/02_reference.sql',
  'deploy/sql/initdb/03_identity.sql',
  'deploy/sql/initdb/04_role_menu.sql',
  'deploy/sql/initdb/06_profile_protocol.sql',
  'deploy/sql/initdb/07_analytics.sql',
  'deploy/sql/initdb/08_migrations.sql'
)
foreach ($f in $sqlFiles) {
  Write-Host "→ $f"
  psql -v ON_ERROR_STOP=1 -U postgres -d smartdock -f $f
  if ($LASTEXITCODE -ne 0) { throw "SQL 执行失败：$f" }
}
```

Linux / macOS / WSL2（bash）：

```bash
export PGCLIENTENCODING=UTF8
if ! createdb -U postgres -E UTF8 smartdock; then
  echo "建库失败：检查 PostgreSQL 服务、角色口令或 PGPASSWORD"
else
  for f in deploy/sql/initdb/00_extensions.sql deploy/sql/initdb/01_schema.sql deploy/sql/initdb/02_reference.sql \
           deploy/sql/initdb/03_identity.sql deploy/sql/initdb/04_role_menu.sql deploy/sql/initdb/06_profile_protocol.sql \
           deploy/sql/initdb/07_analytics.sql deploy/sql/initdb/08_migrations.sql; do
    echo "→ $f"
    psql -v ON_ERROR_STOP=1 -U postgres -d smartdock -f "$f" || { echo "SQL 执行失败：$f"; break; }
  done
fi
```

怎样算成功：上面命令没有报错，并且下面这条自检命令**输出 0 行**（清单上的表全部齐全）：

```bash
psql -U postgres -d smartdock -f deploy/sql/verify-schema.sql
```

注意：

- 如果 `psql` 提示输入口令，按提示输入，或在当前终端先设置 `PGPASSWORD` 环境变量（PowerShell / bash 都可以设）；密码别写进仓库。
- 已有数据的库不要重复建库；补迁移见 [数据库基线说明](backend/script/sql/baseline/README.md)。
- 想体验演示数据才手工执行 `deploy/sql/initdb/` 下的 `05_demo_data.optional.sql`：里面是 4 个演示账号（`admin` / `user001`~`user003`，默认密码 `admin123`）和一条演示任务；全新安装跳过它，用首启口令建第一个负责人。

**第 2 步，生成后端配置**（进入 `backend` 目录）：

全新空库运行下面的脚本，它会生成 `backend/config/smartdock.yml`（已 gitignore）：三把随机加密钥匙 + 首启口令，并把首启口令打印在屏幕上，记下来第 4 步要用。如果文件已存在，脚本不会覆盖，也不会重置钥匙。

Windows（PowerShell）：

```powershell
cd backend
./script/bin/init-backend-config.ps1
```

Linux / macOS / WSL2（bash）：

```bash
cd backend
./script/bin/init-backend-config.sh
```

已有数据的库不要运行这个脚本（会重新生成钥匙，旧密文解不开）；把原来的三把钥匙填进 `backend/config/smartdock.yml`（未启用外接知识库时 `kb-credential-key` 可留空），模板是 `backend/config.example.yml`。

**第 3 步，打包并启动后端**（仍在 `backend` 目录）：

Windows（PowerShell）：

```powershell
mvn clean package -DskipTests
./script/bin/start-backend.ps1
```

Linux / macOS / WSL2（bash）：

```bash
mvn clean package -DskipTests
./script/bin/start-backend.sh
```

- 后端默认连本机 `127.0.0.1:5432/smartdock`（用户 `postgres`、密码 `postgres`）与 `127.0.0.1:6379/0`（无密码）。如果你的数据库或 Redis 连接不同，在启动命令后追加 Spring 参数覆盖：

Linux / macOS / WSL2（bash）：

```bash
./script/bin/start-backend.sh \
  --spring.datasource.dynamic.datasource.master.password='你的库口令' \
  --spring.data.redis.password='你的Redis口令'
```

Windows（PowerShell，单行执行）：

```powershell
./script/bin/start-backend.ps1 `
  --spring.datasource.dynamic.datasource.master.password='你的库口令' `
  --spring.data.redis.password='你的Redis口令'
```

远程 Redis 还要加地址、端口与库号（例如库 0）：

```bash
./script/bin/start-backend.sh \
  --spring.data.redis.host=192.0.2.10 \
  --spring.data.redis.port=6379 \
  --spring.data.redis.database=0 \
  --spring.data.redis.password='你的Redis口令'
```

数据库不在本机时，在启动命令后再追加下面两个参数（按需）：

```bash
--spring.datasource.dynamic.datasource.master.url=jdbc:postgresql://192.0.2.10:5432/smartdock
--spring.datasource.dynamic.datasource.master.username=postgres
```

- 日志出现 `Started DromaraApplication` 就是启动成功，保持这个终端运行不要关。

**第 4 步，另开一个终端启动前端**：进入仓库根目录（刚才在 `backend` 里的话先 `cd ..`），执行：

```bash
cd frontend
npm install
npm run dev
```

打开 `http://localhost:5188`：全新库进入 `/bootstrap`，用第 2 步打印的首启口令创建第一个负责人并改密。

### 首次登录后（两种方式一样）

1. **开启需要的业务模块**：新装五个业务模块（画像 / 计费 / 风控 / 任务 / 文件安全）默认全关；到企业后台「平台运营 → 业务模块」打开要用的。试「我有哪些待办？」需要开启「任务」，看数据分析需要开启「画像」。
2. **录入模型 Key**：企业后台「平台运营 → AI 模型与钥匙」录入自己的供应商 API Key，然后回到「智能体工作台」。
3. **按需配置 MinIO**（Docker 方式）：附件 / 头像要用 MinIO 时，按 [部署指南](docs/deploy.md) 的「首启后的一次性配置」改 `sys_oss_config` 与桶策略。
4. **可选演示数据**：初始化库时额外跑过 `05_demo_data.optional.sql` 的话，可直接用 `admin` / `user001`~`user003`（密码 `admin123`）登录并看到一条演示任务；没跑就按上面的 `/bootstrap` 流程创建自己的账号。

### 必填配置速查

- `smartdock.encrypt.ai-config-key` / `SMARTDOCK_AI_CONFIG_KEY` 与 `smartdock.encrypt.mcp-headers-key` / `SMARTDOCK_MCP_HEADERS_KEY`：两把必填的加密钥匙（各 16/24/32 个可见 ASCII 字符，不能含空格、中文、全角符号，必须不同），用来加密存进数据库的模型厂商 API Key 和 MCP 请求头令牌。`smartdock.encrypt.kb-credential-key` / `SMARTDOCK_KB_CREDENTIAL_KEY` 是第三把：保护外接知识库 API Key，配置外接知识库时必填且与另两把不同；存在已启用知识库连接时缺失会拒绝启动，尚无启用连接时可启动、但保存外接知识库连接会被拒。Docker 方式手工写进 `deploy/.env`；原生方式的 `init-backend-config` 会自动生成三把。
- `smartdock.bootstrap.token` / `SMARTDOCK_BOOTSTRAP_TOKEN`：全新空库的首启口令（至少 16 位），只用于第一次打开 `/bootstrap` 建负责人；已有数据的库不需要。
- Docker 方式的 `SMARTDOCK_CONVERTER_TOKEN` 是文档转换工人与后端之间的内部令牌；即使不开文档转换也要填，否则 Compose 解析阶段会报缺变量。
- 真实密钥只放本机 / 可信服务器的 gitignored `.env` 或 `backend/config/smartdock.yml`，不提交、不写进聊天或公开文档。已有数据的库沿用原来的加密钥匙，不要重新随机；换钥匙步骤见 [部署指南](docs/deploy.md)。

## 架构与关键流程

本节放 4 张正式总览图（系统架构、能力全景、请求链路、项目结构，点击看原图）；更多可缩放专项图在 [架构图册](docs/diagrams.html)。

<p align="center">
  <a href="docs/images/architecture-system.png"><img src="docs/images/architecture-system.png" width="100%" alt="SmartDock 系统架构：浏览器经 Web 前端节点接入后端 ruoyi-admin 组合根；同进程运行 AI 助手引擎、用户画像引擎、内置采集 demo 与平台基线；右侧连接 PostgreSQL、Redis、MinIO、模型供应商、第三方 MCP 与可选 Docker 组件；底部为端口、连接类型与组件说明"></a>
  <br><sub>系统架构（点击看原图）：浏览器 → Web 前端 → 后端组合根（AI 助手引擎 / 用户画像引擎 / 内置 demo / 平台基线）→ 数据与外部服务；含端口、连接类型与组件说明。</sub>
</p>

两条引擎同进程、互不依赖：业务系统通过事件协议把数据喂给画像引擎，通过工具 SPI 把业务能力接进助手引擎；平台基线提供多租户、权限、计费、审计、文件安全与调度。核心链路：

- **一次请求**：接入 → 模型装饰器链 → ReAct 工具循环 → 工具执行 / 确认卡 → AGUI/SSE 流式输出；模型装饰器链与权限闸贯穿同一次请求。
- **写操作确认**：只读工具直接执行；默认「先问」档下写工具停在确认卡，允许后才执行，取消保留草稿，全程审计。
- **沙箱执行（默认关闭）**：脚本在一次性容器里跑；打开前通过三步检测，只有超级管理员能开。本机 Docker 路线有断网、只读根、非 root、去能力、禁提权；OpenSandbox 服务路线是非 root、系统权限清零 + 资源限额，**没有断网与只读根**，差异以 [沙箱文档](docs/sandbox.md) 为准。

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

## 接入自己的业务

- **智能体工具**：实现 `BizToolProvider`（`namespace()` / `tools()` / `execute()`）并注册成 Spring Bean；读写标记、权限门槛、审计、计费与确认卡由引擎接管。示例与完整字段见 [智能体引擎](docs/agent-engine.md)。
- **用户画像事件**：业务动作通过 `ProfileEventPublisher` 发事件（事件编号、租户上下文、数值类型三条红线），再在画像工作室配维度并重算；10 分钟接入指南见 [业务接入指南](docs/profile-integration.md)。
- **平台形态**：一个安装包装五种业务模块（画像 / 计费 / 风控 / 任务 / 文件安全），新装默认全关；Solo / Shared / Org 三种部署形态只决定展示入口，不换代码、不迁数据。

## 使用边界与诚实说明

- **这是可运行的开源参考实现，不是装上即用的 SaaS 成品**：上线前需接入自己的模型 Key、替换默认口令并完成所在组织的安全与合规评估；仓库不构成任何合规认证或法律意见。
- **沙箱默认关闭**：开启后脚本在一次性容器执行；只有超级管理员能在三步检测全过之后打开。两条路线隔离不同：本机 Docker 有断网、只读根、非 root、去能力、禁提权；OpenSandbox 服务路线非 root、系统权限清零 + 1 CPU / 512 MiB / 进程 4096，但没有断网与只读根；都不是强隔离。以 [沙箱文档](docs/sandbox.md) 和页面「加固清单」为准。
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
