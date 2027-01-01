# SmartDock 部署文档

## 1. 前置要求

- Docker 24+ / Docker Compose v2
- 构建机：JDK 21 + Maven 3.8+（后端），Node 20.19+（前端）
- 内存：最低 ≥4G；生产目标 4C8G（compose 按 8G 档固定：JVM `-Xmx2g`、PG `shared_buffers=512MB`、Redis `maxmemory 256MB`）

## 2. 构建产物

```bash
# 后端：产出 backend/ruoyi-admin/target/ruoyi-admin.jar
cd backend
mvn clean package -DskipTests

# 前端：产出 frontend/dist/
cd frontend
npm install && npm run build:prod
```

**后端镜像默认会装 docker 客户端**（只有旧路线「后端直连 Docker」要用，见第 4 节「运行环境」；只装客户端，
不装守护进程）。这一步发生在 `docker compose build backend` 的时候，构建机要连得上至少一个 Docker 软件源：

- 构建机不通外网、走沙箱服务（OpenSandbox）路线、或不需要跑脚本：`INSTALL_DOCKER_CLI=false docker compose up -d --build backend`
  （也可以写进 `deploy/.env`）。这样出来的镜像用不了旧路线：走旧路线时，管理台那页第一步会显示没找到 docker 命令。
- 有自己的软件源：`DOCKER_CE_MIRRORS="地址1 地址2"`（多个地址用引号包住），构建时按顺序试。
  默认是国内两个镜像站打头、官方源兜底。

软件源的签名钥匙按指纹钉死：拿到的不是 Docker 官方那一把就立刻停下，没签过的包装不进来。
三个软件源都连不上时构建会失败并列出试过的地址——要么修网络，要么用 `INSTALL_DOCKER_CLI=false` 跳过。

## 3. 一键起栈（deploy/）

```bash
cd deploy
docker compose up -d --build
```

编排内容：

| 服务 | 镜像 | 说明 |
|---|---|---|
| postgres | postgres:17-alpine | 数据目录为空时首次启动自动执行挂进 initdb 的基线：00 扩展 + 01..04（基线原文）+ 06/07 + 08（全部增量迁移合并）+ 09（仅写 PGDATA 完成标志，确认 08 执行完成）。**05 演示数据默认不执行**（要演示时手工 `psql -f`，见 `deploy/README.md`）。起来以后跑一次 `./scripts/verify-schema.sh`，表齐不齐以它为准 |
| redis | redis:7-alpine | 会话/幂等/限流，AOF 开启（AOF：Redis 的追加式持久化文件，重启不丢已写入数据）|
| minio | pgsty/minio（钉 digest）| 附件对象存储；9000 API / 9001 管理台仅绑 127.0.0.1；浏览器附件走 nginx `/oss/` 只读代理（不裸露 9000）|
| backend | 自建（JDK21）| 8080；数据源/Redis/加密钥匙/JWT 全走环境变量注入 |
| frontend | nginx:1.27-alpine | ${HTTP_PORT:-80}；等保（网络安全等级保护测评的安全加固口径）加固头 + 登录限流 + SSE 直通代理 + `/oss/` 只读代理 |

> 仓里的 `backend/script/docker/` 是上游 RuoYi 遗留的 MySQL 旧栈（`image: mysql:8.0.42`），与本仓 PostgreSQL 口径不符——**勿用**；一键起栈只认本目录 `deploy/`。

`.env.example` 不再带默认口令；正式部署请用 `scripts/install.sh`（缺 `.env` 时自动生成随机强口令与密钥并写入 600 权限文件，不打印密钥），或手工 `cp .env.example .env` 后填齐以下必填项：

```bash
POSTGRES_PASSWORD=... REDIS_PASSWORD=... MINIO_PASSWORD=... \
SMARTDOCK_AI_CONFIG_KEY=$(openssl rand -base64 24) \
SMARTDOCK_MCP_HEADERS_KEY=$(openssl rand -base64 24) \
SMARTDOCK_KB_CREDENTIAL_KEY=$(openssl rand -base64 24) \
SMARTDOCK_JWT_SECRET=$(openssl rand -hex 32) \
SMARTDOCK_CONVERTER_TOKEN=$(openssl rand -base64 24) \
SMARTDOCK_BOOTSTRAP_TOKEN=<请自行生成随机值，至少 16 位；不要提交真实值> \
docker compose up -d
```

