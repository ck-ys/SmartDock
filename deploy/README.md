# SmartDock 部署包

本部署包 = **单机 Docker Compose 五件套（postgres / redis / minio / backend / frontend）+ 可选 OpenSandbox 沙箱 + 一套可重复执行的安装/升级/备份/清理/移除脚本 + 安装说明**（文档转换工人 `converter` 是可选 profile，默认不起）。
本项目用 **PostgreSQL 17**；前端网关不含 monitor / warm-flow 两段。

## 目录

```
deploy/
├── docker-compose.yml                  # 核心五件；--profile tools 起 OpenSandbox；--profile conversion 起文档转换
├── docker-compose.cloud-sandbox.yml    # 云上 OpenSandbox override：bridge 形态，8080 只绑 172.17.0.1
├── .env.example                        # 配置模板（正式安装由 install.sh 自动生成随机密钥到 .env）
├── ops/logrotate-smartdock             # 主机侧日志轮转模板（install.sh 安装到 /etc/logrotate.d/smartdock）
├── sql/
│   ├── initdb/                 # 首启自动执行：00 扩展 + 01..04 基线 + 06/07 + 08 迁移合并版 + 09 完成标志（只写 PGDATA；05 演示数据不自动执行）
│   └── verify-schema.sql       # 建表自检（输出 0 行 = 清单上的 154 张表齐全）
├── scripts/
│   ├── install.sh                      # 正式首装：校验密钥 → 起核心五件 → 等 08 迁移完成标志 → 建桶/回写 OSS 配置 → 起沙箱 → 安 cron/logrotate → verify
│   ├── upgrade.sh                      # 升级/回滚：核对执行记录 → 备份 → 单事务 SQL → 换 jar/dist → 验收
│   ├── migration_state.py              # 核对版本、执行记录与快照，计算新增迁移（Python 3 标准库）
│   ├── backup.sh                       # 数据库备份 + 保留 N 天（默认 7；cron 每天 03:00）
│   ├── verify.sh                       # 统一验收：密钥/容器/库表/时区/OSS/端口/沙箱/日志轮转
│   ├── cleanup.sh                      # 安全清理（默认 dry-run；--apply 真删）：旧备份/临时包/悬空镜像与构建缓存
│   ├── remove.sh                       # 停服 / 卸载 / 删除运行数据（--purge 需 --yes）
│   ├── dump-db.sh                      # 原子备份运行中的库（备份校验后再落盘）
│   ├── restore-db.sh                   # 恢复备份；支持 --yes / --recreate / --no-start
│   ├── export-remote-db.sh             # 从任意可达 PG 导出（跨机迁移用）
│   ├── dump-data.js                    # 无 pg_dump 时的数据导出（只导数据）
│   ├── verify-schema.sh                # 旧版建表 + 种子自检入口（保留兼容）
│   ├── lib.sh                          # 脚本共用函数
│   ├── package.ps1 / package.sh        # 打交付包：固定 commit 记录 + manifest/md5/LF 规范化 + 剔除本地密钥
│   └── deploy.sh                       # 旧版手工起栈脚本（新装请用 install.sh）
├── backend/Dockerfile                  # JDK21 + GMT+8 + UTF-8 + exec 顶 PID1（INSTALL_DOCKER_CLI=false 时跳过 docker 客户端）
├── frontend/{Dockerfile,nginx.conf}    # 80 网关 + /prod-api 反代 + /oss/ 只读代理到 MinIO + 登录限流/安全头
└── data/ logs/ backups/ update/ state/ # 运行时生成，已 gitignore
```

## 快速开始（全新云服务器，推荐 `/opt/smartdock`）

```bash
# 0) 服务器需已有 Docker 24+、Compose v2、Python 3.8+（python3，无需安装第三方包）和 flock。
# 安全组只放行 22 / 80；5432 / 6379 / 9000 / 9001 / 8080 不要对公网开放（9001 用 SSH 隧道）

# 1) 上传交付包并解到 /opt/smartdock
mkdir -p /opt/smartdock
tar -xzf smartdock-<日期>.tar.gz -C /opt/smartdock --strip-components=1
cd /opt/smartdock/deploy

# 2) 一条首装（缺 .env 会自动生成随机强口令/密钥，绝不打印密钥；沙箱默认启用）
#    使用外接知识库前在 .env 补 SMARTDOCK_KB_CREDENTIAL_KEY（须与前两把不同）
#    容器内构建工具镜像若网络慢，可先指定镜像源（只填主机名）：
#    TOOLS_APT_MIRROR=mirrors.aliyun.com bash scripts/install.sh --public-url http://<公网IP或域名>
bash scripts/install.sh --public-url http://<公网IP或域名>[:端口]

# 3) 建第一个负责人：浏览器打开 http://<IP>/bootstrap
#    一次性口令在 deploy/.env 的 SMARTDOCK_BOOTSTRAP_TOKEN（不要贴到公开处；建完 owner 后清空并重启 backend）
```

