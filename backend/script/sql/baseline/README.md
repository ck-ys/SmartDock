# SmartDock 数据库基线

从零安装一个可运行的 SmartDock，需要 **PostgreSQL 17**（基线自 PG 17 导出；另需 `pg_trgm` 扩展，由 `deploy/sql/initdb/00_extensions.sql` 创建）。

> Windows 下用 psql 执行 SQL 前，先 `set PGCLIENTENCODING=UTF8`（或 Git Bash `export`），
> 否则 psql 按 GBK 代码页读 UTF-8 文件会在中文字符上随机报编码错。

## 安装（空库一次装好）

全新安装请优先按仓库根 [README](../../../../README.md) 的「快速开始」操作：执行 `deploy/sql/initdb/` 下的 `00` 扩展、`01..04`、`06/07` 和 `08_migrations.sql`（默认跳过 05 演示数据）。本目录的 `01..07` 是权威基线原文，与 `deploy/sql/initdb/` 同名文件保持一致。

如果手工按本目录安装，顺序如下：

```bash
# 先创建 pg_trgm 扩展（可直接用 deploy/sql/initdb/00_extensions.sql）
psql -d smartdock -f ../../../../deploy/sql/initdb/00_extensions.sql
psql -d smartdock -f 01_schema.sql      # 业务表 + agentscope 独立 schema
psql -d smartdock -f 02_reference.sql   # 框架与领域参考数据（菜单/字典/模型目录/画像维度/风控规则…）
psql -d smartdock -f 03_identity.sql    # 合成身份块（租户/部门/用户/角色/OSS/钱包）
psql -d smartdock -f 04_role_menu.sql   # 角色菜单绑定
psql -d smartdock -f 06_profile_protocol.sql     # 画像接入协议与内置事件 Schema（可重复执行）
psql -d smartdock -f 07_analytics.sql            # 分析中心：会话/日汇总/漏斗（可重复执行）
# 05_demo_data.optional.sql 只在需要演示数据时执行：四个演示账号 + 一条演示任务；生产跳过
psql -v ON_ERROR_STOP=1 -d smartdock -f ../../../../deploy/sql/initdb/08_migrations.sql
```

说明：

- 批 9（2026-11-21）起 `01..07` 已是全量结构（分析中心 / 画像 / 自动化 / 记忆等全部表都在），表集合与 `deploy/sql/verify-schema.sql` 的清单一致。
- `08_migrations.sql` 是 `backend/script/sql/migration/*.sql` 按文件名顺序的合并版；在全新基线上当前预期全部可重复执行（多数为 no-op，菜单改名/图标与更新日志等迁移会幂等写入少量数据），仍需按序执行，保证以后新增的增量迁移不会漏。
- 装完执行自检（在仓库根目录）：

```bash
psql -U postgres -d smartdock -f deploy/sql/verify-schema.sql
```

输出 0 行 = 清单上的表全部齐全（表数以那份清单为准，文档不写死）。实际表数可能比清单多：迁移里自建的备份表不在清单上。

## 已有库升级

**已有数据的库不要重新执行基线**。请在备份后，按**文件名日期顺序**执行 `../migration/` 下上次升级之后新增的增量脚本（脚本幂等，按顺序重放也安全）：

```bash
# 示例：从未执行过任何增量的老库，按文件名顺序执行 migration/ 下全部脚本
for f in ../migration/*.sql; do
  psql -v ON_ERROR_STOP=1 -d smartdock -f "$f" || break
done
```

旧名存量库（表名仍带 `dcs_` 前缀）升级不要重放合并版，走 `2026-11-21_b9_strip_dcs_prefix.sql`，详见 [initdb 说明](../../../../deploy/sql/initdb/README.md)。

升级脚本绝大多数只新增列/表/索引/权限；需要留意的数据清理例外：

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
用首启口令 `smartdock.bootstrap.token` / `SMARTDOCK_BOOTSTRAP_TOKEN`（长度 ≥ 16）创建第一个负责人；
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
  企业后台「平台运营 → 高级设置 → AI 模型与钥匙」录入自己的 API Key；联网搜索 Key 走 `sys_config` 同样装后配置；
  倍率/成本价与套餐在「平台运营 → 定价中心」维护（旧「积分套餐」页改名「套餐与加油包」作为客户购买页）。
- 应用启动对库的额外要求：`agentscope` schema（01 内已建）。
- 文件分工：本目录 `01..07` + `05_demo_data.optional.sql` 是权威原文；`deploy/sql/initdb/` 是首启部署包（多一个 `00_extensions.sql` 和迁移合并版 `08_migrations.sql`）。两边的 `01..07` 由 `DeploySqlSyncTest` 保持一致。