> `SMARTDOCK_AI_CONFIG_KEY` / `SMARTDOCK_MCP_HEADERS_KEY` 是 AI 厂商 Key 与 MCP 请求头令牌的落库加密密钥：
> 两把必填、必须不同、16/24/32 位可见 ASCII；缺一个后端都会拒绝启动。`SMARTDOCK_KB_CREDENTIAL_KEY` 是第三把（外接知识库 API Key 加密用），
> 配置外接知识库连接前必须配置且与另两把不同：存在已启用知识库连接时缺失会拒绝启动，尚无启用连接时可启动、但保存外接知识库连接会被拒。
> 旧版内置钥匙加密的 AI / MCP 历史密文会在首次启动自动换锁（`EncryptKeyMigrationRunner`）；外接知识库表是新表、没有旧内置钥匙密文可迁，
> 更换第三把后需在页面重新保存连接密钥。换完请到厂商后台把对应 Key/令牌也换新。
>
> `SMARTDOCK_JWT_SECRET` 是 Sa-Token JWT 签名密钥（`application.yml` 使用 `${SMARTDOCK_JWT_SECRET:...}`）；正式环境不得使用仓库演示默认值，建议 `openssl rand -hex 32`。
>
> 全新库还要设置 `SMARTDOCK_BOOTSTRAP_TOKEN`（至少 16 位随机值，可用 `openssl rand -hex 16` 生成；
> 请自行生成随机值、不要提交真实值；也可写进 `deploy/.env`，Compose 会自动读取），第 4 步用它建第一个负责人；
> 老库已有账号可留空。

## 4. 首启后的一次性配置

1. **建第一个负责人**：全新库不预置任何账号。浏览器打开 `http://<host>/bootstrap`，
   用启动时设置的 `SMARTDOCK_BOOTSTRAP_TOKEN`（`openssl rand -hex 16`，≥16 位）创建 owner；
   首登会强制改密。老库升级（已有账号）跳过这一步，直接登录；
2. **确认部署形态并开启业务模块**：首启向导让 owner 选 Solo（单人）/ Shared（小团队）/ Org（组织），
   只决定展示哪些管理入口，不换代码、不迁数据；之后可在头像菜单 → 部署形态 调整，回退逐级检查。
   新装五个业务模块默认全关、只留核心，在企业后台「平台运营 → 业务模块」按需打开，开关即时生效；
   老库升级按现有授权回填；企业后台首页的「开始使用」清单也会按权限给出业务模块、AI 模型与钥匙、邀请或管理成员、部署形态四步入口；
3. 企业后台「平台运营 → 高级设置 → AI 模型与钥匙」录入供应商 API Key（基线刻意不带任何密钥）；再到「平台运营 → 定价中心」核对默认倍率、成本价并上架套餐；
4. 附件访问：用 `scripts/install.sh` 首装时会自动创建 MinIO 桶 `smartdock`、设置匿名只读下载，并回写 `sys_oss_config`：`endpoint=minio:9000`、`domain=http://<公网基址>/oss`、`access_policy=1`、`status=0`；浏览器经 nginx `/oss/` 只读代理访问，不直接把 9000 暴露公网。手工配置时同样按此口径（`endpoint` 不能带 `http://`，`domain` 不带 `/oss` 时附件会 404）；
5. 上生产前确认三处口令与默认密钥：`POSTGRES_PASSWORD` / `REDIS_PASSWORD` / `MINIO_PASSWORD`、`SMARTDOCK_JWT_SECRET` 均已由 `.env` 注入随机值（`scripts/verify.sh` 会扫描默认值 0 残留）。`api-decrypt` 的 RSA 接口加密密钥对前后端成对写死，本批暂未改，列上线前待确认；
6. （可选）调低 JVM：编辑 compose 的 `JAVA_OPTS`。

### 运行环境（跑脚本，可选）

「运行环境」默认关。打开后助手可以在隔离沙箱里跑脚本：非 root、只挂本会话的文件、限时 / 限内存，
跑完沙箱就拆。有两条路线：

