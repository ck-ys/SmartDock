#!/bin/sh
# 为全新空库生成外部 YAML 配置（三把随机加密密钥 + 首次开机口令）。
# 用法：在仓库根目录或 backend 目录执行 backend/script/bin/init-backend-config.sh
# 已有数据的库不要运行本脚本：请把原来的密钥填进 backend/config/smartdock.yml。
# 可用 SMARTDOCK_CONFIG_FILE 指定另一份路径。
set -eu

BACKEND_DIR=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
CONFIG_FILE="${SMARTDOCK_CONFIG_FILE:-$BACKEND_DIR/config/smartdock.yml}"

if [ -f "$CONFIG_FILE" ]; then
  echo "配置已存在，未覆盖：$CONFIG_FILE" >&2
  echo "已有数据的库请沿用原来的密钥；换钥匙步骤见 docs/deploy.md。" >&2
  exit 0
fi

if ! command -v openssl >/dev/null 2>&1; then
  echo "缺少 openssl，无法生成随机密钥；请安装 openssl 后重试。" >&2
  exit 1
fi

AI_KEY=$(openssl rand -base64 24)
MCP_KEY=$(openssl rand -base64 24)
KB_KEY=$(openssl rand -base64 24)
while [ "$MCP_KEY" = "$AI_KEY" ] || [ "$KB_KEY" = "$AI_KEY" ] || [ "$KB_KEY" = "$MCP_KEY" ]; do
  MCP_KEY=$(openssl rand -base64 24)
  KB_KEY=$(openssl rand -base64 24)
done
BOOTSTRAP_TOKEN=$(openssl rand -hex 16)

umask 077
mkdir -p "$(dirname -- "$CONFIG_FILE")"
cat > "$CONFIG_FILE" <<YAML
# 由 backend/script/bin/init-backend-config.sh 生成（已 gitignore，勿提交）。
smartdock:
  encrypt:
    ai-config-key: $AI_KEY
    mcp-headers-key: $MCP_KEY
    kb-credential-key: $KB_KEY
  bootstrap:
    token: $BOOTSTRAP_TOKEN
YAML
chmod 600 "$CONFIG_FILE"

echo "已生成配置文件：$CONFIG_FILE"
echo "首次开机口令（打开 /bootstrap 时使用）：$BOOTSTRAP_TOKEN"
echo "下一步：在 backend 目录执行 ./script/bin/start-backend.sh"
