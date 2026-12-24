# SmartDock 部署包

本仓部署包的结构：**五容器 compose + 一套构建/迁移脚本 + 一份安装说明**（文档转换工人 `converter` 是可选 profile，默认不起）。
差异说明：本项目用 **PostgreSQL 17**；前端网关不含 monitor / warm-flow 两段（本仓没有这两个服务）。

## 目录

```
deploy/
├── docker-compose.yml          # postgres / redis / minio / backend / frontend
├── .env.example                # 复制成 .env 后填
├── sql/
│   ├── initdb/                 # 首启自动执行：00 扩展 + 01..04 基线 + 06/07 + 08 迁移合并版（05 演示数据不自动执行）
│   └── verify-schema.sql       # 建表自检（输出 0 行 = 清单上的 154 张表齐全）
├── scripts/
│   ├── package.sh              # 打交付包（jar + dist + 配方 → release/*.tar.gz）
│   ├── deploy.sh               # 一键起（首次自动建库）
│   ├── verify-schema.sh        # 建表 + 种子自检
│   ├── dump-db.sh              # 备份运行中的库
│   ├── export-remote-db.sh     # 从任意可达 PG 导出（跨机迁移用）
│   ├── dump-data.js            # 无 pg_dump 时的数据导出（只导数据）
│   └── restore-db.sh           # 恢复备份
├── backend/Dockerfile          # JDK21 + GMT+8 + exec 顶 PID1 + docker 客户端（构建参数可跳过，见 docs/deploy.md 第 2 节）
├── frontend/{Dockerfile,nginx.conf}
└── data/ logs/ backups/        # 运行时生成，已 gitignore
```

## 快速开始（云服务器）

```bash
# 0) 服务器装 docker + compose 插件（已有可跳过）
curl -fsSL https://get.docker.com | sh

# 1) 上传并解包交付包（本机先 ./scripts/package.sh 打出 tar.gz）
tar -xzf smartdock-<日期>.tar.gz && cd smartdock-<日期>/deploy

# 2) 配置
cp .env.example .env
vi .env          # 改 POSTGRES_PASSWORD / REDIS_PASSWORD / MINIO_PASSWORD / SMARTDOCK_* 钥匙（3 把：AI / MCP / 知识库，第三把配知识库时必填）/ SMARTDOCK_CONVERTER_TOKEN
                 # 全新库另填 SMARTDOCK_BOOTSTRAP_TOKEN（openssl rand -hex 16）：首启建 owner 用
                 # SMARTDOCK_CONVERTER_TOKEN 即使不开文档转换也要填（compose 解析时校验）

# 3) 起服务
./scripts/deploy.sh

# 4) 建第一个负责人：浏览器打开 http://<服务器IP>/bootstrap，
#    用 .env 里的 SMARTDOCK_BOOTSTRAP_TOKEN + 自定的账号密码创建 owner（首登强制改密）
```

> 生产基线**不预置任何演示账号**（没有 admin/admin123）。老库升级（已有账号）不需要第 4 步，
> 也不需要填首启口令。要演示数据时，首启后手工执行：
> `docker compose exec -T postgres psql -U postgres -d smartdock -f /opt/smartdock/demo/05_demo_data.optional.sql`

三条路的差别：

| 目标 | 初始化 SQL | 第一个账号 |
|---|---|---|
| 生产首装（全新库） | 默认的 00–04、06/07、08；05 不执行 | `/bootstrap` + `SMARTDOCK_BOOTSTRAP_TOKEN` 建 owner，首登强制改密 |
| 演示 / 试用库 | 同上，起栈后手工执行 05（命令见上） | `admin / admin123`（05 里的演示账号） |
| 老库升级（已有账号） | 不重建；按 `backend/script/sql/migration/` 文件名序增量执行 | 原账号直接登录，不走 `/bootstrap` |

首次启动 postgres 会自动执行挂进 initdb 的 SQL（按文件名序）：

| 文件 | 内容 |
|------|------|
| `00_extensions.sql` | `pg_trgm` |
| `01..04` | 业务表 + agentscope schema、菜单/字典/模型目录、租户/部门/用户、角色菜单 |
| `05_demo_data.optional.sql` | **默认不执行**：4 个演示账号 + 一条开箱演示任务；要演示时手工 `psql -f`（命令见上） |
| `06/07` | 画像接入协议、分析中心 |
| `08_migrations.sql` | **`backend/script/sql/migration/` 全部脚本按文件名序合并**（每份前面一行分隔线） |