| 路线 | 谁去开容器 | 适合 | 代价 |
|---|---|---|---|
| **沙箱服务（OpenSandbox，推荐）** | 一个单独的服务 opensandbox，后端通过官方 Java SDK 交给它 | 后端也在容器里（本 compose 默认就是） | 多一个常驻容器（opensandbox），多构建一个工具镜像 |
| 本机 Docker 路线（旧路线：后端直连） | 后端自己敲 docker 命令 | 裸机部署，或本来就把 Docker 控制通道交给后端 | 后端容器 = 这台机器的最高权限；后端换成非 root 账号后，跑脚本会在「把房间交给小房间账号」那一步失败 |

两条路线的隔离能力不同：**本机 Docker 路线**有 `--network none`、`--read-only`、`--pids-limit 128`、`--memory 512m`、`--cpus 1`、`--cap-drop ALL`、`no-new-privileges`；**OpenSandbox 路线**实测没有断网与只读根、进程上限 4096，只限 1 CPU / 512 MiB，非 root 与去能力靠按 digest 钉死的工具镜像自带。页面「加固清单」按实际路线逐项如实标，不要当成所有路线都断网只读。

#### 路线一：沙箱服务（OpenSandbox）

后端不装 docker 客户端、不接控制通道。opensandbox 是这套栈里唯一能控制宿主机 Docker 的服务（全机只有它握
`docker.sock`），后端用官方 Java SDK 和它说话。镜像、加固参数、挂哪个目录、任务限时都由后端决定，它只执行
（`deploy/opensandbox/README.md`）。

> **先看这条（2026-12-10 实测口径）**：单机/本机验证过的是 **server 在默认 bridge、发布 8080** 的形态。
> 仓里默认的 `opensandbox` 服务在 `internal: true` 的 `tools_net` 上、不发布端口；后端虽然能通过
> `http://opensandbox:8080` 连上它，但 server 报给后端的沙箱 endpoint 是 `host_ip:port`，后端/沙箱不一定够得到。
> 下面步骤按验证过的 bridge 形态写：本机原生后端用 `deploy/docker-compose.local-sandbox.yml`（发布 `0.0.0.0:8080`，需要宿主机防火墙封住公网）；云上单机用 `deploy/docker-compose.cloud-sandbox.yml`（`scripts/install.sh` 自动使用，8080 只绑 `172.17.0.1`，不监听公网）。Windows 原生后端、`eip`、8080 防火墙和完整排错见 **[sandbox.md](sandbox.md)**。

**OpenSandbox 路线沙箱里实测有哪些墙**（2026-12-09 在测试机上量的，这个版本）：非 root、去掉系统权限——靠工具镜像的
`USER 65534` 自带；内存上限 512 MiB（这个版本还给 1 GiB 交换分区）；进程数上限 4096。
**OpenSandbox 路线没有断网与根目录只读。** 管理台「加固清单」逐项如实标，没量的写「没测」，不冒充通过。

打开步骤：

1. 准备配置和钥匙（钥匙只放环境变量，别写进源码）：

   ```bash
   cd deploy
   cp opensandbox/config.toml.example opensandbox/config.toml
   openssl rand -hex 16          # 这把钥匙两边共用
   ```

   改 `opensandbox/config.toml` 两处：`api_key` 填上面生成的值；`allowed_host_paths` 填会话文件夹在
   宿主机上的绝对路径。再写进 `deploy/.env`（已 gitignore）：

   ```bash
   SMARTDOCK_RUNTIME_SANDBOX_URL=http://172.17.0.1:8080
   SMARTDOCK_RUNTIME_SANDBOX_API_KEY=<上面生成的值>
   SMARTDOCK_RUNTIME_SANDBOX_HOST_WORKSPACE=/绝对路径/assistant-workspace
   ```

   `172.17.0.1` 是默认 bridge 的网关；以 `docker network inspect bridge` 的 `Gateway` 为准。
   后端也在容器里时**不要**在 `config.toml` 里设 `eip`（让它按 `host_ip` 报地址）；原生后端才需要
   `eip = "127.0.0.1"`，见 [sandbox.md](sandbox.md)。

   后端容器里的会话文件夹默认落在 compose 的 `${SMARTDOCK_RUNTIME_SANDBOX_HOST_WORKSPACE:-./data/assistant-workspace}`，
   所以这个值通常就是 `deploy/data/assistant-workspace` 的绝对路径。**已有会话文件的部署先迁数据**：
   这一行挂上之后，卷里原来的会话文件夹会被这个宿主机目录盖住（数据还在卷里），拷贝命令见 compose 里的注释。

