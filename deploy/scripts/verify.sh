#!/usr/bin/env bash
# SmartDock 统一验收脚本（首装 / 升级 / 回滚后都应跑一遍）
# 用法：bash scripts/verify.sh
# 退出码：0 全部通过；1 存在失败项（输出会标明每项 ✓/✗/!）
set -euo pipefail

# shellcheck source=./lib.sh
source "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lib.sh"
cd "$DEPLOY_DIR"

require_docker
require_cmd curl
load_env

PASS=0
FAIL=0
WARN=0
OK()   { echo "  ✓ $*"; PASS=$((PASS + 1)); }
BAD()  { echo "  ✗ $*"; FAIL=$((FAIL + 1)); }
WARNX(){ echo "  ! $*"; WARN=$((WARN + 1)); }
section(){ echo; echo "== $* =="; }

sec_public="${SMARTDOCK_PUBLIC_URL%/}"
oss_domain="${sec_public}/oss"
probe_obj=""
probe_cleanup() {
  if [ -n "$probe_obj" ]; then
    docker exec smartdock-minio sh -c "mc alias set local http://127.0.0.1:9000 \"\$MINIO_ROOT_USER\" \"\$MINIO_ROOT_PASSWORD\" >/dev/null 2>&1 || true; mc rm -f local/smartdock/$probe_obj >/dev/null 2>&1 || true" || true
  fi
}
trap probe_cleanup EXIT

section "1/9 密钥与 .env"
if [ "$(stat -c '%a' "$ENV_FILE" 2>/dev/null || echo '?')" = "600" ]; then
  OK ".env 权限 600"
else
  BAD ".env 权限不是 600（当前 $(stat -c '%a' "$ENV_FILE" 2>/dev/null || echo '?')）"
fi

missing_keys=()
for k in POSTGRES_PASSWORD REDIS_PASSWORD MINIO_USER MINIO_PASSWORD \
         SMARTDOCK_AI_CONFIG_KEY SMARTDOCK_MCP_HEADERS_KEY SMARTDOCK_JWT_SECRET SMARTDOCK_CONVERTER_TOKEN; do
  v="$(eval "printf '%s' \"\${$k:-}\"")"
  [ -n "$v" ] || missing_keys+=("$k")
done
if [ "${#missing_keys[@]}" -eq 0 ]; then OK "必填密钥均非空"; else BAD "缺少必填项：${missing_keys[*]}"; fi

bad_default=()
for k in POSTGRES_PASSWORD REDIS_PASSWORD MINIO_USER MINIO_PASSWORD \
         SMARTDOCK_AI_CONFIG_KEY SMARTDOCK_MCP_HEADERS_KEY SMARTDOCK_JWT_SECRET; do
  v="$(eval "printf '%s' \"\${$k:-}\"")"
  case "$v" in
    changeit|minioadmin|abcdefghijklmnopqrstuvwxyz|*REPLACE_WITH*) bad_default+=("$k") ;;
  esac
done
if [ "${#bad_default[@]}" -eq 0 ]; then OK "默认口令/JWT 密钥 0 残留"; else BAD "仍有默认值：${bad_default[*]}"; fi

case "${#SMARTDOCK_AI_CONFIG_KEY}" in 16|24|32) OK "SMARTDOCK_AI_CONFIG_KEY 长度合规（${#SMARTDOCK_AI_CONFIG_KEY}）" ;; *) BAD "SMARTDOCK_AI_CONFIG_KEY 长度非法（${#SMARTDOCK_AI_CONFIG_KEY}）" ;; esac
case "${#SMARTDOCK_MCP_HEADERS_KEY}" in 16|24|32) OK "SMARTDOCK_MCP_HEADERS_KEY 长度合规（${#SMARTDOCK_MCP_HEADERS_KEY}）" ;; *) BAD "SMARTDOCK_MCP_HEADERS_KEY 长度非法（${#SMARTDOCK_MCP_HEADERS_KEY}）" ;; esac
if [ "$SMARTDOCK_AI_CONFIG_KEY" != "$SMARTDOCK_MCP_HEADERS_KEY" ]; then OK "两把加密钥匙不同"; else BAD "两把加密钥匙相同"; fi
if [ -n "${SMARTDOCK_KB_CREDENTIAL_KEY:-}" ]; then
  case "${#SMARTDOCK_KB_CREDENTIAL_KEY}" in 16|24|32) OK "SMARTDOCK_KB_CREDENTIAL_KEY 长度合规（${#SMARTDOCK_KB_CREDENTIAL_KEY}）" ;; *) BAD "SMARTDOCK_KB_CREDENTIAL_KEY 长度非法（${#SMARTDOCK_KB_CREDENTIAL_KEY}）" ;; esac
  if [ "$SMARTDOCK_KB_CREDENTIAL_KEY" != "$SMARTDOCK_AI_CONFIG_KEY" ] && [ "$SMARTDOCK_KB_CREDENTIAL_KEY" != "$SMARTDOCK_MCP_HEADERS_KEY" ]; then OK "知识库第三把密钥与前两把不同"; else BAD "知识库第三把密钥与前两把相同"; fi
