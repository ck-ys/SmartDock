#!/usr/bin/env bash
# SmartDock 首次正式安装（单机 Docker Compose）
#
# 用法（在 deploy/ 下）：
#   bash scripts/install.sh [--public-url http://<公网IP或域名>[:端口]] \
#        [--skip-sandbox | --with-sandbox] [--rebuild-tools] [--skip-verify] [--skip-schedule]
#
# 做的事：
#   1) 检查 Docker/Compose、目录、构建产物；
#   2) 缺 .env 时从 .env.example 生成随机强口令/密钥并写回（绝不打印密钥）；
#   3) 生成 opensandbox/config.toml（启用沙箱时）并构建工具镜像、写入 digest；
#   4) 起 PostgreSQL / Redis / MinIO → 建桶 + 回写 sys_oss_config → 起 backend / frontend；
#   5) 起 OpenSandbox（--profile tools + cloud-sandbox override）；
#   6) 安装每日备份/清理 cron 与 logrotate 配置（root 下）；
#   7) 运行 verify.sh 统一验收。
#
# 只检查 Docker，不自动安装 Docker，不修改云安全组。默认从 .env 读取配置；不会覆盖已有 .env
# （除非用命令行显式指定 --public-url 或环境变量补 TOOLS_* 镜像源）。
set -euo pipefail

# shellcheck source=./lib.sh
source "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lib.sh"

PUBLIC_URL_ARG=""
SANDBOX_FLAG="auto" # auto | on | off
REBUILD_TOOLS=0
SKIP_VERIFY=0
SKIP_SCHEDULE=0

while [ $# -gt 0 ]; do
  case "$1" in
    --public-url)
      [ $# -ge 2 ] || die "--public-url 需要参数"
      PUBLIC_URL_ARG="$2"; shift 2 ;;
    --with-sandbox) SANDBOX_FLAG="on"; shift ;;
    --skip-sandbox) SANDBOX_FLAG="off"; shift ;;
    --rebuild-tools) REBUILD_TOOLS=1; shift ;;
    --skip-verify) SKIP_VERIFY=1; shift ;;
    --skip-schedule) SKIP_SCHEDULE=1; shift ;;
    -h|--help) sed -n '2,20p' "$0"; exit 0 ;;
    *) die "未知参数：$1（--help 看用法）" ;;
  esac
done

require_docker
require_cmd openssl
require_cmd curl
cd "$DEPLOY_DIR"
INITDB_FLAG="/var/lib/postgresql/data/smartdock-initdb-complete"

[ -f "$ROOT_DIR/backend/ruoyi-admin/target/ruoyi-admin.jar" ] || die "缺少 $ROOT_DIR/backend/ruoyi-admin/target/ruoyi-admin.jar，请先按交付包解压"
[ -f "$ROOT_DIR/frontend/dist/index.html" ] || die "缺少 $ROOT_DIR/frontend/dist/index.html，请先按交付包解压"

# 只有空数据目录首启才会执行 initdb。重跑安装脚本不能按现存 SQL 文件补写历史。
lock_release
[ ! -e state/upgrade-pending ] || die "上次升级或回滚没有完成，请先核查并回滚"
STAGE=''
trap 'if [[ "$STAGE" == .migration-* ]]; then rm -rf -- "$STAGE"; fi' EXIT
PG_ENTRY=''
if [ -d data/postgres ]; then
  PG_ENTRY="$(find data/postgres -mindepth 1 -maxdepth 1 -print -quit)"
fi
if [ -n "$PG_ENTRY" ]; then
  STAGE="$(prepare_release current "$ROOT_DIR")"
  log "已有数据库，保留原执行记录"
elif [ -f "$ROOT_DIR/manifest.json" ]; then
  STAGE="$(prepare_release install "$ROOT_DIR")"
else
  warn "缺少交付包版本记录，跳过迁移记录生成，后续升级前需手工核实"
fi

log "准备数据/日志/备份目录…"
mkdir -p data/postgres data/redis data/minio data/assistant-workspace \
         logs/backend logs/nginx backups update/bak state opensandbox

gen_hex() { openssl rand -hex "$1"; }