2. 构建工具镜像并查它的 digest（在 `deploy/` 目录）：

   ```bash
   docker compose --profile tools build tools
   docker image inspect --format '{{.Id}}' smartdock-tools:1.0
   ```

   把查到的 `sha256:…` 写进 `.env` 的 `SMARTDOCK_RUNTIME_SANDBOX_IMAGE`。**镜像必须按 digest 钉死**：
   非 root 和能力清零是镜像本身的属性，只写名字的话下次构建 / 拉取可能换成另一份镜像，这两道墙就静默失效了。

   工具镜像里有 Python 3.12、pandas / openpyxl / python-docx / python-pptx、LibreOffice、中文字体（Noto Sans CJK）、
   pandoc、poppler（pdftotext）、jq、git、zip / unzip。体积较大，首次构建要能访问 apt / pip 源；连不上官方源的机器在 `.env`
   里设 `TOOLS_APT_MIRROR` / `TOOLS_PIP_INDEX_URL` / `TOOLS_BASE_IMAGE`（见 `.env.example`）。

3. 起沙箱服务并让后端读到新环境变量：

   ```bash
   docker compose --profile tools -f docker-compose.yml -f docker-compose.local-sandbox.yml up -d opensandbox
   docker compose up -d backend
   ```

   这条 override 只改 server 的网络、端口和配置挂载：把它从 `tools_net` 移到默认 bridge，并发布
   `0.0.0.0:8080`。**不要对公网开放 8080**；Linux 用 `ufw`/`firewalld` 只放行本机和
   `172.17.0.0/16`，Windows 用防火墙规则，见 [sandbox.md](sandbox.md)。

   这条路用不上后端镜像里的 docker 客户端，可以在 `.env` 里设 `INSTALL_DOCKER_CLI=false` 再 `--build`
   （后端镜像里不再有 docker 命令）。

4. 到「管理 → 运行与存储」点「重新检测」，三步全绿后打开「允许助手跑脚本」。

打开后每次使用前都会探一次沙箱服务（3 秒）；探不通就把这一趟判为没跑，不会降级到本机执行。开关开着而状态
不是「可用」时，每 60 秒自动复检一次，三步又全绿就自动恢复（等不及可以点「重新检测」）。

小房间的参数：512 MiB 内存 / 1 核 / 非 root（65534）；一个任务一个沙箱，用完即删；全机同时最多 2 个
（体检也占名额）；带我们标签、起了超过 5 小时的沙箱每 10 分钟清一次（正常最晚 4 小时）。

**写盘也有上限**（两条路线都管）：一趟脚本在小房间里写出来的东西比刚拷进去时多出
`SMARTDOCK_RUNTIME_SCRIPT_DISK_LIMIT_MB`（默认 1024 MB）以上，沙箱就被强拆、结果不交回，
助手收到「写盘超过上限」。工作目录挂的是宿主机的盘（多半和数据库同盘），别把它调得比空闲空间还大。

这一路的「加固清单」是量出来的：体检时在真实的测试沙箱里逐项看身份、网卡、内存上限、进程数上限、系统权限、
根目录是否只读；没量的那一行写「没测」，不冒充通过。

**页面怎么读**（服务器明明有 Docker，页面却写「自己没有 docker」——这是对的，不是检测坏了）：

- 「这个服务进程」一栏说的是后端自己：它不装 docker、不接控制通道，这一行写「自己没有 docker」才是安全的；
  反过来写「自己就能连上 Docker」才是要拆控制通道的警告。
- 「沙箱服务」一栏是它报的：在不在应答、固定镜像、宿主目录、上次体检有没有真跑通、最近检测时间。
- 后端刚重启过时，库里存的结论还是「可用」，可量到的数只在内存里、重启就没了：页面如实写「没量：后端刚重启过，
  上次量到的数丢了；一分钟内会自动重量」，不用手点。
- 三步哪一步没过，「怎么接上」会给一条能直接复制的命令（起沙箱服务 / 构建工具镜像 / 查镜像 digest / 配宿主目录）。

#### 路线二：旧路线（后端直连 Docker）

它需要三个前提：

1. 后端镜像里有 docker 客户端（`deploy/backend/Dockerfile` 构建时默认会装 `docker-ce-cli`；
   用 `INSTALL_DOCKER_CLI=false` 构建出来的镜像没有，见第 2 节）；