else
  WARNX "SMARTDOCK_KB_CREDENTIAL_KEY 为空（不用外接知识库时可接受）"
fi
if [ "${#SMARTDOCK_JWT_SECRET}" -ge 32 ] && [ "$SMARTDOCK_JWT_SECRET" != "abcdefghijklmnopqrstuvwxyz" ]; then
  OK "SMARTDOCK_JWT_SECRET 已注入且非演示值（长度 ${#SMARTDOCK_JWT_SECRET}）"
else
  BAD "SMARTDOCK_JWT_SECRET 过短或仍是演示值"
fi
if [ -n "${SMARTDOCK_BOOTSTRAP_TOKEN:-}" ]; then
  if [ "${#SMARTDOCK_BOOTSTRAP_TOKEN}" -ge 16 ]; then OK "SMARTDOCK_BOOTSTRAP_TOKEN 长度合规"; else BAD "SMARTDOCK_BOOTSTRAP_TOKEN 少于 16 位"; fi
else
  WARNX "SMARTDOCK_BOOTSTRAP_TOKEN 为空（若尚未建 owner 则无法 /bootstrap；建完后清空属正常）"
fi
[ "$sec_public" != "http://127.0.0.1" ] && OK "SMARTDOCK_PUBLIC_URL=$sec_public" || WARNX "SMARTDOCK_PUBLIC_URL 仍是 http://127.0.0.1"

section "2/9 容器状态"
for pair in "smartdock-postgres:postgres" "smartdock-redis:redis" "smartdock-minio:minio" \
            "smartdock-backend:backend" "smartdock-frontend:frontend"; do
  c="${pair%%:*}"; label="${pair##*:}"
  st="$(container_health "$c")"
  if [ "$st" = "starting" ]; then st="$(wait_healthy "$c" 60 || true)"; fi
  if [ "$st" = "healthy" ] || [ "$st" = "running" ]; then
    OK "$label（$c）状态：$st"
  else
    BAD "$label（$c）状态异常：$st"
  fi
done

if sandbox_enabled; then
  st="$(container_health smartdock-opensandbox)"
  if [ "$st" = "healthy" ] || [ "$st" = "running" ]; then OK "opensandbox（smartdock-opensandbox）状态：$st"; else BAD "opensandbox 状态异常：$st"; fi
else
  WARNX "沙箱未启用（SMARTDOCK_RUNTIME_SANDBOX_API_KEY 为空）"
fi

section "3/9 PostgreSQL：连通、表清单、时区、OSS 配置"
if docker exec smartdock-postgres pg_isready -U postgres -d smartdock >/dev/null 2>&1; then OK "pg_isready"; else BAD "pg_isready 失败"; fi
if [ "$(docker exec smartdock-postgres psql -U postgres -d smartdock -tAc 'select 1' 2>/dev/null | tr -d '[:space:]')" = "1" ]; then OK "select 1"; else BAD "select 1 失败"; fi

missing_schema="$(docker exec -i smartdock-postgres psql -U postgres -d smartdock -v ON_ERROR_STOP=1 -tA -f - < sql/verify-schema.sql 2>/dev/null || true)"
if [ -z "$missing_schema" ]; then
  OK "verify-schema.sql 输出 0 行（表/关键列齐全）"
else
  BAD "verify-schema.sql 缺失项：$(printf '%s' "$missing_schema" | tr '\n' ' ' | cut -c1-300)"
fi

