#!/bin/sh
# 本机启动后端（8090）：读取 backend/.env（已 gitignore），把里面的变量注入环境后启动 jar。
# 用法：在仓库根目录或 backend 目录执行 backend/script/bin/start-backend.sh
# 可用 SMARTDOCK_ENV_FILE 指定另一份配置文件。
set -eu

BACKEND_DIR=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
ENV_FILE="${SMARTDOCK_ENV_FILE:-$BACKEND_DIR/.env}"

if [ ! -f "$ENV_FILE" ]; then
  echo "缺少配置文件：$ENV_FILE" >&2
  echo "请先执行：cp backend/.env.example backend/.env，并按 README 快速开始第 2 步填入密钥。" >&2
  exit 1
fi

set -a
. "$ENV_FILE"
set +a

: "${SMARTDOCK_AI_CONFIG_KEY:?缺少 SMARTDOCK_AI_CONFIG_KEY（见 $ENV_FILE）}"
: "${SMARTDOCK_MCP_HEADERS_KEY:?缺少 SMARTDOCK_MCP_HEADERS_KEY（见 $ENV_FILE）}"

JAR="$BACKEND_DIR/ruoyi-admin/target/ruoyi-admin.jar"
if [ ! -f "$JAR" ]; then
  echo "缺少 $JAR；请先在 backend 目录执行：mvn clean package -DskipTests" >&2
  exit 1
fi

cd "$BACKEND_DIR"
exec java -Duser.timezone=GMT+8 -jar "$JAR" --server.port=8090 "$@"
