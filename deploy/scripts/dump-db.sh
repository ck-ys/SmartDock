#!/usr/bin/env bash
# 备份「正在运行的 compose 库」（日常运维用；跨机迁移用 export-remote-db.sh）
# 用法：./scripts/dump-db.sh [outfile]
set -euo pipefail

# shellcheck source=./lib.sh
source "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lib.sh"
cd "$DEPLOY_DIR"

OUT="${1:-backups/smartdock-$(date +%Y%m%d-%H%M).dump}"
case "$OUT" in /*) ;; *) OUT="$DEPLOY_DIR/$OUT" ;; esac
mkdir -p "$(dirname "$OUT")"
TMP="${OUT}.part.$$"
trap 'rm -f "$TMP"' EXIT

require_cmd docker
docker exec smartdock-postgres pg_dump -U postgres -d smartdock \
  --no-owner --no-privileges -Fc > "$TMP"
[ -s "$TMP" ] || die "pg_dump 产出为空：$TMP"
docker exec -i smartdock-postgres pg_restore -l < "$TMP" >/dev/null || die "备份文件无法被 pg_restore 读取：$TMP"
mv -f "$TMP" "$OUT"
trap - EXIT

echo "✓ 备份完成：$(du -h "$OUT" | cut -f1)  $OUT"
