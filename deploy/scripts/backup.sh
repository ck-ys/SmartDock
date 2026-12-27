#!/usr/bin/env bash
# 数据库备份（日常 cron 与升级脚本共用）
# 用法：bash scripts/backup.sh [--keep-days N] [outfile]
# 保留策略：默认删除超过 BACKUP_KEEP_DAYS（默认 7）天的 backups/smartdock-*.dump；失败返回非零。
set -euo pipefail

# shellcheck source=./lib.sh
source "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lib.sh"
cd "$DEPLOY_DIR"
load_env

KEEP_DAYS="${BACKUP_KEEP_DAYS:-7}"
OUT=""
while [ $# -gt 0 ]; do
  case "$1" in
    --keep-days) [ $# -ge 2 ] || die "--keep-days 需要参数"; KEEP_DAYS="$2"; shift 2 ;;
    -h|--help) sed -n '2,6p' "$0"; exit 0 ;;
    *) OUT="$1"; shift ;;
  esac
done

require_docker
mkdir -p backups
exec 9>backups/.backup.lock
flock -n 9 || die "已有备份任务在运行（$DEPLOY_DIR/backups/.backup.lock）"

if [ -z "$OUT" ]; then
  OUT="backups/smartdock-$(date '+%Y%m%d-%H%M%S').dump"
fi
case "$OUT" in /*) ;; *) OUT="$DEPLOY_DIR/$OUT" ;; esac
mkdir -p "$(dirname "$OUT")"

# 先写临时文件，成功后原子改名；避免失败时留下半截 dump 被当成有效备份
TMP="${OUT}.part.$$"
trap 'rm -f "$TMP"' EXIT

docker exec -i smartdock-postgres pg_dump -U postgres -d smartdock \
  --no-owner --no-privileges -Fc > "$TMP"
[ -s "$TMP" ] || die "pg_dump 产出为空：$TMP"
# 校验 custom 格式文件能被 pg_restore 识别（只列表，不改库）
docker exec -i smartdock-postgres pg_restore -l < "$TMP" >/dev/null || die "备份文件校验失败（pg_restore -l）：$TMP"
mv -f "$TMP" "$OUT"
trap - EXIT

# 清理超期备份（只动 backups/smartdock-*.dump，保留刚生成的；不用 -delete 防误删）
if [ "$KEEP_DAYS" -gt 0 ]; then
  KEEP_MIN=$((KEEP_DAYS * 1440))
  while IFS= read -r old; do
    [ -n "$old" ] || continue
    [ "$old" = "$OUT" ] && continue
    rm -f -- "$old"
  done < <(find "$DEPLOY_DIR/backups" -maxdepth 1 -type f -name 'smartdock-*.dump' -mmin +"$KEEP_MIN" 2>/dev/null || true)
fi

SIZE="$(du -h "$OUT" | cut -f1)"
COUNT="$(find "$DEPLOY_DIR/backups" -maxdepth 1 -type f -name 'smartdock-*.dump' 2>/dev/null | wc -l | tr -d ' ')"
log "备份完成：$OUT（$SIZE；当前保留 $COUNT 份，保留期 ${KEEP_DAYS} 天）"
echo "$OUT"