tbl_count="$(docker exec smartdock-postgres psql -U postgres -d smartdock -tAc "select count(*) from information_schema.tables where table_schema in ('public','agentscope') and table_type='BASE TABLE'" 2>/dev/null | tr -d '[:space:]')"
if [ -n "$tbl_count" ] && [ "$tbl_count" -ge 150 ]; then OK "实际业务表数量：$tbl_count（≥150）"; else BAD "表数量异常：$tbl_count"; fi

tz_pg="$(docker exec smartdock-postgres psql -U postgres -d smartdock -tAc 'show timezone' 2>/dev/null | tr -d '[:space:]')"
case "$tz_pg" in Asia/Shanghai*|GMT+8*|UTC+8*) OK "PostgreSQL 时区：$tz_pg" ;; *) BAD "PostgreSQL 时区不是 Asia/Shanghai：$tz_pg" ;; esac

oss_row="$(docker exec smartdock-postgres psql -U postgres -d smartdock -tAc "select endpoint||'|'||domain||'|'||bucket_name||'|'||access_key||'|'||access_policy||'|'||status||'|'||case when secret_key='minioadmin' then 'yes' else 'no' end from sys_oss_config where config_key='minio' and tenant_id='000000'" 2>/dev/null | tr -d '\r' || true)"
IFS='|' read -r r_endpoint r_domain r_bucket r_ak r_policy r_status r_default_secret <<< "$oss_row"
if [ "$r_endpoint" = "minio:9000" ] && [ "$r_domain" = "$oss_domain" ] && [ "$r_bucket" = "smartdock" ] && [ "$r_ak" = "$MINIO_USER" ]; then
  OK "sys_oss_config.minio：endpoint=minio:9000 domain=$r_domain bucket=$r_bucket"
else
  BAD "sys_oss_config.minio 不符合预期：$oss_row"
fi
[ "$r_policy" = "1" ] && [ "$r_status" = "0" ] && OK "oss access_policy=1(public) status=0(默认)" || BAD "oss access_policy/status 异常：$r_policy/$r_status"
[ "$r_default_secret" = "no" ] && OK "oss secret_key 非 minioadmin" || BAD "oss secret_key 仍是 minioadmin"

section "4/9 Redis、MinIO 与附件代理"
if [ "$(docker exec smartdock-redis sh -c 'REDISCLI_AUTH="$REDIS_PASSWORD" redis-cli --no-auth-warning ping' 2>/dev/null | tr -d '[:space:]')" = "PONG" ]; then
  OK "Redis PING=PONG（带密码）"
else
  BAD "Redis 认证 PING 失败"
fi
if curl -fsS --max-time 5 http://127.0.0.1:9000/minio/health/live >/dev/null 2>&1; then OK "MinIO health live（127.0.0.1:9000）"; else BAD "MinIO health live 失败"; fi
if docker exec smartdock-minio sh -eu -c 'mc alias set local http://127.0.0.1:9000 "$MINIO_ROOT_USER" "$MINIO_ROOT_PASSWORD" >/dev/null && mc ls local/smartdock >/dev/null' >/dev/null 2>&1; then
  OK "MinIO 桶 smartdock 存在"
else
  BAD "MinIO 桶 smartdock 不可访问"
fi

probe_obj=".verify/probe-$$.txt"
if docker exec smartdock-minio sh -eu -c "printf 'smartdock-oss-ok' >/tmp/sd-verify.txt && mc cp -q /tmp/sd-verify.txt local/smartdock/$probe_obj >/dev/null && rm -f /tmp/sd-verify.txt" >/dev/null 2>&1; then
  body="$(curl -fsS --max-time 5 "http://127.0.0.1:${HTTP_PORT}/oss/smartdock/$probe_obj" 2>/dev/null || true)"
  if [ "$body" = "smartdock-oss-ok" ]; then OK "nginx /oss/ 代理 + MinIO 公共下载链路通"; else BAD "经前端 /oss/ 代理读取 MinIO 对象失败"; fi
else
  BAD "MinIO 探针对象上传失败"
fi