> 基线已是全量结构，`08` 在全新库上预期全部无事可做；留着它是为了增量留档和重放核对。
> **✅ 已活体验证（2026-12-06，官方 PostgreSQL 17 镜像全新库）**：`00..08` 按序执行全部成功；
> **2026-12-14 平台转向起 05 不再自动执行**，默认首装为「00–04 + 06/07 + 08」，已按该口径在
> 全新 PostgreSQL 17 库预演全 PASS（00..08 按序执行、迁移重放幂等）；
> `verify-schema.sql` 清单 145 张（public 137 + agentscope 8）；实际会多 1 张迁移自建的备份表。
> 起来以后执行 `./scripts/verify-schema.sh` 复核即可。
>
> 这个目录和 `backend/script/sql/` 对不对得上，由后端测试 `DeploySqlSyncTest` 钉着——它红了说明部署包
> 落后于权威 SQL，按 `sql/initdb/README.md` 的口径重新生成，别手改。

### 没有旧库备份时，表怎么来（重建路）

**结构全部来自仓库历史**：`01..07` 基线 + `08` 迁移原文，不依赖线上库；`08` 里的每条
都是当年对线上库执行过的原文，`BEGIN/COMMIT` 配平、无 psql 元命令、`CREATE/DROP` 均带
`IF NOT EXISTS`，可整份 `psql -f`。
**数据**只有两类能回来：仓库种子（`05` + `backend/script/demo/seed-*.js`）与用户自己重录；
业务数据（历史会话/事件/画像快照）没有备份就不可恢复。

## 从旧库迁移数据（两种路）

### A. 旧库还在跑 → 直接导全量备份（推荐）

任意一台能同时访问旧库和装有 docker 的机器上：

```bash
PGPASSWORD=<旧库密码> ./scripts/export-remote-db.sh <旧库IP> <端口> smartdock_shots postgres
# → backups/smartdock_shots-<时间>.dump

# 服务器上：先起空库，再恢复（会覆盖同名对象）
./scripts/deploy.sh
./scripts/restore-db.sh backups/smartdock_shots-<时间>.dump
```

### B. 旧库已经不在 → 用仓库基线 + 演示种子重建

```bash
# 基线（deploy.sh 已自动执行）
# 演示数据（内部协作故事，uid 前缀 demo-io-）：
node backend/script/demo/seed-internal-ops-demo.js --days 30
# 然后在「数据分析 → 重建汇总」点一次，口径回到演示基线
```

> 没有全量备份时，**AI 模型配置里的 api_key 无法恢复**（库里存的是密文，且用旧的两把钥匙加密）。
> 到「AI 模型与钥匙 → 钥匙管理」重新填一次即可；同理 MCP 请求头令牌要重填。

## 备份与恢复（日常）

```bash
./scripts/dump-db.sh                       # → backups/smartdock-<时间>.dump
./scripts/restore-db.sh backups/xxx.dump   # 停 backend → pg_restore --clean → 拉起
```

建议加一条 crontab：`0 3 * * * cd /opt/smartdock/deploy && ./scripts/dump-db.sh`。

## 升级

```bash
# 新版本交付包解到别处后：
docker compose stop backend
cp <新包>/backend/ruoyi-admin/target/ruoyi-admin.jar ../backend/ruoyi-admin/target/
cp -r <新包>/frontend/dist/* ../frontend/dist/
docker compose up -d --build backend frontend
```
数据库增量脚本在 `backend/script/sql/migration/`，按文件名日期序在库上执行（全部幂等）。

> 老库升级（已有账号）**不走 `/bootstrap`**，也不用填 `SMARTDOCK_BOOTSTRAP_TOKEN`：模块开关与部署形态
> 由迁移按现有授权与账号回填（owner 取第一个启用超管，没有则取最小 user_id），升级后到「业务模块 / 部署形态」页复核一次。
> `05_demo_data.optional.sql` 仍默认不执行，要演示时按上面的 `psql -f` 命令手工加载。

## 排错

| 现象 | 原因 / 处理 |
|------|-------------|
| backend 反复重启，日志报加密钥匙 | `.env` 里两把必填加密钥匙为空/相同/长度不是 16·24·32；知识库第三把钥匙若填写，也须与前两把不同且长度合规 |
| 页面能开、接口 502 | backend 未就绪或崩了：`docker compose logs -f backend` |
| 登录验证码不显示 | 反向代理把 `/prod-api/code` 拦了；本 nginx 已放行，检查外层代理 |
| 中文乱码 | 时区已固定 `Asia/Shanghai` + `-Duser.timezone=GMT+8`；数据库用 `--encoding=UTF8` 初始化 |
| 附件打不开 | MinIO 的 `sys_oss_config.endpoint` 不能带 `http://` 前缀（框架会再拼一次） |