2. 会话文件夹目录在宿主机和后端容器里是**同一个绝对路径**。小房间（跑脚本的容器）是宿主机的 Docker
   起的，它只认宿主机上的路径——两边不一样，脚本就看不到会话里的文件，写出来的文件也交不回来；
3. 后端容器能控制宿主机的 Docker。默认 compose 这两样都**不**挂；要开时在 `deploy/docker-compose.yml`
   的 `backend` 服务 `volumes:` 下取消注释下面两行，再 `docker compose up -d`：

   ```yaml
   volumes:
     - ./logs/backend:/app/logs
     - /app/data/assistant-workspace:/app/data/assistant-workspace
     - /var/run/docker.sock:/var/run/docker.sock
   ```

   > 第一行冒号两边必须一字不差：右边是后端容器里的会话文件夹目录（跟着 `assistant.compaction.workspace-dir`
   > 走，默认就是 `/app/data/assistant-workspace`），左边是宿主机上的目录，Docker 只认宿主机上的路径。
   > 挂上之后会话文件夹就留在宿主机的这个目录里。
   > ⚠ 它挂在原来的 `backend_data` 卷**里面**：挂上之后，卷里原有的会话文件夹会被这个宿主机目录盖住、看不见
   > （数据还在卷里，没丢）。已经有会话文件的部署，先把卷里的 `assistant-workspace` 拷到宿主机目录再挂
   > （命令见 `deploy/docker-compose.yml` 同一处注释）。
   > 第二行接上 = 后端容器能控制宿主机的 Docker，等于整台机器的最高权限，请自行决定。
   > 没接上时只有「跑脚本」用不了，表格 / 文档照常能改。

打开位置：「管理 → 运行与存储」，三步检测（找得到 docker 命令 / 连得上服务 / 跑得起加固过的
测试小房间）全绿才算打开；之后每天凌晨复检，每次使用前再探 3 秒。第 3 步会真挂一个会话文件夹目录
验「文件进得去出得来」，没过时页面写明缺哪一行。这条路线的体检只验「小房间跑得起来」，不逐项量墙，
所以加固清单里小房间那几行写「没测」。没装 Docker 的机器只给安装命令和文档位置——没有「安装」按钮，
服务端不替管理员改系统。

两种路线都**不会自动安装**任何东西：工具镜像缺东西时，管理页只提醒缺什么、给一条构建命令。

### 文档转换（可选）

让助手把会话里的 PPT / PPTX 转成 PDF（会话文件夹支持 `.ppt` 与 `.pptx`）。
默认关闭（`assistant.conversion.enabled=false`），
关着时助手没有 `convert_document` 这件工具，管理页显示「未启用」，**不会自动装 Docker、不会自动拉镜像**。

**已启用文档转换的旧环境**，先从新包同步 `deploy/converter/`，在 `deploy/` 下运行 `docker compose --profile conversion up -d --no-deps --build --scale converter=2 converter`（按原有工人数调整）。确认工人运行 `smartdock-converter/1.1` 后再更新后端。新版工人兼容旧后端。旧工人可以交回已领取的任务，但缺少本次认领编号，无法从新后端领取新任务。升级脚本只更新应用和 SQL，不替换工人。

打开步骤：

1. 生成工人令牌（只放环境变量，别写进源码）：

   ```bash
   export SMARTDOCK_CONVERTER_TOKEN=$(openssl rand -base64 24)
   # 写进 deploy/.env（已 gitignore）：SMARTDOCK_CONVERTER_TOKEN=...
   #                          SMARTDOCK_CONVERSION_ENABLED=true
   ```

2. 起后端与两个工人：

   ```bash
   cd deploy
   docker compose up -d --build backend
   docker compose --profile conversion up -d --build --scale converter=2
   ```

3. 登录 admin 打开「管理 → 运行与存储」，在「文档转换」块点「打开转换任务页」，看到「运行中」和 2 个在线工人即可用。

工人口径（与设计页一致）：

