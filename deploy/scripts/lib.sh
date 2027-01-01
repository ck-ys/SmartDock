#!/usr/bin/env bash
# SmartDock 部署脚本共用函数（被 deploy/scripts/*.sh 引用，不单独执行）
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
DEPLOY_DIR="${DEPLOY_DIR:-$(cd "$SCRIPT_DIR/.." && pwd)}"
ROOT_DIR="${ROOT_DIR:-$(cd "$DEPLOY_DIR/.." && pwd)}"
ENV_FILE="${ENV_FILE:-$DEPLOY_DIR/.env}"

log()  { printf '[%s] %s\n' "$(date '+%Y-%m-%d %H:%M:%S')" "$*" >&2; }
warn() { printf '[%s] WARN: %s\n' "$(date '+%Y-%m-%d %H:%M:%S')" "$*" >&2; }
die()  { printf '[%s] ERROR: %s\n' "$(date '+%Y-%m-%d %H:%M:%S')" "$*" >&2; exit 1; }

require_cmd() {
  command -v "$1" >/dev/null 2>&1 || die "缺少命令：$1"
}

require_docker() {
  require_cmd docker
  docker info >/dev/null 2>&1 || die "Docker 未运行或当前用户无权访问 Docker"
  docker compose version >/dev/null 2>&1 || die "缺少 Docker Compose v2 插件（docker compose）"
}

load_env() {
  [ -f "$ENV_FILE" ] || die "缺少 $ENV_FILE；先运行 ./scripts/install.sh 或 cp .env.example .env 并配置"
  set -a
  # shellcheck disable=SC1090
  . "$ENV_FILE"
  set +a
  HTTP_PORT="${HTTP_PORT:-80}"
}

# 用原子替换更新 .env 中的 KEY=VALUE（删掉旧值/新增键都安全；值不要含换行）
set_env_value() {
  local key="$1" value="$2" file="${3:-$ENV_FILE}"
  local tmp="${file}.tmp.$$"
  if grep -q "^${key}=" "$file" 2>/dev/null; then
    awk -v k="$key" -v v="$value" 'BEGIN{FS=OFS="="} $1==k {print k "=" v; next} {print}' "$file" > "$tmp"
    mv "$tmp" "$file"
  else
    printf '%s=%s\n' "$key" "$value" >> "$file"
  fi
  chmod 600 "$file" 2>/dev/null || true
}

# 首装、升级和回滚共用只读目录锁。预检失败时不创建锁文件或 state/。
lock_release() {
  require_cmd flock
  require_cmd python3
  exec 8<"$DEPLOY_DIR"
  flock -n 8 || die "已有安装、升级或回滚任务在运行"

  # 回滚允许目标文件丢失，但必须能整份换回，不能等还原数据库后才发现目录占位。
  local target
  for target in "$ROOT_DIR"/{manifest.json,migrations.txt,MANIFEST.md5} \
      state/{installed-manifest.json,applied-migrations.txt,migration-receipt.json,upgrade-pending}; do
    if [ -L "$target" ] || { [ -e "$target" ] && [ ! -f "$target" ]; }; then
      die "版本或迁移记录的目标路径异常：$target"
    fi
  done
}

prepare_release() {
  python3 -I -X utf8 "$SCRIPT_DIR/migration_state.py" "$@"
}

# 数据库操作成功后才发布暂存记录。每个文件都整份替换，中断时保留 upgrade-pending。
publish_release() {
  local dir="$1" file
  if [ "${2:-}" != install ]; then
    for file in manifest.json migrations.txt MANIFEST.md5; do
      mv -fT "$dir/$file" "$ROOT_DIR/$file"
    done
  fi
  for file in installed-manifest.json applied-migrations.txt migration-receipt.json; do
    mv -fT "$dir/$file" "state/$file"
  done
}

# 统一带 cloud-sandbox override（文件存在时）执行 compose；工作目录固定在 deploy/
compose() {
  local files=(-f docker-compose.yml)
  [ -f "$DEPLOY_DIR/docker-compose.cloud-sandbox.yml" ] && files+=(-f docker-compose.cloud-sandbox.yml)
  (cd "$DEPLOY_DIR" && docker compose "${files[@]}" "$@")
}

container_state() {
  docker inspect -f '{{.State.Status}}' "$1" 2>/dev/null || echo missing
}

container_health() {
  docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$1" 2>/dev/null || echo missing
}

# 等容器进入 running（无 healthcheck）或 healthy（有 healthcheck）；超时返回 1
wait_healthy() {
  local name="$1" timeout="${2:-180}" waited=0
  while [ "$waited" -lt "$timeout" ]; do
    local st
    st="$(container_health "$name")"
    case "$st" in
      healthy|running) echo "$st"; return 0 ;;
      exited|dead) echo "$st"; return 1 ;;
    esac
    sleep 2
    waited=$((waited + 2))
  done
  echo "timeout"
  return 1
}

# 等 URL 返回 2xx 且响应包含指定文本（默认只要求 2xx）
wait_http() {
  local url="$1" pattern="${2:-}" timeout="${3:-180}" waited=0 out
  while [ "$waited" -lt "$timeout" ]; do
    if out="$(curl -fsS --max-time 5 "$url" 2>/dev/null)"; then
      if [ -z "$pattern" ] || grep -q -- "$pattern" <<< "$out"; then
        return 0
      fi
    fi
    sleep 2
    waited=$((waited + 2))
  done
  return 1
}

truthy() {
  case "${1:-}" in
    1|true|TRUE|yes|YES|on|ON) return 0 ;;
    *) return 1 ;;
  esac
}

sandbox_enabled() {
  [ -n "${SMARTDOCK_RUNTIME_SANDBOX_API_KEY:-}" ]
}
