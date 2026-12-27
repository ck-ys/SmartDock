#!/usr/bin/env bash
# SmartDock 停服 / 卸载 / 删除场景（默认只显示用法，不执行任何删除）
#
# 用法：
#   bash scripts/remove.sh --stop [--remove-images]     # 停并删项目容器/网络；保留 data/logs/backups/.env/镜像
#   bash scripts/remove.sh --purge --yes [--delete-images]
#                                                       # 额外删除容器卷、data/logs/backups/update/state、
#                                                       # .env、opensandbox/config.toml、cron/logrotate 配置；
#                                                       # 不删代码/交付包本身（要彻底删目录请手工 rm -rf 安装目录）
#   bash scripts/remove.sh --dry-run --stop|--purge     # 只打印将执行的动作
#
# 说明：--purge 会永久删除数据库与附件数据，必须显式带 --yes；不带 --yes 拒绝执行。
set -euo pipefail

# shellcheck source=./lib.sh
source "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lib.sh"
cd "$DEPLOY_DIR"

MODE=""
APPLY=1
YES=0
REMOVE_IMAGES=0
DELETE_IMAGES=0
while [ $# -gt 0 ]; do
  case "$1" in
    --stop) MODE="stop"; shift ;;
    --purge) MODE="purge"; shift ;;
    --yes) YES=1; shift ;;
    --dry-run) APPLY=0; shift ;;
    --remove-images) REMOVE_IMAGES=1; shift ;;
    --delete-images) DELETE_IMAGES=1; shift ;;
    -h|--help) sed -n '2,16p' "$0"; exit 0 ;;
    *) die "未知参数：$1（--help 看用法）" ;;
  esac
done

[ -n "$MODE" ] || { sed -n '2,16p' "$0"; exit 2; }
if [ "$MODE" = "purge" ] && [ "$YES" != "1" ]; then
  die "--purge 会永久删除数据库与附件数据；确认后请加 --yes 重跑"
fi
if [ -f "$ENV_FILE" ]; then load_env; else HTTP_PORT=80; fi

run() {
  if [ "$APPLY" = "1" ]; then
    log "$*"
    "$@"
  else
    echo "  [dry-run] $*"
  fi
}

if [ "$MODE" = "stop" ] || [ "$MODE" = "purge" ]; then
  if command -v docker >/dev/null 2>&1; then
    if [ "$MODE" = "purge" ]; then
      run compose --profile tools down --remove-orphans -v $([ "$DELETE_IMAGES" = "1" ] && echo "--rmi local")
    else
      run compose --profile tools down --remove-orphans $([ "$REMOVE_IMAGES" = "1" ] && echo "--rmi local")
    fi
  else
    warn "未安装 docker，跳过 compose down"
  fi
fi

if [ "$MODE" = "purge" ]; then
  # 清理定时任务与日志轮转（这些是本项目安装的）
  for f in /etc/cron.d/smartdock-backup /etc/cron.d/smartdock-cleanup /etc/logrotate.d/smartdock; do
    if [ -f "$f" ]; then
      if [ "$APPLY" = "1" ]; then log "删除 $f"; rm -f -- "$f"; else echo "  [dry-run] 删除 $f"; fi
    fi
  done
  # 只删本部署目录内的运行数据；逐项 rm 不递归删根目录
  for rel in data logs backups update state opensandbox/config.toml opensandbox/config.local.toml local-sandbox.env .env; do
    target="$DEPLOY_DIR/$rel"
    if [ -e "$target" ]; then
      if [ "$APPLY" = "1" ]; then
        log "删除 $target"
        rm -rf -- "$target"
      else
        echo "  [dry-run] 删除 $target"
      fi
    fi
  done
  echo "✓ 卸载/清理完成（代码目录 $ROOT_DIR 未删除；如需彻底移除请手工：rm -rf $ROOT_DIR）"
else
  echo "✓ 已停止并移除容器/网络（数据目录与 .env 保留；重新启动：bash scripts/install.sh）"
fi
