# initdb（首启自动建库）

`docker-entrypoint-initdb.d` 只会在**数据目录为空**时按文件名序执行一次。顺序即前缀：

| 文件 | 来源 | 说明 |
|------|------|------|
| `00_extensions.sql` | 新写 | `pg_trgm` |
| `01_schema.sql` | `backend/script/sql/baseline/` 原文 | 业务表 + `agentscope` schema |
| `02..04` | 同上 | 参考数据 / 身份块 / 角色菜单 |
| `05_demo_data.optional.sql` | 同上 | 可选演示数据：四个演示账号（含默认口令）与一条演示任务；**默认不挂进 initdb**（compose 只把它挂到 `/opt/smartdock/demo/`），要演示时手工 `psql -f` |
| `06/07` | 同上 | 画像协议 / 分析中心 |
| `08_migrations.sql` | `backend/script/sql/migration/*.sql` 按文件名序合并（每份前面一行分隔线） | **必跑** |

## 怎么保持和权威 SQL 一致

这个目录是「抄」出来的：01..07 抄基线、08 是迁移目录的合并。抄完没人核对就会落后——2026-12-06 实测，
当时部署包里的基线比权威 SQL 少 1 张表（`ai_search_service`），08 少 5 份迁移、还有 95 行手写段：
照着本说明部署的人，起来就是一个缺表的库，后端访问那张表才报错。

口径由后端测试 `DeploySqlSyncTest`（`backend/ruoyi-admin/src/test/java/org/dromara/test/deploy/`）
钉着，`local` 组每次都跑。它红了，说明部署包落后于 `backend/script/sql/`：报错里写了哪一份（08 还会指出第一处对不上的行号），
照下面三条重新生成，**不要手改这个目录里别的东西**：

- 01..07 = `backend/script/sql/baseline/` 同名文件原文；
- 08 = 现有的文件头（原样保留）+ `backend/script/sql/migration/*.sql` 按文件名序，每份前面加一行
  `-- ===================== 文件名 =====================`、内容原文；第一条分隔线之后一个字都不多——
  两份迁移之间夹一段手写的、末尾再接一段，测试同样会红；
- `../verify-schema.sql` 的期望清单 = 基线 01 + 07 里建的全部表。

## 为什么 08 必跑

批 9（2026-11-21）起 baseline 01..07 已是**全量新世界结构**（含分析中心 / 画像 /
自动化 / 记忆等全部表），本文件在全新库上预期全部幂等 no-op，仍保留两个作用：
①增量留档——表/列/索引怎么一步步长出来有据可查；②新名库重放核对——按新 baseline 建过的库可整份重放（预期幂等 no-op）；**旧名存量库（表名仍带 dcs_）不要重放本文件**，升级一律走 `2026-11-21_b9_strip_dcs_prefix.sql`。历史迁移里的 `dcs_` 前缀已随批 9 统一改写为新名（原文见
git 历史），保证「新 baseline + 本文件」重放自洽；存量旧库升级不走本文件，走
`2026-11-21_b9_strip_dcs_prefix.sql`。

## 自检

```bash
# 容器已起
../scripts/verify-schema.sh
# 或手动
docker compose exec -T postgres psql -U postgres -d smartdock -f - < ../sql/verify-schema.sql
```

`verify-schema.sql` 输出 0 行 = 清单上的表全部齐全（张数以 `verify-schema.sql` 的清单为准，文档不写死）。
实际表数会比清单多：迁移里自建的备份表不在清单上。

## ✅ 实测记录（2026-12-06，官方 PostgreSQL 17 镜像全新库）

两个用完即删的一次性库（`pgvector/pgvector:pg17`，PostgreSQL 17.11，不挂任何端口），各挂一份建库脚本：

- **修之前（仓库当时的部署包）**：建库成功，但 `ai_search_service` 这张表没有——public 117 张。
- **重新生成之后**：`00..08` 按序执行全部成功；public 118 + agentscope 8；`verify-schema.sql` 输出 0 行。
  这一轮真正补上的只有 `ai_search_service` 这 1 张（117 → 118）。转换 / 运行环境的 4 张表
  （`assistant_conversion_task` / `assistant_conversion_worker` / `assistant_conversion_setting` / `assistant_runtime_setting`）
  修之前就在库里、修完还在——别把这 4 张读成「这次新增的」。另外 08 补齐了当时迁移目录缺失的段（段数 / 语句数以生成的 `08_migrations.sql` 文件为准，不在文档写死）。

缺的那张表和少掉的迁移就是上面「怎么保持和权威 SQL 一致」那一节的来历。

## ✅ 实测记录（2026-11-21 批 9 重生成，本地 PG 全新库）

`00..08` 按序执行**全部成功，零冲突**（当时 08 共 559 条语句；当前语句数以文件为准）。`verify-schema.sql`
输出 0 行缺失：期望 120 张全部建成。表名残留检查：`dcs_` 前缀表仅白名单
`dcs_changelog` + 迁移自建的 `dcs_assistant_conversation_title_bak_*` 备份表；
`sys_menu` 权限串/组件/路由 `dcs:`/`dcs/` 残留 0；`dcs_` 序列 0。

## ✅ 实测记录（2026-11-08，本地 PG 17.10 全新库，历史留档）

`00..08` 按序执行**全部成功，零冲突**。当时基线快照缺 batch10 的 4 张表
（analytics_rebuild_log / analytics_replay_task / analytics_visitor_first_seen /
profile_event_archive），靠 08 补齐——该缺口在批 9 全量基线后已不存在。

## 万一 08 中途报错（理论上已不会）

initdb 遇错会中止，且**不会再跑一次**（数据目录已非空）。处理：

```bash
docker compose down
rm -rf ../data/postgres          # 只清刚初始化的空库，别在已有数据的机器上做
# 打开 08_migrations.sql，把报错的那条语句注释掉（-- 开头）后重试
./scripts/deploy.sh
```

每条迁移原本都是对线上库执行过的原文；报错通常是「基线快照已包含该改动」造成的
重复操作，注释掉那一条即可，不要改动其它语句。

**只改服务器上这一份，别把改动带回仓库**：仓库里的 08 必须和迁移目录逐字一致（行尾差异不算），带着改动回来
`DeploySqlSyncTest` 会红。根治的办法是修好出问题的那份迁移，再按上面「怎么保持和权威 SQL 一致」重新生成。