> 生产基线**不预置任何演示账号**（没有 admin/admin123）。要演示数据时，首启后手工执行：
> `docker compose exec -T postgres psql -U postgres -d smartdock -f /opt/smartdock/demo/05_demo_data.optional.sql`

首次安装脚本会做的固定步骤：

1. 校验 `.env`：口令/JWT 不能是默认值；两把必填加密钥匙 16/24/32 位且不同，知识库第三把钥匙（如启用）也须合规且不重复；JWT 至少 32 位；生成 `SMARTDOCK_CONVERTER_TOKEN` 等必填项；
2. 生成 `opensandbox/config.toml`（api_key 与 `.env` 同步、allowed_host_paths=工作目录绝对路径、host_ip=172.17.0.1），构建 `smartdock-tools:1.0` 并把镜像 ID（digest）写入 `.env`；
3. `docker compose up -d postgres redis minio` → 等库初始化完成（`sql/initdb/09_initdb_complete.sh` 在 08 迁移全部成功后把完成标志写入 PGDATA）→ 建 MinIO 桶 `smartdock`（匿名只读下载）→ 回写 `sys_oss_config`：
   `endpoint=minio:9000`、`domain=${SMARTDOCK_PUBLIC_URL}/oss`、`access_policy=1`、`status=0`；
   首装的 `state/migration-receipt.json` 只在完成标志出现后才写入；08 失败后容器重启即使显示健康，安装脚本也会超时退出且不写执行凭据。此时查看 `docker compose logs postgres`，确认是刚初始化的空库可清掉 `data/postgres` 后重试；不要只凭 08 的段标题手工补凭据。
4. 构建并启动 `backend` / `frontend`（backend 镜像不装 docker 客户端）；
5. 起 `opensandbox`（bridge 形态，8080 只绑 `172.17.0.1`）；
6. 安装 `/etc/cron.d/smartdock-backup`（每天 03:00）、`/etc/cron.d/smartdock-cleanup`（每周日 03:30）、`/etc/logrotate.d/smartdock`；
7. 运行 `bash scripts/verify.sh` 验收。

### 服务器目录与数据

- 服务根目录：`/opt/smartdock/`（`deploy/` 是编排与脚本、`backend/` 是 jar、`frontend/` 是 dist）
- PostgreSQL 数据：`deploy/data/postgres`；Redis：`deploy/data/redis`；MinIO：`deploy/data/minio`
- 会话/沙箱工作目录：`deploy/data/assistant-workspace`（安装时 `chown 65534:65534`）
- 日志：`deploy/logs/backend`（logback 按天压缩，保留 60 天）、`deploy/logs/nginx`（logrotate 14 天）、`deploy/logs/backup.log` / `cleanup.log`（logrotate 8 周）
- 容器 stdout：compose 每个服务 `json-file` 50m×3（Docker daemon 也配置了同口径）
- 备份：`deploy/backups/smartdock-YYYYmmdd-HHMMSS.dump`（默认保留 7 天）
- 升级备份：`deploy/update/bak/<时间>/`（db.dump + 旧 jar/dist/状态，保留由 cleanup.sh 控制）

## 配置要点（`.env`）

- `.env` 只在服务器生成，权限 600，已 gitignore；`.env.example` 不放任何真实密钥或默认口令；
- `SMARTDOCK_PUBLIC_URL` 是浏览器访问基址（不带 `/oss`）；`sys_oss_config.domain` 自动写为 `${SMARTDOCK_PUBLIC_URL}/oss`，由 nginx `/oss/` 只读代理到 MinIO（不把 9000 裸露公网）；
- `SMARTDOCK_JWT_SECRET` 由 `backend/application.yml` 的 `${SMARTDOCK_JWT_SECRET:...}` 注入，正式环境必填随机值（`openssl rand -hex 32`）；
- `SMARTDOCK_AI_CONFIG_KEY` / `SMARTDOCK_MCP_HEADERS_KEY`：16/24/32 位可见 ASCII，两把必须不同；`openssl rand -hex 16` 得到 32 位；
- `SMARTDOCK_BOOTSTRAP_TOKEN`：≥16 位随机值，`/bootstrap` 建首个 owner 用；建完后清空并重启 backend；
- 沙箱：`SMARTDOCK_RUNTIME_SANDBOX_API_KEY` 留空则禁用；启用时与 `opensandbox/config.toml` 的 `api_key` 必须一致，`SMARTDOCK_RUNTIME_SANDBOX_IMAGE` 必须是 `sha256:<64位>`（install.sh 构建工具镜像后自动写入）；
- 文档转换默认关（`SMARTDOCK_CONVERSION_ENABLED=false`）；即使不开，`SMARTDOCK_CONVERTER_TOKEN` 也要有随机值（compose 解析要求）。

