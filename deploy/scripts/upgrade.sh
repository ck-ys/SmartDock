#!/usr/bin/env bash
# SmartDock 升级与回滚（单机 compose）
#
# 用法：
#   bash scripts/upgrade.sh <新版本包.tar.gz | 已解压的新版本目录>
#   bash scripts/upgrade.sh                      # 默认取 deploy/update/ 下最新的 smartdock-*.tar.gz / 解压目录
#   bash scripts/upgrade.sh --rollback [备份时间标签|latest|快照目录]
#   bash scripts/upgrade.sh [--skip-verify] ...
#
# 升级顺序（Q8-1）：
#   1) 校验交付包 manifest + MANIFEST.md5；
#   2) 备份数据库/旧 jar/旧 dist/旧 state 到 update/bak/<时间>/；
#   3) 计算新迁移 SQL，与其它新增迁移合并到单事务执行（失败事务回滚、旧版本继续运行）；
#   4) 换 jar/dist/迁移目录/manifest；重建并启动 backend/frontend；
#   5) 等健康 + verify.sh；失败保留备份并打印回滚命令。
set -euo pipefail

# shellcheck source=./lib.sh
source "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lib.sh"
cd "$DEPLOY_DIR"

require_docker
require_cmd curl
require_cmd tar
require_cmd md5sum
load_env

ROLLBACK=0
ROLLBACK_TARGET="latest"
SKIP_VERIFY=0
PKG_ARG=""

while [ $# -gt 0 ]; do
  case "$1" in
    --rollback)
      ROLLBACK=1; shift
      if [ $# -gt 0 ] && [ "${1#--}" = "$1" ]; then ROLLBACK_TARGET="$1"; shift; fi ;;
    --skip-verify) SKIP_VERIFY=1; shift ;;
    -h|--help) sed -n '2,20p' "$0"; exit 0 ;;
    --*) die "未知参数：$1" ;;
    *) PKG_ARG="$1"; shift ;;
  esac
done

json_string() {
  local key="$1" file="$2"
  sed -n "s/.*\"${key}\"[[:space:]]*:[[:space:]]*\"\([^\"]*\)\".*/\1/p" "$file" | head -1
}

