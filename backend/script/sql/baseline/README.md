# SmartDock 数据库基线

从零安装一个可运行的 SmartDock，只需 PostgreSQL 14+（基线自 PG17 导出；需要 `pg_trgm` 扩展，通常随发行版自带）。

> Windows 下用 psql 执行本目录 SQL 前，先 `set PGCLIENTENCODING=UTF8`（或 Git Bash `export`），
> 否则 psql 按 GBK 代码页读 UTF-8 文件会在中文字符上随机报编码错。

## 安装（空库一次装好）

```bash
createdb smartdock
psql -d smartdock -f 01_schema.sql      # 业务表 + agentscope 独立 schema
psql -d smartdock -f 02_reference.sql   # 框架与领域参考数据（菜单/字典/模型目录/画像维度/风控规则…）
psql -d smartdock -f 03_identity.sql    # 合成身份块（租户/部门/用户/角色/OSS/钱包）
psql -d smartdock -f 04_role_menu.sql   # 角色菜单绑定
psql -d smartdock -f 05_demo_data.optional.sql   # （可选）四个演示账号 + 一条开箱演示任务；生产跳过
psql -d smartdock -f 06_profile_protocol.sql     # 画像接入协议与内置事件 Schema（可重复执行）
psql -d smartdock -f 07_analytics.sql            # 分析中心：会话/日汇总/漏斗（可重复执行）
```

> ⚠ **07 跑完还没完：必须再按文件名序跑一遍 `../migration/`**（2026-11-08 修正）。
> 基线是某次从线上库导出的快照，**不含 batch10 之后新增的 4 张表**——
> `analytics_rebuild_log` / `analytics_replay_task` / `analytics_visitor_first_seen` /
> `profile_event_archive`（代码里有 Mapper，缺表会报「relation does not exist」）。
> 这 4 张只存在 `../migration/2026-10-20_batch10_lifecycle.sql` 里。
> 合并版见 `deploy/sql/initdb/08_migrations.sql`（本目录 01..07 + 全部迁移拼成一份，可直接 `psql -f`）；
> 装完跑 `deploy/sql/verify-schema.sql` 自检：输出 0 行 = 清单上的表全部齐全（张数以那份清单为准，文档不写死）。

## 已有库升级

基线用于空库安装；**空库装完同样要补跑迁移**（原因见上面的 ⚠），否则会缺
batch10 之后新增的表。已经在跑的库请在备份后，按**文件名日期顺序**执行
`../migration/` 目录下的增量脚本——只跑上次升级之后新增的那些即可（脚本幂等，全量重放也安全）：

```bash
# 示例：从未执行过任何增量的老库，按文件名顺序执行 migration/ 下全部脚本
for f in ../migration/*.sql; do
  psql -v ON_ERROR_STOP=1 -d smartdock -f "$f" || break
done
```

升级脚本全部幂等，可重复执行；绝大多数只新增列/表/索引/权限。例外：

- `2026-10-23_drop_external_collect.sql` 会删除外部网站接入的两张表
  （`analytics_site` / `analytics_collect_log`，对应功能已于 2026-10-23 下线，
  执行前请确认不再需要外部接入数据）。
- `2026-10-30_drop_legacy_sys_notice_seed.sql` 会删除框架自带的 2018 年两条演示公告
  （判定条件：id 为 1/2 + 默认租户 + 标题含 `2018-07-01`，不会命中自己建的公告），
  并清掉对应公告已不存在的孤儿已读记录。
- `2026-10-30_assistant_title_fragment_cleanup.sql` 会把 AI 会话标题里的 JSON 残片置 NULL
  （执行前会先把命中行整表备份到 `dcs_assistant_conversation_title_bak_20261030`）。

## 首装账号

生产基线**不预置任何账号**。空库装完打开 `/bootstrap`（首次访问登录页会自动跳过去），
用环境变量 `SMARTDOCK_BOOTSTRAP_TOKEN`（长度 ≥ 16）里的初始化口令创建第一个负责人；
该账号被强制在首次登录时改密。

演示账号（`admin` / `user001~user003`，默认口令 `admin123`）在 `05_demo_data.optional.sql` 里，
默认不加载；演示种子脚本依赖这四个账号。

## 角色集

- `1` 超级管理员（superadmin）
- `5` 成员（member）：待办/消息/看板 + AI 助手族
- `6` 租户管理员（tenant_admin）：成员全部 + 任务管理/审核队列/用户画像
- `7` 文件审核员（file_reviewer）：文件安全审核族

## 说明

- 所有机构、人员、联系方式均为**合成演示数据**；OSS 密钥为占位符。
- AI 供应商接入（`ai_provider_access` / `ai_config`）**不含种子**——装好后在
  「AI 配置」页录入自己的 API Key；联网搜索 Key 走 `sys_config` 同样装后配置。
- 应用启动对库的额外要求：`agentscope` schema（01 内已建）。
- 本基线是**结构快照**，不是最终形态：装完必须再跑 `../migration/`（见开头 ⚠），
  合并好的版本在 `deploy/sql/initdb/`（00 扩展 + 01..07 + 08 迁移）。