| 项 | 值 |
|---|---|
| 每个工人 | 3 GB 内存 / 1.25 CPU / pids 256 / shm 512 MB |
| 隔离 | 只接 `converter_net`（`internal: true`，无外网）/ UID 10001 / 只读根 / tmpfs 1 GB / 去能力 / 禁提权 |
| 单件 | 转换器上限 50 MB、300 页、180 秒；结果另存进会话文件夹，受它的单文件上限 10 MB 约束（转出来超过 10 MB 直接判失败、不重试——同一个原件再转一遍还是这么大）。网页上传的源文件也先受这一道约束 |
| 队列 | 默认 Redis Stream（`smartdock:conversion:tasks`）；任务单与租约都在数据库，队列坏了由 5 秒补扫兜底 |
| 用完即走 | 一个容器同时只做一件；做满 20 件退出，由 compose 重启一个干净容器 |

`SMARTDOCK_CONVERSION_QUEUE_PROVIDER` 可选 `redis` 或 `db`。RocketMQ 适配器是第二期，
第一期不引入客户端；不要指望「自动探测」——机器上可能有别人家的 MQ。

健康检查：没有排队任务时 `/actuator/health` 恒为 UP（工人全掉线也不影响用户）；有排队却 60 秒
没有任何工人心跳时变 DOWN；管理员点「暂停接单」只停新任务，已排队的保留。

**中文文件名与本地编码（D14）**：转换器读写会话文件夹里的中文文件名，后端 JVM 必须看到 UTF-8 本地编码。
`deploy/backend/Dockerfile` 已设 `LANG=C.UTF-8` / `LC_ALL=C.UTF-8`；Linux / macOS 的裸机启动脚本（`start-backend.sh` /
`ry.sh`）与下方裸机命令都同时带上了 `-Dfile.encoding=UTF-8`、`-Dsun.jnu.encoding=UTF-8` 与
`LANG=C.UTF-8` / `LC_ALL=C.UTF-8`。Windows 的两个脚本（`start-backend.ps1` / `ry.bat`）只带前两个 JVM 参数就够：
Windows 上的 JVM 用系统自带的 Unicode 接口读写文件名，`LANG` / `LC_ALL` 对它不起作用，设不设
`-Dsun.jnu.encoding` 都跟系统代码页走（2026-12-20 在 Win10 + JDK 21 实测：不带编码参数启动时 `sun.jnu.encoding` 是 GBK，
用这样一台默认 JVM 新建 / 列出 / 读回 / 改名中文文件名——含带空格、带子目录、带 emoji 的——全部正常）。
在 POSIX 上若宿主机 locale 是 POSIX / ASCII，`sun.jnu.encoding` 会落成 `ANSI_X3.4-1968`，工人读中文路径直接
`InvalidPathException`（2026-12-06 实测）。注意 `-Dsun.jnu.encoding=UTF-8` 在 HotSpot 上可能不生效，
**POSIX 上必须同时设 locale 环境变量**（部署守卫：POSIX 脚本与本文档的裸机命令两样都查，Windows 脚本只查 JVM 参数）。

### 右栏文本预览上限（可选）

右栏看文本 / Markdown / CSV / JSON 时，读接口一次最多回
`assistant.workspace.preview-limit-bytes`（默认 1 MB，环境变量
`SMARTDOCK_ASSISTANT_WORKSPACE_PREVIEW_LIMIT_BYTES`，夹在 1 KB–8 MB）。超了只回开头一段并提示下载。
前端另有一道保险：Markdown / JSON 超过 512 KB 字符时按纯文本显示，不整份转 DOM（防大文件点开就卡）。

### 上传上限的三个数（可选）

会话文件夹单个文件收 10 MB，外面还有两道全站的上传上限。从外到内小的先拒，2026-12-06 在测试机上逐道实测过：

| 哪一道 | 配置在哪 | 默认 | 超了用户看到什么 |
|---|---|---|---|
| 网关（nginx） | `deploy/frontend/nginx.conf` 的 `client_max_body_size` | 100 MB | 网关自己的 413 页面（不是人话） |
| 应用容器 | `spring.servlet.multipart.max-file-size / max-request-size` | 500 MB | 连接直接被断开，浏览器只看到「网络错误」 |
| 会话文件夹单文件 | 代码里的常量（`WorkspaceStore.DEFAULT_FILE_LIMIT`） | 10 MB | 「文件太大：单个文件最多 10 MB，这份大约有 N MB…」 |

**别把容器这道调到 10 MB 以下**：对带大小的上传请求，容器在请求进入应用之前就按自己的上限比较、超了直接断开连接，
用户只看到「网络错误」，拿不到「文件太大」的提示——这道检查发生在应用的过滤器之前，应用拦不住。两个上限倒挂时后端
启动日志里会有一条 WARN 说明；按默认配置部署不用管这一节。