section "5/9 前端、API 与容器内配置"
home_html="$(curl -fsS --max-time 5 "http://127.0.0.1:${HTTP_PORT}/" 2>/dev/null || true)"
if grep -qiE '<!doctype html|<html' <<< "$home_html"; then OK "前端首页 200 且返回 HTML"; else BAD "前端首页不可访问"; fi
home_headers="$(curl -fsSI --max-time 5 "http://127.0.0.1:${HTTP_PORT}/" 2>/dev/null || true)"
if grep -qi '^x-content-type-options: *nosniff' <<< "$home_headers"; then OK "安全响应头 X-Content-Type-Options 存在"; else WARNX "未看到 X-Content-Type-Options 响应头"; fi
api_out="$(curl -fsS --max-time 5 "http://127.0.0.1:${HTTP_PORT}/prod-api/auth/bootstrap/status" 2>/dev/null || true)"
if grep -Eq '"code"[[:space:]]*:[[:space:]]*200' <<< "$api_out"; then OK "后端 API（/prod-api/auth/bootstrap/status）返回 200"; else BAD "后端 API 未返回 code=200：$(printf '%s' "$api_out" | cut -c1-160)"; fi

if [ "$(docker exec smartdock-backend sh -c 'date +%z' 2>/dev/null | tr -d '[:space:]')" = "+0800" ]; then OK "backend 容器时区 +0800"; else BAD "backend 容器时区异常：$(docker exec smartdock-backend sh -c 'date +%z' 2>/dev/null || echo '?')"; fi
if [ "$(docker exec smartdock-backend printenv SMARTDOCK_JWT_SECRET 2>/dev/null || true)" = "$SMARTDOCK_JWT_SECRET" ] && [ "$SMARTDOCK_JWT_SECRET" != "abcdefghijklmnopqrstuvwxyz" ]; then
  OK "容器内 SMARTDOCK_JWT_SECRET 与 .env 一致且非默认"
else
  BAD "容器内 SMARTDOCK_JWT_SECRET 与 .env 不一致或仍是默认值"
fi
if [ "$(docker exec smartdock-backend printenv SMARTDOCK_BOOTSTRAP_TOKEN 2>/dev/null || true)" = "${SMARTDOCK_BOOTSTRAP_TOKEN:-}" ]; then OK "容器内 SMARTDOCK_BOOTSTRAP_TOKEN 与 .env 一致"; else WARNX "容器内 SMARTDOCK_BOOTSTRAP_TOKEN 与 .env 不一致（改 .env 后需重启 backend）"; fi

section "6/9 监听端口（禁止公开数据端口）"
ss_out="$(ss -lnt 2>/dev/null || true)"
if [ -n "$ss_out" ]; then
  bad_ports="$(printf '%s\n' "$ss_out" | awk 'NR>1{print $4}' | grep -E '^(0\.0\.0\.0|\*|\[::\]):(5432|6379|9000|9001|8080)$' || true)"
  if [ -z "$bad_ports" ]; then OK "5432/6379/9000/9001/8080 未绑定 0.0.0.0/*/[::]"; else BAD "发现公开绑定的数据端口：$bad_ports"; fi
  if printf '%s\n' "$ss_out" | awk 'NR>1{print $4}' | grep -qE "(0\.0\.0\.0|\*|\[::\]):${HTTP_PORT}$"; then OK "HTTP 端口 ${HTTP_PORT} 已监听"; else BAD "HTTP 端口 ${HTTP_PORT} 未在监听"; fi
  if sandbox_enabled; then
    if printf '%s\n' "$ss_out" | awk 'NR>1{print $4}' | grep -qE '^172\.17\.0\.1:8080$'; then OK "OpenSandbox 8080 仅绑定 172.17.0.1"; else WARNX "未看到 172.17.0.1:8080 监听（检查 docker0 网关与 cloud-sandbox override）"; fi
  fi
else
  WARNX "ss 命令不可用，跳过监听端口检查"
fi

section "7/9 日志轮转与定时备份"
if [ "$(docker inspect -f '{{.HostConfig.LogConfig.Type}} {{index .HostConfig.LogConfig.Config "max-size"}} {{index .HostConfig.LogConfig.Config "max-file"}}' smartdock-backend 2>/dev/null || true)" = "json-file 50m 3" ]; then
  OK "backend Docker 日志：json-file 50m×3"
else
  BAD "backend Docker 日志轮转配置异常"