## 运维

```bash
cd /opt/smartdock/deploy
bash scripts/verify.sh                 # 统一验收（建议每次升级/回滚/改配置后都跑）
bash scripts/backup.sh                 # 立即备份一次（也由 cron 每天 03:00 执行）
bash scripts/cleanup.sh                # dry-run 预览清理项
bash scripts/cleanup.sh --apply        # 实际清理（备份/日志/升级临时目录；加 --docker 清悬空镜像与旧 build cache）
bash scripts/remove.sh --stop          # 停并删容器/网络（保留数据与 .env）
bash scripts/remove.sh --purge --yes   # 删除容器卷 + data/logs/backups/update/state + .env + cron/logrotate（不可恢复）
```

## 升级与回滚

在 `deploy/` 下操作。**旧服务器首次使用此修复前**，先从已验真的新包同步 `scripts/upgrade.sh`、`scripts/install.sh`、`scripts/lib.sh` 和 `scripts/migration_state.py`，确认 `python3` 和 `flock` 可用。保留原应用、根目录版本文件、`state/`、配置和数据。旧升级脚本不会更新自己。

启用了文档转换时，先更新工人到 1.1，再运行升级脚本。从新包同步 `deploy/converter/`，在 `deploy/` 下用 `docker compose --profile conversion up -d --no-deps --build --scale converter=2 converter` 重建工人，数量按当前部署调整。旧工人只能交回已经领取的任务。

```bash
bash scripts/upgrade.sh 'update/smartdock-<tag>.tar.gz'  # 也可传解压目录，省略参数时取最新包
# 仅确定要回滚时单独执行，时间标签也可填 latest
# bash scripts/upgrade.sh --rollback '<时间标签>'
```

1. 先核对根目录 `manifest.json`、`state/installed-manifest.json` 和磁盘上 jar、前端入口的版本，再核实已执行清单。缺证据时在解包、备份、停服和改库前退出。
2. 校验新包 `MANIFEST.md5`，从新包 `migrations.txt` 中扣掉已执行的脚本。把差集 `new-migrations.txt`、`db.dump`、旧 jar、dist、SQL 目录和整组版本与迁移记录保存到 `update/bak/<时间>/`。日常 `backup.sh` 只备份数据库，不能单独用作升级快照。
3. 停后端，单事务执行新增 SQL。成功后替换应用和记录，重建启动并验收。执行失败时保留快照，按终端提示检查旧服务。
4. 回滚先检查指定快照。`restore-db.sh --yes --recreate` 会删库重建，**备份后的新增数据会丢失**。还原成功后才换回快照中的应用、两份版本文件、包清单、校验文件和执行记录，再重建并验收。发生中断且 `state/upgrade-pending` 仍在时，禁止重试升级。核对备份后重试指定快照的回滚，不要直接删标记。

### 旧版清单缺失时

- `state/applied-migrations.txt` 每行一个已成功执行的 SQL 文件名。`state/migration-receipt.json` 保存这台机器的执行记录，绑定当时 `manifest.json` 原始字节的 SHA-256。清单丢失时，脚本只从同版执行记录重建。版本文件里的 `migrations`、包内 `migrations.txt` 和目录里的 SQL 只能说明随包提供了什么。重跑 `install.sh` 不会替已有数据库补写历史。
- 先找同一部署、同一数据库、同一版本的成功执行记录或可信备份，核对 `tag`、`commit`、jar 和前端入口。当前安装的两份版本文件必须齐全且逐字节一致。缺件先从可信备份原样恢复。升级和回滚都必须有同版 `state/migration-receipt.json` 执行凭据：旧 `install.sh` 只按迁移目录生成 `applied-migrations.txt`，所以清单存在且与包内文件一致也不能证明脚本执行过；缺凭据时脚本会在解包、备份、停服和改库前停止（这是相对旧版的兼容性变化）。
- 旧安装补凭据：从同版本成功安装/升级记录（终端日志、发布记录、备份说明等）逐条确认实际执行过哪些 `backend/script/sql/migration/*.sql`；确认文件未被改动后，在 `deploy/` 下运行 `sha256sum ../manifest.json` 取得旧版本摘要，按下面格式人工整理 `state/migration-receipt.json`。只填确认执行过的脚本；确证从未执行过才填 `[]`。旧回滚脚本曾在缺清单时写出空文件，若随包有迁移，单独的空文件不足为证。无法确认执行范围、记录相互矛盾或找不到可信来源时停止，不要用目录或包清单猜历史。

