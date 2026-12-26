#!/usr/bin/env bash
# Safe 清理脚本（默认 dry-run，只列出将删除的项；加 --apply 才真正删除）
# 清理范围：
#   --logs       logs 目录下超期的 rotated/归档日志（*.gz / *.log.[0-9]* / *.log.old）与 update 临时解包目录
#   --backups    backups/ 超期数据库备份（保留最新一份）+ update/bak 旧快照（保留最新 3 份）
#   --docker     悬空镜像 docker image prune -f + 7 天前的 build cache（不动卷/网络/运行中容器）
#   --all        以上全部（未指定任何分类时等价于 --logs --backups，不含 --docker）
# 用法：bash scripts/cleanup.sh [--apply] [--logs] [--backups] [--docker] [--all]
set -euo pipefail

# shellcheck source=./lib.sh
source "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lib.sh"
cd "$DEPLOY_DIR"

if [ -f "$ENV_FILE" ]; then load_env; else HTTP_PORT=80; fi

APPLY=0
DO_LOGS=0; DO_BACKUPS=0; DO_DOCKER=0
ANY=0
while [ $# -gt 0 ]; do
  case "$1" in
    --apply) APPLY=1; shift ;;
    --logs) DO_LOGS=1; ANY=1; shift ;;
    --backups) DO_BACKUPS=1; ANY=1; shift ;;
    --docker) DO_DOCKER=1; ANY=1; shift ;;
    --all) DO_LOGS=1; DO_BACKUPS=1; DO_DOCKER=1; ANY=1; shift ;;
    -h|--help) sed -n '2,10p' "$0"; exit 0 ;;
    *) die "未知参数：$1（--help 看用法）" ;;
  esac
done
if [ "$ANY" = "0" ]; then DO_LOGS=1; DO_BACKUPS=1; fi

LOG_KEEP_DAYS="${LOG_KEEP_DAYS:-14}"
BACKUP_KEEP_DAYS="${BACKUP_KEEP_DAYS:-7}"
UPGRADE_BAK_KEEP="${UPGRADE_BAK_KEEP:-3}"
UPGRADE_BAK_DAYS="${UPGRADE_BAK_DAYS:-14}"
LOG_KEEP_MIN=$((LOG_KEEP_DAYS * 1440))
BACKUP_KEEP_MIN=$((BACKUP_KEEP_DAYS * 1440))
UPGRADE_BAK_MIN=$((UPGRADE_BAK_DAYS * 1440))
DELETE_COUNT=0

act() {
  # act <描述> <命令...>
  local desc="$1"; shift
  if [ "$APPLY" = "1" ]; then
    if "$@"; then DELETE_COUNT=$((DELETE_COUNT + 1)); echo "  已删除：$desc"; else warn "删除失败：$desc"; fi
  else
    echo "  [dry-run] 将删除：$desc"
  fi
}

echo "SmartDock 清理（模式：$([ "$APPLY" = "1" ] && echo 'APPLY 实际删除' || echo 'dry-run 仅预览')）"

if [ "$DO_LOGS" = "1" ]; then
  echo "== 日志与临时文件（保留期 ${LOG_KEEP_DAYS} 天）=="
  while IFS= read -r -d '' f; do
    act "$f" rm -f -- "$f"
  done < <(find logs update -type f \( -name '*.gz' -o -name '*.log.[0-9]*' -o -name '*.log.old' \) -mmin +"$LOG_KEEP_MIN" -print0 2>/dev/null || true)
  while IFS= read -r -d '' d; do
    act "$d" rm -rf -- "$d"
  done < <(find update -mindepth 1 -maxdepth 1 -type d -name 'extract-*' -mmin +"$LOG_KEEP_MIN" -print0 2>/dev/null || true)
fi

if [ "$DO_BACKUPS" = "1" ]; then
  echo "== 备份与升级快照（数据库保留 ${BACKUP_KEEP_DAYS} 天；升级快照保留最新 ${UPGRADE_BAK_KEEP} 份）=="
  latest_dump="$(find backups -maxdepth 1 -type f -name 'smartdock-*.dump' -printf '%T@ %p\n' 2>/dev/null | sort -nr | head -1 | cut -d' ' -f2- || true)"
  while IFS= read -r -d '' f; do
    [ -n "$latest_dump" ] && [ "$f" = "$latest_dump" ] && continue
    act "$f" rm -f -- "$f"
  done < <(find backups -maxdepth 1 -type f -name 'smartdock-*.dump' -mmin +"$BACKUP_KEEP_MIN" -print0 2>/dev/null || true)

  if [ -d update/bak ]; then
    # 按修改时间从新到旧编号，保留最新 N 份；其余且超过期限的删除
    idx=0
    while IFS= read -r d; do
      [ -n "$d" ] || continue
      idx=$((idx + 1))
      [ "$idx" -le "$UPGRADE_BAK_KEEP" ] && continue
      if [ -n "$(find "$d" -maxdepth 0 -mmin +"$UPGRADE_BAK_MIN" -print 2>/dev/null)" ]; then
        act "$d" rm -rf -- "$d"
      fi
    done < <(find update/bak -mindepth 1 -maxdepth 1 -type d -printf '%T@ %p\n' 2>/dev/null | sort -nr | cut -d' ' -f2- || true)
  fi
fi

if [ "$DO_DOCKER" = "1" ]; then
  echo "== Docker 悬空资源（不碰卷、网络与运行中容器）=="
  if [ "$APPLY" = "1" ]; then
    log "docker image prune -f"
    docker image prune -f >/dev/null || warn "docker image prune 失败"
    log "docker builder prune -f --filter until=168h"
    docker builder prune -f --filter until=168h >/dev/null || warn "docker builder prune 失败"
  else
    echo "  [dry-run] 将执行：docker image prune -f；docker builder prune -f --filter until=168h"
  fi
fi

echo
if [ "$APPLY" = "1" ]; then
  echo "清理完成：删除 $DELETE_COUNT 项"
  df -h "$DEPLOY_DIR" | tail -1 | awk '{print "当前磁盘：" $3 "/" $2 "，可用 " $4}'
else
  echo "以上为预览；确认无误后加 --apply 执行"
fi