「文件太大」这句提示**经网关上传一定拿得到**（网关先把请求体收完再转给后端）。绕过网关用浏览器直连后端端口时拿不到
（浏览器只看到「网络错误」），命令行客户端直连则拿得到——所以浏览器访问请一律走网关。

## 5. 多实例部署（AI 助手水平扩容）

单机默认 `local` 模式，零 Redis 依赖。要让两台以上后端同时服务 AI 助手，必须满足下面四条，
缺一条就会出现「确认卡在 A、作答落到 B」「停止只停了个提示」这类假成功：

1. **全集群同一个共享状态模式**：所有节点都设 `SMARTDOCK_ASSISTANT_SHARED_STATE_MODE=redis`；
   不要一部分 `local`、一部分 `redis`（`local` 节点会把别台的活 run 判死并收尾）。
2. **每台实例 id 唯一**：`SMARTDOCK_ASSISTANT_INSTANCE_ID=backend-a` / `backend-b`（或用默认的
   `hostname:pid:随机码`）。同一个 id 起两个进程会被启动校验拒绝——否则两边都认
   「owner 是我」，互相收掉对方的活 run。
3. **入口按会话粘性分流**：nginx 必须按 `X-Thread-Id` 做一致性哈希（同一会话固定落到同一台机器的分流算法），并把
   `SMARTDOCK_ASSISTANT_STICKY_REQUIRE_HEADER=true` 打开（缺头直接 400，避免静默落错机）：

   ```nginx
   upstream smartdock_backend {
       hash $http_x_thread_id consistent;
       server 10.0.0.11:8090;
       server 10.0.0.12:8090;
   }
   ```

   没有一致性哈希时，`/agui/run`、HITL 确认卡、反问作答、续看都可能落到没有现场的另一台；
   此时助手会回「刷新页面后再试」的人话，但体验仍然会坏。
4. **数据库先升级再放流量**：先执行 `backend/script/sql/migration/` 里本期新增的脚本
   （至少 `2026-11-01_assistant_run_owner.sql` 与 `2026-11-01_assistant_attachment_owner.sql`），
   再滚动重启后端；滚动期间先把旧节点从 upstream 摘掉，避免旧版本（没有 owner 字段）
   和新版本混跑。

> **变量改名说明（2026-11-22）**：本节这些开关原名 `DCS_ASSISTANT_*`，现统一为
> `SMARTDOCK_ASSISTANT_*`（与 `SMARTDOCK_AI_CONFIG_KEY` 等既有变量同一风格）。
> `application.yml` 里做的是**双读**——新名优先、旧名兜底，所以已经按旧名部署的环境
> 不用改也能正常起。旧名保留到下个大版本，新部署请一律用新名。

> 计划卡、确认结果、实例租约放在 Redis 的 `global:asst:` 前缀下
> （`AssistantSharedState.KEY_PREFIX`；**不是** `global:smartdock:asst:`，
> 按前缀排查时请以代码常量为准）；
> 回答正文、用户作答内容不落 Redis。本机仍保留 `threadSessionManager` 的会话现场，
> 所以「会话固定回原机器」是正确性前提，不是性能优化。

## 6. 裸机部署（不用 Docker）

1. PostgreSQL 17：建空库后按序执行 `backend/script/sql/baseline/` 的七个 SQL（01→07；05 为可选演示数据，默认不加载，要演示时再手工执行）；
2. Redis 7：设置 requirepass；
3. 启动：
   ```bash
   LANG=C.UTF-8 LC_ALL=C.UTF-8 java -Duser.timezone=GMT+8 \
     -Dfile.encoding=UTF-8 -Dsun.jnu.encoding=UTF-8 \
     -jar ruoyi-admin.jar \
     --server.port=8090 \
     --spring.datasource.dynamic.datasource.master.url=jdbc:postgresql://127.0.0.1:5432/smartdock \
     --spring.datasource.dynamic.datasource.master.password=<你的库口令> \
     --spring.data.redis.host=127.0.0.1 --spring.data.redis.port=6379 --spring.data.redis.database=0 \
     --spring.data.redis.password=<你的Redis口令>
   ```