do_rollback() {
  local target="${1:-latest}" bak=""
  if [ "$target" = "latest" ]; then
    bak="$(find update/bak -mindepth 1 -maxdepth 1 -type d -printf '%T@ %p\n' 2>/dev/null | sort -nr | head -1 | cut -d' ' -f2- || true)"
  else
    case "$target" in
      /*|update/bak/*) bak="$target" ;;
      *) bak="$DEPLOY_DIR/update/bak/$target" ;;
    esac
  fi
  [ -n "$bak" ] && [ -d "$bak" ] || die "找不到回滚快照：$target"
  for f in old/ruoyi-admin.jar old/frontend-dist.tar.gz db.dump; do
    [ -f "$bak/$f" ] || die "回滚快照不完整：缺少 $bak/$f"
  done

  log "开始回滚到快照 $bak …"
  compose stop backend frontend >/dev/null 2>&1 || true

  mkdir -p "$ROOT_DIR/backend/ruoyi-admin/target" "$ROOT_DIR/frontend"
  cp -f "$bak/old/ruoyi-admin.jar" "$ROOT_DIR/backend/ruoyi-admin/target/ruoyi-admin.jar.new"
  mv -f "$ROOT_DIR/backend/ruoyi-admin/target/ruoyi-admin.jar.new" "$ROOT_DIR/backend/ruoyi-admin/target/ruoyi-admin.jar"
  rm -rf "$ROOT_DIR/frontend/dist"
  tar -xzf "$bak/old/frontend-dist.tar.gz" -C "$ROOT_DIR/frontend"
  if [ -f "$bak/old/backend-script-sql.tar.gz" ]; then
    rm -rf "$ROOT_DIR/backend/script/sql"
    mkdir -p "$ROOT_DIR/backend/script"
    tar -xzf "$bak/old/backend-script-sql.tar.gz" -C "$ROOT_DIR"
  fi
  if [ -f "$bak/old/applied-migrations.txt" ]; then
    cp -f "$bak/old/applied-migrations.txt" state/applied-migrations.txt
  else
    : > state/applied-migrations.txt
  fi
  [ -f "$bak/old/manifest.json" ] && cp -f "$bak/old/manifest.json" "$ROOT_DIR/manifest.json"
  [ -f "$bak/old/migrations.txt" ] && cp -f "$bak/old/migrations.txt" "$ROOT_DIR/migrations.txt"
  [ -f "$bak/old/MANIFEST.md5" ] && cp -f "$bak/old/MANIFEST.md5" "$ROOT_DIR/MANIFEST.md5"

  log "恢复数据库（--recreate，精确回到备份时状态）…"
  bash "$SCRIPT_DIR/restore-db.sh" --yes --recreate --no-start "$bak/db.dump"

  log "重建并启动旧版本 backend/frontend…"
  compose up -d --build backend frontend
  st="$(wait_healthy smartdock-backend 300 || true)"
  [ "$st" = "healthy" ] || { compose logs --tail=120 backend >&2 || true; die "回滚后 backend 未就绪（状态：$st）"; }
  wait_http "http://127.0.0.1:${HTTP_PORT}/prod-api/auth/bootstrap/status" '"code":200' 180 \
    || { compose logs --tail=80 backend >&2 || true; die "回滚后后端 API 未就绪"; }
  st="$(wait_healthy smartdock-frontend 120 || true)"
  [ "$st" = "healthy" ] || { compose logs --tail=80 frontend >&2 || true; die "回滚后 frontend 未就绪（状态：$st）"; }

  if [ "$SKIP_VERIFY" = "0" ]; then
    bash "$SCRIPT_DIR/verify.sh" || die "回滚后 verify.sh 未通过（详见上方输出）"
  fi
  echo "✓ 已回滚到快照：$bak"
  echo "  需要排查时可查看：$bak/meta.env"
}

if [ "$ROLLBACK" = "1" ]; then
  do_rollback "$ROLLBACK_TARGET"
  exit 0
fi

# ---------- 解析交付包 ----------
if [ -z "$PKG_ARG" ]; then
  PKG_ARG="$(ls -1t update/smartdock-*.tar.gz 2>/dev/null | head -1 || true)"
  if [ -z "$PKG_ARG" ]; then
    PKG_ARG="$(find update -mindepth 1 -maxdepth 2 -name manifest.json -printf '%T@ %h\n' 2>/dev/null | sort -nr | head -1 | cut -d' ' -f2- || true)"
  fi
fi
[ -n "$PKG_ARG" ] || die "未找到新版本包；把 smartdock-<日期>.tar.gz 放到 deploy/update/ 或作为参数传入"

PKG_DIR=""
EXTRACTED=0
case "$PKG_ARG" in
  *.tar.gz|*.tgz)
    EXTRACT_DIR="$DEPLOY_DIR/update/extract-$(date '+%Y%m%d-%H%M%S')"
    mkdir -p "$EXTRACT_DIR"
    tar -xzf "$PKG_ARG" -C "$EXTRACT_DIR"
    PKG_DIR="$(find "$EXTRACT_DIR" -mindepth 1 -maxdepth 1 -type d | head -1 || true)"
    if [ -z "$PKG_DIR" ] && [ -f "$EXTRACT_DIR/manifest.json" ]; then PKG_DIR="$EXTRACT_DIR"; fi
    [ -n "$PKG_DIR" ] || die "无法识别交付包顶层目录：$PKG_ARG"
    EXTRACTED=1
    ;;
  *)
    PKG_DIR="$PKG_ARG"
    if [ ! -f "$PKG_DIR/manifest.json" ]; then
      sub="$(find "$PKG_DIR" -mindepth 1 -maxdepth 1 -type d -name 'smartdock-*' | head -1 || true)"
      [ -n "$sub" ] && [ -f "$sub/manifest.json" ] && PKG_DIR="$sub"
    fi
    ;;
esac

[ -d "$PKG_DIR" ] || die "交付包目录不存在：$PKG_ARG"
[ -f "$PKG_DIR/manifest.json" ] || die "交付包缺少 manifest.json：$PKG_DIR"
[ -f "$PKG_DIR/MANIFEST.md5" ] || die "交付包缺少 MANIFEST.md5：$PKG_DIR"
[ -f "$PKG_DIR/backend/ruoyi-admin/target/ruoyi-admin.jar" ] || die "交付包缺少 backend/ruoyi-admin/target/ruoyi-admin.jar"
[ -f "$PKG_DIR/frontend/dist/index.html" ] || die "交付包缺少 frontend/dist/index.html"
[ -f "$PKG_DIR/migrations.txt" ] || die "交付包缺少 migrations.txt"

NEW_TAG="$(json_string tag "$PKG_DIR/manifest.json")"
NEW_COMMIT="$(json_string commit "$PKG_DIR/manifest.json")"
NEW_DIRTY="$(sed -n 's/.*"dirty"[[:space:]]*:[[:space:]]*\(true\|false\).*/\1/p' "$PKG_DIR/manifest.json" | head -1)"
log "校验交付包：tag=${NEW_TAG:-?} commit=${NEW_COMMIT:-?} dirty=${NEW_DIRTY:-?}"
(cd "$PKG_DIR" && md5sum -c --quiet MANIFEST.md5) || die "MANIFEST.md5 校验失败，交付包不完整或被改动"

# ---------- 升级前备份 ----------
TS="$(date '+%Y%m%d-%H%M%S')"
BAK="$DEPLOY_DIR/update/bak/$TS"
mkdir -p "$BAK/old"
mkdir -p "$ROOT_DIR/backend/ruoyi-admin/target" "$ROOT_DIR/frontend"
OLD_TAG="$( [ -f "$ROOT_DIR/manifest.json" ] && json_string tag "$ROOT_DIR/manifest.json" || true )"
OLD_COMMIT="$( [ -f "$ROOT_DIR/manifest.json" ] && json_string commit "$ROOT_DIR/manifest.json" || true )"
log "升级前备份到 $BAK（旧版本 tag=${OLD_TAG:-?} commit=${OLD_COMMIT:-?}）…"
cp -f "$ROOT_DIR/backend/ruoyi-admin/target/ruoyi-admin.jar" "$BAK/old/ruoyi-admin.jar"
tar -C "$ROOT_DIR/frontend" -czf "$BAK/old/frontend-dist.tar.gz" dist
if [ -d "$ROOT_DIR/backend/script/sql" ]; then
  tar -C "$ROOT_DIR" -czf "$BAK/old/backend-script-sql.tar.gz" backend/script/sql
fi
[ -f state/applied-migrations.txt ] && cp -f state/applied-migrations.txt "$BAK/old/applied-migrations.txt"
[ -f "$ROOT_DIR/manifest.json" ] && cp -f "$ROOT_DIR/manifest.json" "$BAK/old/manifest.json"
[ -f "$ROOT_DIR/migrations.txt" ] && cp -f "$ROOT_DIR/migrations.txt" "$BAK/old/migrations.txt"
[ -f "$ROOT_DIR/MANIFEST.md5" ] && cp -f "$ROOT_DIR/MANIFEST.md5" "$BAK/old/MANIFEST.md5"
bash "$SCRIPT_DIR/backup.sh" --keep-days "${BACKUP_KEEP_DAYS:-7}" "$BAK/db.dump" >/dev/null
[ -s "$BAK/db.dump" ] || die "升级前数据库备份失败"
cat > "$BAK/meta.env" <<EOF
BACKUP_TIME=$TS
OLD_TAG=$OLD_TAG
OLD_COMMIT=$OLD_COMMIT
NEW_TAG=$NEW_TAG
NEW_COMMIT=$NEW_COMMIT
NEW_DIRTY=$NEW_DIRTY
EOF

# ---------- 计算新增迁移 ----------
mkdir -p state
if [ ! -f state/applied-migrations.txt ]; then
  warn "缺少 state/applied-migrations.txt，按当前已安装迁移目录初始化"
  if [ -d "$ROOT_DIR/backend/script/sql/migration" ]; then
    find "$ROOT_DIR/backend/script/sql/migration" -maxdepth 1 -type f -name '*.sql' -printf '%f\n' | LC_ALL=C sort > state/applied-migrations.txt
  else
    : > state/applied-migrations.txt
  fi
fi
NEW_SQL_LIST="$BAK/new-migrations.txt"
comm -13 <(LC_ALL=C sort -u state/applied-migrations.txt) <(LC_ALL=C sort -u "$PKG_DIR/migrations.txt") > "$NEW_SQL_LIST" || true
NEW_SQL_COUNT="$(grep -c . "$NEW_SQL_LIST" || true)"
if [ "$NEW_SQL_COUNT" -gt 0 ]; then
  log "本次新增迁移 $NEW_SQL_COUNT 个："
  sed 's/^/  - /' "$NEW_SQL_LIST" >&2
else
  log "本次无新增 SQL 迁移"
fi

# ---------- 停 backend，执行 SQL，再换文件 ----------
log "停止 backend（升级窗口）…"
compose stop backend >/dev/null 2>&1 || true

if [ "$NEW_SQL_COUNT" -gt 0 ]; then
  SQL_FILE="$BAK/upgrade-new.sql"
  : > "$SQL_FILE"
  while IFS= read -r name; do
    [ -n "$name" ] || continue
    f="$PKG_DIR/backend/script/sql/migration/$name"
    [ -f "$f" ] || die "交付包缺少声明的迁移文件：$name"
    # 去掉每个迁移文件自带的顶层 BEGIN;/COMMIT; 包装，整个升级共用一个事务
    grep -vE '^[[:space:]]*(BEGIN|COMMIT)[[:space:]]*;[[:space:]]*$' "$f" >> "$SQL_FILE" || true
    printf '\n-- ===== end %s =====\n\n' "$name" >> "$SQL_FILE"
  done < "$NEW_SQL_LIST"
  log "单事务执行新增迁移（psql --single-transaction）…"
  if ! docker exec -i smartdock-postgres psql -U postgres -d smartdock -v ON_ERROR_STOP=1 --single-transaction < "$SQL_FILE"; then
    warn "SQL 失败：事务已回滚，数据库保持升级前状态；重启旧 backend"
    compose start backend >/dev/null 2>&1 || true
    die "升级中止（SQL 失败）；旧 jar/dist 未替换。备份保留在 $BAK"
  fi
fi

log "替换 jar / frontend/dist / 迁移目录 / manifest…"
cp -f "$PKG_DIR/backend/ruoyi-admin/target/ruoyi-admin.jar" "$ROOT_DIR/backend/ruoyi-admin/target/ruoyi-admin.jar.new"
mv -f "$ROOT_DIR/backend/ruoyi-admin/target/ruoyi-admin.jar.new" "$ROOT_DIR/backend/ruoyi-admin/target/ruoyi-admin.jar"
if command -v rsync >/dev/null 2>&1; then
  mkdir -p "$ROOT_DIR/frontend/dist"
  rsync -a --delete "$PKG_DIR/frontend/dist/" "$ROOT_DIR/frontend/dist/"
  if [ -d "$PKG_DIR/backend/script/sql" ]; then
    mkdir -p "$ROOT_DIR/backend/script/sql"
    rsync -a --delete "$PKG_DIR/backend/script/sql/" "$ROOT_DIR/backend/script/sql/"
  fi
else
  rm -rf "$ROOT_DIR/frontend/dist"
  cp -a "$PKG_DIR/frontend/dist" "$ROOT_DIR/frontend/dist"
  if [ -d "$PKG_DIR/backend/script/sql" ]; then
    rm -rf "$ROOT_DIR/backend/script/sql"
    mkdir -p "$ROOT_DIR/backend/script"
    cp -a "$PKG_DIR/backend/script/sql" "$ROOT_DIR/backend/script/sql"
  fi
fi
cp -f "$PKG_DIR/migrations.txt" state/applied-migrations.txt
cp -f "$PKG_DIR/migrations.txt" "$ROOT_DIR/migrations.txt"
cp -f "$PKG_DIR/manifest.json" "$ROOT_DIR/manifest.json"
cp -f "$PKG_DIR/manifest.json" state/installed-manifest.json
cp -f "$PKG_DIR/MANIFEST.md5" "$ROOT_DIR/MANIFEST.md5"

log "重建并启动 backend / frontend…"
compose up -d --build backend frontend
st="$(wait_healthy smartdock-backend 300 || true)"
if [ "$st" != "healthy" ]; then
  compose logs --tail=120 backend >&2 || true
  echo "回滚命令：bash scripts/upgrade.sh --rollback $TS" >&2
  die "升级后 backend 未就绪（状态：$st）；备份保留在 $BAK"
fi
if ! wait_http "http://127.0.0.1:${HTTP_PORT}/prod-api/auth/bootstrap/status" '"code":200' 180; then
  compose logs --tail=80 backend >&2 || true
  echo "回滚命令：bash scripts/upgrade.sh --rollback $TS" >&2
  die "升级后 API 未就绪；备份保留在 $BAK"
fi
st="$(wait_healthy smartdock-frontend 120 || true)"
if [ "$st" != "healthy" ]; then
  compose logs --tail=80 frontend >&2 || true
  echo "回滚命令：bash scripts/upgrade.sh --rollback $TS" >&2
  die "升级后 frontend 未就绪（状态：$st）；备份保留在 $BAK"
fi

if [ "$SKIP_VERIFY" = "0" ]; then
  if ! bash "$SCRIPT_DIR/verify.sh"; then
    echo "回滚命令：bash scripts/upgrade.sh --rollback $TS" >&2
    die "升级后 verify.sh 未通过；备份保留在 $BAK"
  fi
fi

echo "✓ 升级完成：tag=${NEW_TAG:-?} commit=${NEW_COMMIT:-?}"
echo "  旧版本备份：$BAK"
echo "  回滚：bash scripts/upgrade.sh --rollback $TS"
if [ "$EXTRACTED" = "1" ]; then echo "  解压目录（清理脚本会自动回收）：$EXTRACT_DIR"; fi
