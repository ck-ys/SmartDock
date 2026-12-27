#!/usr/bin/env bash
# 恢复一份 custom 格式备份到 compose 里的 postgres（默认先停 backend，恢复完再拉起）
# 用法：
#   ./scripts/restore-db.sh backups/xxx.dump [--yes] [--recreate] [--no-start]
#   --yes       跳过 10 秒等待（自动化/upgrade 回滚用）
#   --recreate  先 DROP DATABASE smartdock 再 CREATE（精确回到备份时状态，会删除备份之后新建的表）
#   --no-start  恢复完不自动 start backend（由调用方重建镜像后再启动）
# 注意：会覆盖目标库现有对象；--recreate 是删除整个数据库再建，请确认备份文件可用。
set -euo pipefail

# shellcheck source=./lib.sh
source "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lib.sh"
cd "$DEPLOY_DIR"
if [ -f "$ENV_FILE" ]; then load_env; else HTTP_PORT=80; fi

FILE=""
ASSUME_YES=0
RECREATE=0
NO_START=0
while [ $# -gt 0 ]; do
  case "$1" in
    --yes) ASSUME_YES=1; shift ;;
    --recreate) RECREATE=1; shift ;;
    --no-start) NO_START=1; shift ;;
    -h|--help) sed -n '2,10p' "$0"; exit 0 ;;
    *) FILE="$1"; shift ;;
  esac
done

[ -n "$FILE" ] || die "用法：restore-db.sh <dump 文件> [--yes] [--recreate] [--no-start]"
[ -f "$FILE" ] || die "文件不存在：$FILE"
FILE_ABS="$(cd "$(dirname "$FILE")" && pwd)/$(basename "$FILE")"
require_docker

if [ "$ASSUME_YES" = "0" ]; then
  echo "⚠ 即将把 $FILE 恢复到 smartdock 库（$([ "$RECREATE" = "1" ] && echo 'DROP DATABASE 后重建，数据会被完全替换' || echo '--clean --if-exists 覆盖同名对象')）。10 秒后开始，Ctrl+C 取消"
  sleep 10
fi

# 先校验备份可读，避免停完服务才发现文件坏了
docker exec -i smartdock-postgres pg_restore -l < "$FILE_ABS" >/dev/null || die "备份文件无法被 pg_restore 读取：$FILE_ABS"

log "停止 backend…"
compose stop backend >/dev/null 2>&1 || true

if [ "$RECREATE" = "1" ]; then
  log "重建数据库 smartdock（DROP DATABASE + CREATE DATABASE）…"
  docker exec smartdock-postgres psql -U postgres -d postgres -v ON_ERROR_STOP=1 \
    -c "SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname='smartdock' AND pid <> pg_backend_pid();" >/dev/null
  docker exec smartdock-postgres psql -U postgres -d postgres -v ON_ERROR_STOP=1 \
    -c "DROP DATABASE IF EXISTS smartdock WITH (FORCE);" >/dev/null
  docker exec smartdock-postgres createdb -U postgres -E UTF8 smartdock
  docker exec -i smartdock-postgres pg_restore -U postgres -d smartdock \
    --no-owner --no-privileges --exit-on-error < "$FILE_ABS"
else
  log "pg_restore --clean --if-exists…"
  docker exec -i smartdock-postgres pg_restore -U postgres -d smartdock \
    --no-owner --no-privileges --clean --if-exists --exit-on-error < "$FILE_ABS"
fi

if [ "$NO_START" = "1" ]; then
  log "数据库已恢复；按 --no-start 未启动 backend"
else
  log "启动 backend…"
  compose start backend >/dev/null
  echo "✓ 恢复完成，backend 已拉起（请跑 bash scripts/verify.sh 复核）"
fi