4. 前端 `npm run build:prod` 后把 `dist/` 交给任意静态服务器，`/prod-api` 反代到 8090
   （参考 `deploy/frontend/nginx.conf`，注意保留 SSE 关缓冲配置）。

## 7. 升级

正式交付包自带脚本（在 `deploy/` 下，服务器目录 `/opt/smartdock`）：

```bash
bash scripts/upgrade.sh 'update/smartdock-<tag>.tar.gz'
# 仅需回滚时单独执行。回滚会删库重建，丢失备份后的新增数据。
# bash scripts/upgrade.sh --rollback '<时间标签>'
```

旧服务器先按[部署包说明](../deploy/README.md#升级与回滚)同步升级脚本及辅助文件，确认有 `python3`（3.8+）和 `flock`。脚本核对本机版本和同版执行凭据（`state/migration-receipt.json`），校验新包，备份到 `update/bak/<时间>/`，单事务执行新增 SQL，再换应用、重建并验收。回滚会一并恢复根目录与 `state/` 的两份版本记录、迁移清单和执行凭据。缺清单时仅接受匹配版本的执行凭据，不能按现有 SQL 目录补录；旧版只有按目录生成的清单、没有独立执行凭据时会在写入前停止，需按[旧版清单缺失时](../deploy/README.md#旧版清单缺失时)核实补齐。

手工步骤（无脚本时）：

- 后端：重新 `mvn package` 后 `docker compose up -d --build backend`；
- 前端：重新 `npm run build:prod` 后 `docker compose up -d --build frontend`（`dist/` 是打进镜像的，见 `deploy/frontend/Dockerfile`）；
- 数据库：本基线之后的结构变更一律新增 `NNN_*.sql` 增量脚本，按序执行；
- 老库升级（已有账号）：跳过 `/bootstrap`，也不用配 `SMARTDOCK_BOOTSTRAP_TOKEN`；模块开关与部署形态由 `2026-12-14_platform_pivot_module_gate.sql` 按现有授权与账号回填（owner 取第一个启用超管，没有则取最小 user_id），升级后到企业后台「平台运营 → 业务模块」与头像菜单 → 部署形态 复核一次；
- 演示数据：`05_demo_data.optional.sql` 默认不自动加载，新库老库同口径；要演示时手工 `psql -f`（命令见 `deploy/README.md`）；
- 手工回滚时要同时还原对应版本的应用、数据库、两份版本记录、迁移清单和执行凭据（`state/migration-receipt.json`）。`docker compose down` 只停栈，保留数据卷也不会撤销 SQL。仅恢复数据库后，须重新核实迁移状态再使用升级脚本。

**前端静态文件改用「绑定挂载」时的两个坑**（绑定挂载：把宿主机的 `dist/` 目录直接挂进 nginx 容器，容器读的就是宿主那份文件。一键起栈不是这种方式，以上一条为准）：

1. **挂载只读时 `docker cp` 必失败**——往容器里拷文件会被拒。要换文件，改宿主机上的目录。
2. **用 `mv` 把新旧目录对调后，容器读到的还是旧文件**——挂载在容器启动时就认准了当时那个目录，对调后它仍指着旧的那份；
   `nginx -s reload` 不管用（它只重读配置，不重新挂载），必须 `docker restart <前端容器>`。

验证（比看页面快，能直接抓到「没换过来」）：宿主与容器内各看一次入口 js 的文件名，两者必须一致。

```bash
grep -o 'index-[A-Za-z0-9_-]*\.js' <宿主 dist 目录>/index.html
docker exec <前端容器> grep -o 'index-[A-Za-z0-9_-]*\.js' /usr/share/nginx/html/index.html
```

## 8. 健康检查

正式环境先跑统一验收脚本：

```bash
cd /opt/smartdock/deploy && bash scripts/verify.sh
```

覆盖密钥默认值、容器健康、PostgreSQL 表清单/时区、Redis PING、MinIO 桶与 `/oss/` 代理、后端 API、容器内 JWT 注入、监听端口（禁止公开 5432/6379/9000/9001/8080）、日志轮转/备份 cron、OpenSandbox 配置与 digest。调试/监控端点经 nginx 一律 404（等保口径，见 nginx.conf），健康状态看容器层：

```bash
docker compose ps                    # 各服务 healthcheck 状态
docker logs -f smartdock-backend --tail 200   # 后端无独立探针, 看启动日志与 GC（垃圾回收）/异常
```