# 公网地址：显式参数 > .env > 腾讯云元数据 > 主机首个 IPv4 > 127.0.0.1
resolve_public_url() {
  local port="${HTTP_PORT:-80}" url="${PUBLIC_URL_ARG:-${SMARTDOCK_PUBLIC_URL:-}}"
  url="${url%/}"
  if [ -n "$url" ] && [ "$url" != "http://127.0.0.1" ]; then
    printf '%s\n' "$url"; return 0
  fi
  local ip=""
  ip="$(curl -fsS --max-time 2 http://metadata.tencentyun.com/latest/meta-data/public-ipv4 2>/dev/null || true)"
  [ -n "$ip" ] || ip="$(hostname -I 2>/dev/null | awk '{print $1}' || true)"
  if [ -n "$ip" ]; then
    url="http://$ip"
    [ "$port" = "80" ] || url="$url:$port"
    printf '%s\n' "$url"
  else
    printf 'http://127.0.0.1%s\n' "$([ "$port" = "80" ] && echo '' || echo ":$port")"
  fi
}

FRESH_ENV=0
if [ ! -f "$ENV_FILE" ]; then
  FRESH_ENV=1
  log "未找到 .env，从 .env.example 生成随机密钥（口令不会显示在输出里）…"
  cp .env.example "$ENV_FILE"
  chmod 600 "$ENV_FILE"
  load_env

  [ -n "${POSTGRES_PASSWORD:-}" ] || set_env_value POSTGRES_PASSWORD "$(gen_hex 24)"
  [ -n "${REDIS_PASSWORD:-}" ] || set_env_value REDIS_PASSWORD "$(gen_hex 24)"
  [ -n "${MINIO_USER:-}" ] || set_env_value MINIO_USER "sd$(gen_hex 4)"
  [ -n "${MINIO_PASSWORD:-}" ] || set_env_value MINIO_PASSWORD "$(gen_hex 24)"
  [ -n "${SMARTDOCK_AI_CONFIG_KEY:-}" ] || set_env_value SMARTDOCK_AI_CONFIG_KEY "$(gen_hex 16)"
  [ -n "${SMARTDOCK_MCP_HEADERS_KEY:-}" ] || set_env_value SMARTDOCK_MCP_HEADERS_KEY "$(gen_hex 16)"
  [ -n "${SMARTDOCK_KB_CREDENTIAL_KEY:-}" ] || set_env_value SMARTDOCK_KB_CREDENTIAL_KEY "$(gen_hex 16)"
  [ -n "${SMARTDOCK_JWT_SECRET:-}" ] || set_env_value SMARTDOCK_JWT_SECRET "$(gen_hex 32)"
  [ -n "${SMARTDOCK_BOOTSTRAP_TOKEN:-}" ] || set_env_value SMARTDOCK_BOOTSTRAP_TOKEN "$(gen_hex 16)"
  [ -n "${SMARTDOCK_CONVERTER_TOKEN:-}" ] || set_env_value SMARTDOCK_CONVERTER_TOKEN "$(gen_hex 24)"
  if [ "$SANDBOX_FLAG" != "off" ]; then
    [ -n "${SMARTDOCK_RUNTIME_SANDBOX_API_KEY:-}" ] || set_env_value SMARTDOCK_RUNTIME_SANDBOX_API_KEY "$(gen_hex 16)"
  fi
  WORKSPACE_ABS="${SMARTDOCK_RUNTIME_SANDBOX_HOST_WORKSPACE:-}"
  [ -n "$WORKSPACE_ABS" ] || WORKSPACE_ABS="$DEPLOY_DIR/data/assistant-workspace"
  case "$WORKSPACE_ABS" in /*) ;; *) WORKSPACE_ABS="$DEPLOY_DIR/${WORKSPACE_ABS#./}" ;; esac
  mkdir -p "$WORKSPACE_ABS"
  WORKSPACE_ABS="$(cd "$WORKSPACE_ABS" && pwd -P)"
  set_env_value SMARTDOCK_RUNTIME_SANDBOX_HOST_WORKSPACE "$WORKSPACE_ABS"
  set_env_value SMARTDOCK_PUBLIC_URL "$(resolve_public_url)"
  load_env
else
  load_env
  if [ -n "$PUBLIC_URL_ARG" ]; then
    set_env_value SMARTDOCK_PUBLIC_URL "${PUBLIC_URL_ARG%/}"
    load_env
  elif [ -z "${SMARTDOCK_PUBLIC_URL:-}" ] || [ "${SMARTDOCK_PUBLIC_URL:-}" = "http://127.0.0.1" ]; then
    set_env_value SMARTDOCK_PUBLIC_URL "$(resolve_public_url)"
    load_env
  fi
fi

# 可选：把当前 shell 里的镜像源写进 .env（用于首次构建工具镜像）
[ -n "${TOOLS_APT_MIRROR:-}" ] && { set_env_value TOOLS_APT_MIRROR "$TOOLS_APT_MIRROR"; load_env; }
[ -n "${TOOLS_PIP_INDEX_URL:-}" ] && { set_env_value TOOLS_PIP_INDEX_URL "$TOOLS_PIP_INDEX_URL"; load_env; }

# 沙箱开关
if [ "$SANDBOX_FLAG" = "off" ]; then
  SANDBOX=0
elif [ "$SANDBOX_FLAG" = "on" ]; then
  SANDBOX=1
  if [ -z "${SMARTDOCK_RUNTIME_SANDBOX_API_KEY:-}" ]; then
    set_env_value SMARTDOCK_RUNTIME_SANDBOX_API_KEY "$(gen_hex 16)"
    load_env
  fi
else
  if [ -n "${SMARTDOCK_RUNTIME_SANDBOX_API_KEY:-}" ]; then SANDBOX=1; else SANDBOX=0; fi
fi

# 密钥校验（防止把示例默认值带上生产）
validate_secrets() {
  local bad=0 k v
  for k in POSTGRES_PASSWORD REDIS_PASSWORD MINIO_USER MINIO_PASSWORD \
           SMARTDOCK_AI_CONFIG_KEY SMARTDOCK_MCP_HEADERS_KEY SMARTDOCK_JWT_SECRET \
           SMARTDOCK_CONVERTER_TOKEN; do
    v="$(eval "printf '%s' \"\${$k:-}\"")"
    if [ -z "$v" ]; then echo "✗ .env 缺少必填项 $k" >&2; bad=1; fi
  done
  for k in POSTGRES_PASSWORD REDIS_PASSWORD MINIO_USER MINIO_PASSWORD \
           SMARTDOCK_AI_CONFIG_KEY SMARTDOCK_MCP_HEADERS_KEY SMARTDOCK_JWT_SECRET; do
    v="$(eval "printf '%s' \"\${$k:-}\"")"
    case "$v" in
      changeit|minioadmin|abcdefghijklmnopqrstuvwxyz|*REPLACE_WITH*)
        echo "✗ .env 的 $k 仍是示例/默认值" >&2; bad=1 ;;
    esac
  done
  case "${#SMARTDOCK_AI_CONFIG_KEY}" in 16|24|32) ;; *) echo "✗ SMARTDOCK_AI_CONFIG_KEY 长度必须是 16/24/32 位可见 ASCII（当前 ${#SMARTDOCK_AI_CONFIG_KEY}）" >&2; bad=1;; esac
  case "${#SMARTDOCK_MCP_HEADERS_KEY}" in 16|24|32) ;; *) echo "✗ SMARTDOCK_MCP_HEADERS_KEY 长度必须是 16/24/32 位可见 ASCII（当前 ${#SMARTDOCK_MCP_HEADERS_KEY}）" >&2; bad=1;; esac
  [ "$SMARTDOCK_AI_CONFIG_KEY" != "$SMARTDOCK_MCP_HEADERS_KEY" ] || { echo "✗ SMARTDOCK_AI_CONFIG_KEY 与 SMARTDOCK_MCP_HEADERS_KEY 不能相同" >&2; bad=1; }
  if [ -n "${SMARTDOCK_KB_CREDENTIAL_KEY:-}" ]; then
    case "${#SMARTDOCK_KB_CREDENTIAL_KEY}" in 16|24|32) ;; *) echo "✗ SMARTDOCK_KB_CREDENTIAL_KEY 长度必须是 16/24/32 位可见 ASCII（当前 ${#SMARTDOCK_KB_CREDENTIAL_KEY}）" >&2; bad=1;; esac
    [ "$SMARTDOCK_KB_CREDENTIAL_KEY" != "$SMARTDOCK_AI_CONFIG_KEY" ] && [ "$SMARTDOCK_KB_CREDENTIAL_KEY" != "$SMARTDOCK_MCP_HEADERS_KEY" ] || { echo "✗ SMARTDOCK_KB_CREDENTIAL_KEY 不能与前两把相同" >&2; bad=1; }
  fi
  [ "${#SMARTDOCK_JWT_SECRET}" -ge 32 ] || { echo "✗ SMARTDOCK_JWT_SECRET 至少 32 位（openssl rand -hex 32）" >&2; bad=1; }
  if [ -n "${SMARTDOCK_BOOTSTRAP_TOKEN:-}" ] && [ "${#SMARTDOCK_BOOTSTRAP_TOKEN}" -lt 16 ]; then
    echo "✗ SMARTDOCK_BOOTSTRAP_TOKEN 至少 16 位（openssl rand -hex 16）" >&2; bad=1
  fi
  if [ "$bad" -ne 0 ]; then
    die "密钥校验未通过：请修正 $ENV_FILE 后重跑（生成示例见 .env.example）"
  fi
}
validate_secrets

# 主站地址与 OSS 对外地址
SMARTDOCK_PUBLIC_URL="${SMARTDOCK_PUBLIC_URL%/}"
OSS_DOMAIN="${SMARTDOCK_PUBLIC_URL}/oss"
log "对外基址：$SMARTDOCK_PUBLIC_URL（附件代理：$OSS_DOMAIN）"
[ "$SMARTDOCK_PUBLIC_URL" = "http://127.0.0.1" ] && warn "SMARTDOCK_PUBLIC_URL 仍是 127.0.0.1；公网访问前请用 --public-url 改为公网地址"

# 工具镜像构建（要在 backend 启动前写入 digest）
if [ "$SANDBOX" = "1" ]; then
  WORKSPACE_ABS="${SMARTDOCK_RUNTIME_SANDBOX_HOST_WORKSPACE:-$DEPLOY_DIR/data/assistant-workspace}"
  case "$WORKSPACE_ABS" in /*) ;; *) WORKSPACE_ABS="$DEPLOY_DIR/${WORKSPACE_ABS#./}" ;; esac
  mkdir -p "$WORKSPACE_ABS"
  WORKSPACE_ABS="$(cd "$WORKSPACE_ABS" && pwd -P)"
  if [ "$WORKSPACE_ABS" != "${SMARTDOCK_RUNTIME_SANDBOX_HOST_WORKSPACE:-}" ]; then
    set_env_value SMARTDOCK_RUNTIME_SANDBOX_HOST_WORKSPACE "$WORKSPACE_ABS"
    load_env
  fi
  if [ "$(id -u)" -eq 0 ]; then
    chown -R 65534:65534 "$WORKSPACE_ABS" 2>/dev/null || true
  fi

  if [ ! -f opensandbox/config.toml ]; then
    log "生成 opensandbox/config.toml（api_key 与 .env 同步；仅服务器本地）…"
    AWK_KEY="$SMARTDOCK_RUNTIME_SANDBOX_API_KEY" AWK_WS="$WORKSPACE_ABS" awk '
      /^api_key = / { print "api_key = \"" ENVIRON["AWK_KEY"] "\""; next }
      /^allowed_host_paths = / { print "allowed_host_paths = [\"" ENVIRON["AWK_WS"] "\"]"; next }
      { print }
    ' opensandbox/config.toml.example > opensandbox/config.toml
    chmod 600 opensandbox/config.toml
  fi
  # 已有配置也核对钥匙/宿主目录，不一致就报错（不打印钥匙）
  cfg_key="$(awk -F'"' '/^api_key = /{print $2; exit}' opensandbox/config.toml 2>/dev/null || true)"
  [ -n "$cfg_key" ] && [ "$cfg_key" = "$SMARTDOCK_RUNTIME_SANDBOX_API_KEY" ] || die "opensandbox/config.toml 的 api_key 与 .env 的 SMARTDOCK_RUNTIME_SANDBOX_API_KEY 不一致"
  grep -qF "\"$WORKSPACE_ABS\"" opensandbox/config.toml || die "opensandbox/config.toml 的 allowed_host_paths 未包含 $WORKSPACE_ABS"

  NEED_TOOLS=0
  if [ "$REBUILD_TOOLS" = "1" ] || [ -z "${SMARTDOCK_RUNTIME_SANDBOX_IMAGE:-}" ]; then
    NEED_TOOLS=1
  elif ! docker image inspect "$SMARTDOCK_RUNTIME_SANDBOX_IMAGE" >/dev/null 2>&1; then
    NEED_TOOLS=1
  fi
  if [ "$NEED_TOOLS" = "1" ]; then
    log "构建 OpenSandbox 工具镜像（含 LibreOffice，首次较慢；可先看 deploy/tools/Dockerfile）…"
    compose --profile tools build tools
    TOOLS_REF="${SMARTDOCK_TOOLS_IMAGE:-smartdock-tools:1.0}"
    TOOLS_ID="$(docker image inspect --format '{{.Id}}' "$TOOLS_REF")"
    case "$TOOLS_ID" in sha256:* ) ;; *) die "工具镜像 digest 异常：$TOOLS_ID" ;; esac
    set_env_value SMARTDOCK_RUNTIME_SANDBOX_IMAGE "$TOOLS_ID"
    load_env
    log "工具镜像已构建并按 digest 写入 .env：$TOOLS_ID"
  else
    log "工具镜像 digest 已就绪：$SMARTDOCK_RUNTIME_SANDBOX_IMAGE"
  fi
fi

log "启动 PostgreSQL / Redis / MinIO…"
compose up -d postgres redis minio

for c in smartdock-postgres smartdock-redis smartdock-minio; do
  log "等待 $c 健康…"
  st="$(wait_healthy "$c" 180 || true)"
  [ "$st" = "healthy" ] || [ "$st" = "running" ] || { compose logs --tail=80 "$(echo "$c" | sed 's/^smartdock-//')" >&2 || true; die "$c 未就绪（状态：$st）"; }
done

# 等 initdb 脚本把种子表/配置全建好，并且 08 迁移全部执行完（09 脚本写完成标志）
log "等待数据库初始化（08 迁移完成标志与 sys_oss_config 就绪）…"
READY=0
for _ in $(seq 1 120); do
  if [ "$(docker exec smartdock-postgres psql -U postgres -d smartdock -tAc "select count(*) from sys_oss_config where config_key='minio'" 2>/dev/null | tr -d '[:space:]')" = "1" ] &&
     { [ -n "$PG_ENTRY" ] || docker exec smartdock-postgres test -f "$INITDB_FLAG" >/dev/null 2>&1; }; then
    READY=1; break
  fi
  sleep 2
done
if [ "$READY" != "1" ]; then
  compose logs --tail=120 postgres >&2 || true
  if [ -n "$PG_ENTRY" ]; then
    die "PostgreSQL 初始化超时（未找到 sys_oss_config.minio 种子行）"
  fi
  die "PostgreSQL 初始化超时（08 迁移未确认完成：缺少 $INITDB_FLAG，或未找到 sys_oss_config.minio 种子行）"
fi

if [ -n "$STAGE" ] && [ -z "$PG_ENTRY" ]; then
  publish_release "$STAGE/next" install
fi

log "创建 MinIO 桶 smartdock 并设置匿名只读下载策略…"
docker exec -i smartdock-minio sh -eu -c '
  mc alias set local http://127.0.0.1:9000 "$MINIO_ROOT_USER" "$MINIO_ROOT_PASSWORD" >/dev/null
  mc mb --ignore-existing local/smartdock >/dev/null
  mc anonymous set download local/smartdock >/dev/null
'

log "回写 sys_oss_config（endpoint=minio:9000, domain=${OSS_DOMAIN}, 公共读）…"
docker exec -i smartdock-postgres psql -U postgres -d smartdock -v ON_ERROR_STOP=1 \
  -v ak="$MINIO_USER" -v sk="$MINIO_PASSWORD" -v dom="$OSS_DOMAIN" <<'SQL'
UPDATE public.sys_oss_config
   SET access_key = :'ak',
       secret_key = :'sk',
       bucket_name = 'smartdock',
       endpoint = 'minio:9000',
       domain = :'dom',
       is_https = '0',
       access_policy = '1',
       status = '0',
       update_time = now()
 WHERE config_key = 'minio' AND tenant_id = '000000';
SQL

log "构建并启动 backend / frontend（首次构建后端镜像需要几分钟）…"
compose up -d --build backend frontend

log "等待 backend 健康…"
st="$(wait_healthy smartdock-backend 300 || true)"
[ "$st" = "healthy" ] || { compose logs --tail=120 backend >&2 || true; die "backend 未就绪（状态：$st）"; }

log "等待前端与 API 就绪…"
wait_http "http://127.0.0.1:${HTTP_PORT}/" "" 120 || die "前端入口 http://127.0.0.1:${HTTP_PORT}/ 未就绪"
wait_http "http://127.0.0.1:${HTTP_PORT}/prod-api/auth/bootstrap/status" '"code":200' 180 \
  || die "后端 API 未就绪（/prod-api/auth/bootstrap/status 未返回 code=200）"

if [ "$SANDBOX" = "1" ]; then
  log "启动 OpenSandbox（bridge 形态：8080 只绑定 ${SANDBOX_BIND_IP:-172.17.0.1}）…"
  compose --profile tools up -d opensandbox
  st="$(wait_healthy smartdock-opensandbox 180 || true)"
  [ "$st" = "healthy" ] || { docker logs --tail=120 smartdock-opensandbox >&2 || true; die "opensandbox 未就绪（状态：$st）"; }
fi

# 定时任务与日志滚动（root 下安装，写 /etc；不自动改防火墙）
install_schedule() {
  if [ "$SKIP_SCHEDULE" = "1" ]; then return 0; fi
  if [ "$(id -u)" -ne 0 ]; then
    warn "非 root：跳过 /etc/cron.d 与 /etc/logrotate.d 安装（可手动参考 deploy/ops/logrotate-smartdock）"
    return 0
  fi
  if [ -d /etc/cron.d ]; then
    cat > /etc/cron.d/smartdock-backup <<EOF
# SmartDock 每日 03:00 数据库备份（保留天数由 .env BACKUP_KEEP_DAYS 控制）
SHELL=/bin/bash
PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
0 3 * * * root cd $DEPLOY_DIR && bash scripts/backup.sh >> logs/backup.log 2>&1
EOF
    chmod 644 /etc/cron.d/smartdock-backup
    cat > /etc/cron.d/smartdock-cleanup <<EOF
# SmartDock 每周日 03:30 清理旧备份/临时包/悬空构建缓存
SHELL=/bin/bash
PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
30 3 * * 0 root cd $DEPLOY_DIR && bash scripts/cleanup.sh --apply >> logs/cleanup.log 2>&1
EOF
    chmod 644 /etc/cron.d/smartdock-cleanup
    log "已安装 cron：/etc/cron.d/smartdock-backup 与 smartdock-cleanup"
  else
    warn "/etc/cron.d 不存在，跳过备份/清理 cron"
  fi
  if [ -d /etc/logrotate.d ] && command -v logrotate >/dev/null 2>&1; then
    if [ -f "$DEPLOY_DIR/ops/logrotate-smartdock" ]; then
      sed "s|__DEPLOY_DIR__|$DEPLOY_DIR|g" "$DEPLOY_DIR/ops/logrotate-smartdock" > /etc/logrotate.d/smartdock
      chmod 644 /etc/logrotate.d/smartdock
      log "已安装 logrotate：/etc/logrotate.d/smartdock"
    else
      warn "缺少 deploy/ops/logrotate-smartdock，跳过 logrotate 配置"
    fi
  else
    warn "未检测到 /etc/logrotate.d 或 logrotate，跳过日志轮转配置"
  fi
}
install_schedule

if [ "$SKIP_VERIFY" = "0" ]; then
  log "运行 verify.sh 统一验收…"
  bash "$SCRIPT_DIR/verify.sh"
fi

echo
echo "✓ SmartDock 安装完成"
echo "  访问地址：${SMARTDOCK_PUBLIC_URL}/"
echo "  首次建负责人：${SMARTDOCK_PUBLIC_URL}/bootstrap"
echo "  首启口令在 .env 的 SMARTDOCK_BOOTSTRAP_TOKEN（可用：grep '^SMARTDOCK_BOOTSTRAP_TOKEN=' $ENV_FILE 查看，勿贴到公开处）"
echo "  建完 owner 后建议清空该行并重启 backend：docker compose restart backend"
echo "  配置与密钥：$ENV_FILE（权限 600，勿提交）"
echo "  备份：bash scripts/backup.sh    升级：bash scripts/upgrade.sh <新包.tar.gz>    验收：bash scripts/verify.sh"
echo "  安全组只应放行 22 / ${HTTP_PORT}；5432 / 6379 / 9000 / 9001 / 8080 不要对公网开放（9001 用 SSH 隧道访问）"