```json
{"manifestSha256":"<旧版本 manifest.json 的 64 位 SHA-256>","appliedMigrations":["a.sql","b.sql"]}
```

- 旧格式升级快照未保存 `installed-manifest.json` 时，核对 `meta.env` 的旧版本和快照产物后，可用 `old/manifest.json` 恢复两份。快照同样必须有备份当时的执行凭据：复制快照到独立目录，仅在副本 `old/` 下按**备份当时**的执行记录补齐 `migration-receipt.json`，摘要取自副本 `old/manifest.json`；没有凭据时回滚会在还原数据库和换文件前停止。若清单也缺，凭据会重建清单。用 `--rollback <快照副本的绝对路径>` 指定副本。不要拿当前运行版本的文件补旧快照。新版快照缺任一记录文件时须从同一份完整备份恢复。

文件级回归可在 `deploy/` 下运行 `TMPDIR='<独立临时目录>' python3 -I -X utf8 scripts/tests/test_upgrade.py`。测试复制脚本，模拟外部服务，只处理临时目录里的假数据。真实数据库还原能力需要另行演练。

> 部署脚本/编排配置的升级：当前 `upgrade.sh` 只换应用产物（jar/dist/SQL/迁移目录/manifest）；若新包修改了 `deploy/` 配方（compose/nginx/scripts），请把新包按首装方式同步 `deploy/`（保留现有 `.env`、`data/`、`logs/`、`backups/`、`opensandbox/config.toml`、`state/`）后再 `compose up -d --build`。

## 从旧库迁移数据

```bash
PGPASSWORD=<旧库密码> ./scripts/export-remote-db.sh <旧库IP> <端口> smartdock_shots postgres
# 服务器上：先起空库，再恢复
./scripts/restore-db.sh backups/smartdock_shots-<时间>.dump --yes
```

> 没有全量备份时，AI 模型配置里的 api_key、MCP 请求头令牌（库里是密文）需到页面重新填写。
> MinIO 附件在 `data/minio`，`backup.sh` 默认只备份数据库；需要时请把 `data/minio` 纳入云盘快照或另行打包。

## 交付包内容与校验

`package.ps1` / `package.sh` 产出 `deploy/release/smartdock-<Tag>.tar.gz`（+ `.md5`），包根含：

- `deploy/`（已剔除 `.env`、`local-sandbox.env`、`opensandbox/config.toml` 与运行数据/日志/备份；文本统一 LF）
- `backend/ruoyi-admin/target/ruoyi-admin.jar`、`backend/script/sql/`、`frontend/dist/`
- `manifest.json`：`tag` / `commit` / `branch` / `dirty` / `builtAt` / jar md5 / frontend index md5 / 迁移清单
- `migrations.txt`、`MANIFEST.md5`（`md5sum -c --quiet MANIFEST.md5`）

> 当前工作区有未提交的部署改动时 `dirty=true` 会如实记录；正式发布应先提交对应 commit 再打包。

## 排错

| 现象 | 原因 / 处理 |
|------|-------------|
| backend 反复重启，日志报加密钥匙 | `.env` 里两把必填加密钥匙为空/相同/长度不是 16·24·32；知识库第三把钥匙若填写，也须与前两把不同且长度合规 |
| 首装报 PostgreSQL 初始化超时（08 迁移未确认完成） | 看 `docker compose logs postgres`；若 08 中途报错且数据目录是本次新建的空库，`docker compose down` 后清掉 `data/postgres` 再跑 `install.sh`。脚本未写执行凭据，不要手工补 |
| 页面能开、接口 502 | backend 未就绪或崩了：`docker compose logs -f backend`；跑 `bash scripts/verify.sh` 定位 |
| 登录验证码不显示 | 反向代理把 `/prod-api/code` 拦了；本 nginx 已放行，检查外层代理 |
| 中文乱码 | 时区已固定 `Asia/Shanghai` + `-Duser.timezone=GMT+8`；数据库用 `--encoding=UTF8` 初始化 |
| 附件打不开 | 检查 `sys_oss_config.endpoint` 不带 `http://`、`domain=${SMARTDOCK_PUBLIC_URL}/oss`、MinIO 桶策略与 nginx `/oss/` |
| OpenSandbox 体检失败 | 看 `config.toml` 的 api_key 是否与 `.env` 一致、allowed_host_paths 是否含工作目录、工具镜像 digest 是否为 `sha256:...`、8080 是否只绑 172.17.0.1 |
| 磁盘被备份占满 | 调小 `BACKUP_KEEP_DAYS` 或运行 `bash scripts/cleanup.sh --apply --backups --logs`；查看 `df -h` |
