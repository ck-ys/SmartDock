#!/usr/bin/env bash
# 建表自检：sql/verify-schema.sql 清单上的表（148 张，public 140 + agentscope 8；实际会多 1 张迁移自建的备份表）都建出来了没有
# 用法：./scripts/verify-schema.sh           # 跑 compose 里的 postgres（云交付栈）
#      COMPOSE_FILE=docker-compose.dev.yml ./scripts/verify-schema.sh   # 本机开发依赖容器（Q7-1）
#      ./scripts/verify-schema.sh <dump容器外的连接>   # 暂不支持，跨机请手动 psql -f ../sql/verify-schema.sql
set -euo pipefail
cd "$(dirname "$0")/.."
COMPOSE_FILE="${COMPOSE_FILE:-docker-compose.yml}"

echo "→ 期望表与项目工作区关键列是否齐全（输出 0 行 = 齐全）"
docker compose -f "$COMPOSE_FILE" exec -T postgres psql -U postgres -d smartdock -v ON_ERROR_STOP=1 \
  -f - < sql/verify-schema.sql

echo
echo "→ 实际表数（public + agentscope）"
docker compose -f "$COMPOSE_FILE" exec -T postgres psql -U postgres -d smartdock -tA -c \
  "select table_schema||' '||count(*) from information_schema.tables
    where table_schema in ('public','agentscope') and table_type='BASE TABLE'
    group by table_schema order by table_schema"

echo
echo "→ 关键种子数据是否在（应为 1 行/有数）"
docker compose -f "$COMPOSE_FILE" exec -T postgres psql -U postgres -d smartdock -c \
  "select (select count(*) from sys_user) as users,
          (select count(*) from sys_menu) as menus,
          (select count(*) from sys_role) as roles,
          (select count(*) from profile_score_dimension) as dimensions"