fi
[ -f /etc/logrotate.d/smartdock ] && OK "logrotate 配置存在：/etc/logrotate.d/smartdock" || WARNX "缺少 /etc/logrotate.d/smartdock（非 root 安装或跳过了 --skip-schedule）"
[ -f /etc/cron.d/smartdock-backup ] && OK "每日备份 cron 存在：/etc/cron.d/smartdock-backup" || WARNX "缺少 /etc/cron.d/smartdock-backup"
[ -f /etc/cron.d/smartdock-cleanup ] && OK "每周清理 cron 存在：/etc/cron.d/smartdock-cleanup" || WARNX "缺少 /etc/cron.d/smartdock-cleanup"

section "8/9 OpenSandbox 运行环境"
if sandbox_enabled; then
  if [ -f opensandbox/config.toml ]; then
    cfg_key="$(awk -F'"' '/^api_key = /{print $2; exit}' opensandbox/config.toml 2>/dev/null || true)"
    cfg_ws="$(awk -F'"' '/^allowed_host_paths = /{for(i=2;i<=NF;i+=2) if($i ~ /^\//) print $i}' opensandbox/config.toml 2>/dev/null | head -1 || true)"
    [ "$cfg_key" = "$SMARTDOCK_RUNTIME_SANDBOX_API_KEY" ] && OK "config.toml api_key 与 .env 一致" || BAD "config.toml api_key 与 .env 不一致"
    if [ -n "$cfg_ws" ] && [ -d "$cfg_ws" ]; then OK "config.toml allowed_host_paths 合法：$cfg_ws"; else BAD "config.toml allowed_host_paths 为空或目录不存在：$cfg_ws"; fi
    if [ "$(stat -c '%a' opensandbox/config.toml 2>/dev/null || echo '?')" = "600" ]; then OK "config.toml 权限 600"; else WARNX "config.toml 权限不是 600"; fi
  else
    BAD "缺少 opensandbox/config.toml"
  fi
  if [ -n "${SMARTDOCK_RUNTIME_SANDBOX_IMAGE:-}" ] && [ "${SMARTDOCK_RUNTIME_SANDBOX_IMAGE#sha256:}" != "$SMARTDOCK_RUNTIME_SANDBOX_IMAGE" ]; then
    img_ref="${SMARTDOCK_TOOLS_IMAGE:-smartdock-tools:1.0}"
    img_id="$(docker image inspect -f '{{.Id}}' "$img_ref" 2>/dev/null || true)"
    if [ -n "$img_id" ] && [ "$img_id" = "$SMARTDOCK_RUNTIME_SANDBOX_IMAGE" ]; then OK "工具镜像 digest 与 .env 一致：$img_ref"; else BAD "工具镜像 digest 不一致（env=$SMARTDOCK_RUNTIME_SANDBOX_IMAGE，实际=$img_id）"; fi
  else
    BAD "SMARTDOCK_RUNTIME_SANDBOX_IMAGE 不是 sha256:<64位> digest：${SMARTDOCK_RUNTIME_SANDBOX_IMAGE:-空}"
  fi
  if curl -fsS --max-time 5 http://172.17.0.1:8080/health >/dev/null 2>&1; then OK "OpenSandbox /health 200"; else BAD "OpenSandbox /health 不可达"; fi
  if docker exec smartdock-backend bash -c 'exec 3<>/dev/tcp/172.17.0.1/8080' >/dev/null 2>&1; then OK "backend 容器可达 OpenSandbox（172.17.0.1:8080）"; else BAD "backend 容器无法连接 172.17.0.1:8080"; fi
else
  WARNX "未启用沙箱（SMARTDOCK_RUNTIME_SANDBOX_API_KEY 为空）"
fi

section "9/9 资源"
free_line="$(free -m 2>/dev/null | awk 'NR==2{print "Mem total="$2"MB used="$3"MB available="$7"MB"}')"
[ -n "$free_line" ] && echo "  $free_line"
disk_line="$(df -h "$DEPLOY_DIR" 2>/dev/null | awk 'NR==2{print "磁盘 "$1" 已用 "$3"/"$2" 可用 "$4}')"
[ -n "$disk_line" ] && echo "  $disk_line"
docker stats --no-stream --format '  容器 {{.Name}}: {{.MemUsage}} / {{.CPUPerc}}' \
  smartdock-postgres smartdock-redis smartdock-minio smartdock-backend smartdock-frontend 2>/dev/null || true

echo
echo "=============================================="
echo "验收结果：PASS=$PASS  FAIL=$FAIL  WARN=$WARN"
echo "=============================================="
[ "$FAIL" -eq 0 ]
