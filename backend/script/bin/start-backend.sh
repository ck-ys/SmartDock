#!/bin/sh
# 本机/可信服务器启动后端（8090）：自动加载 gitignored 的 backend/config/smartdock.yml。
# 没有该文件时仍兼容环境变量 SMARTDOCK_AI_CONFIG_KEY / SMARTDOCK_MCP_HEADERS_KEY。
# 可用 SMARTDOCK_CONFIG_FILE 指定另一份 YAML（相对 backend/ 或绝对路径）。
set -eu

BACKEND_DIR=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
CONFIG_FILE="${SMARTDOCK_CONFIG_FILE:-./config/smartdock.yml}"
JAR="$BACKEND_DIR/ruoyi-admin/target/ruoyi-admin.jar"

if [ ! -f "$JAR" ]; then
  echo "缺少 $JAR；请先在 backend 目录执行：mvn clean package -DskipTests" >&2
  exit 1
fi

cd "$BACKEND_DIR"

if [ -f "$CONFIG_FILE" ]; then
  set -- "--spring.config.additional-location=optional:file:$CONFIG_FILE" "$@"
elif [ -z "${SMARTDOCK_AI_CONFIG_KEY:-}" ] || [ -z "${SMARTDOCK_MCP_HEADERS_KEY:-}" ]; then
  echo "缺少配置文件：$BACKEND_DIR/config/smartdock.yml" >&2
  echo "请先在 backend 目录执行 ./script/bin/init-backend-config.sh 生成配置（已有密钥见 backend/config.example.yml）；" >&2
  echo "或设置环境变量 SMARTDOCK_AI_CONFIG_KEY / SMARTDOCK_MCP_HEADERS_KEY 后重试。" >&2
  exit 1
fi

# 中文文件名与本地编码（D14）：JVM 参数与 locale 缺一不可，否则中文路径会 InvalidPathException
export LANG=C.UTF-8
export LC_ALL=C.UTF-8

exec java -Duser.timezone=GMT+8 -Dfile.encoding=UTF-8 -Dsun.jnu.encoding=UTF-8 -jar "$JAR" --server.port=8090 "$@"
