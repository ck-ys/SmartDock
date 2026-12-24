#!/usr/bin/env bash
# 一键启动 SmartDock（首次自动建库：postgres 首次初始化时按序执行 deploy/sql/initdb/*.sql，默认跳过 05 演示数据）
# 用法：cd deploy && cp .env.example .env && 改密码与加密密钥（AI / MCP 必填，外接知识库另配第三把）&& ./scripts/deploy.sh
set -euo pipefail

cd "$(dirname "$0")/.."

if [ ! -f .env ]; then
  echo "✗ 缺少 deploy/.env —— 先执行：cp .env.example .env 并填好密码与加密钥匙" >&2
  exit 1
fi

# 两把钥匙必须非空且不同（EncryptKeyStartupRunner 会拒绝启动，提前拦住比等容器崩更快）
set -a; . ./.env; set +a
if [ -z "${SMARTDOCK_AI_CONFIG_KEY:-}" ] || [ -z "${SMARTDOCK_MCP_HEADERS_KEY:-}" ]; then
  echo "✗ .env 里 SMARTDOCK_AI_CONFIG_KEY / SMARTDOCK_MCP_HEADERS_KEY 不能为空" >&2
  echo "  生成：openssl rand -base64 24（各生成一次，两把必须不同）" >&2
  exit 1
fi
if [ "$SMARTDOCK_AI_CONFIG_KEY" = "$SMARTDOCK_MCP_HEADERS_KEY" ]; then
  echo "✗ AI / MCP 两把钥匙不能相同" >&2
  exit 1
fi
# 第三把（外接知识库凭据加密）可选：配了就必须与上面两把不同；未配时保存外接知识库连接会被后端拒绝
if [ -n "${SMARTDOCK_KB_CREDENTIAL_KEY:-}" ]; then
  if [ "$SMARTDOCK_KB_CREDENTIAL_KEY" = "$SMARTDOCK_AI_CONFIG_KEY" ] || [ "$SMARTDOCK_KB_CREDENTIAL_KEY" = "$SMARTDOCK_MCP_HEADERS_KEY" ]; then
    echo "✗ SMARTDOCK_KB_CREDENTIAL_KEY 不能与前两把钥匙相同（生成：openssl rand -base64 24）" >&2
    exit 1
  fi
fi
# 首启口令：全新库建第一个负责人要用；老库升级（已有账号）留空不影响启动
if [ -z "${SMARTDOCK_BOOTSTRAP_TOKEN:-}" ]; then
  echo "⚠ 未设置 SMARTDOCK_BOOTSTRAP_TOKEN：全新库将无法创建第一个负责人（老库已有账号可忽略）" >&2
  echo "  生成：openssl rand -hex 16，填进 .env 后重跑本脚本" >&2
elif [ "${#SMARTDOCK_BOOTSTRAP_TOKEN}" -lt 16 ]; then
  echo "✗ SMARTDOCK_BOOTSTRAP_TOKEN 至少 16 位（生成：openssl rand -hex 16）" >&2
  exit 1
fi

command -v docker >/dev/null || { echo "✗ 未安装 docker（见 INSTALL.md 第一步）" >&2; exit 1; }
docker compose version >/dev/null 2>&1 || { echo "✗ 缺少 docker compose 插件（docker-compose-plugin）" >&2; exit 1; }

mkdir -p data/postgres data/redis data/minio logs/backend logs/nginx backups

# 构建产物检查：backend jar / frontend dist 不存在时提示先构建
if [ ! -f ../backend/ruoyi-admin/target/ruoyi-admin.jar ]; then
  echo "✗ 缺少 backend/ruoyi-admin/target/ruoyi-admin.jar —— 先执行 ./scripts/package.sh" >&2
  exit 1
fi
if [ ! -f ../frontend/dist/index.html ]; then
  echo "✗ 缺少 frontend/dist —— 先执行 ./scripts/package.sh" >&2
  exit 1
fi

echo "→ 构建并启动容器（首次较慢）…"
docker compose up -d --build

echo "→ 等待 backend 健康（最长 120s）…"
for i in $(seq 1 40); do
  if docker compose ps --format '{{.Service}} {{.State}}' | grep -q '^backend running'; then
    # 容器 running 不等于 Spring 就绪，探测端口
    if docker compose exec -T backend bash -c 'exec 3<>/dev/tcp/127.0.0.1/8080' 2>/dev/null; then
      echo "✓ backend 已就绪"
      break
    fi
  fi
  sleep 3
  if [ "$i" = 40 ]; then
    echo "⚠ backend 120s 内未就绪，看日志：docker compose logs -f backend" >&2
  fi
done

PORT="$(grep -E '^HTTP_PORT=' .env | cut -d= -f2)"
PORT="${PORT:-80}"
echo
echo "✓ 完成。访问 http://<服务器IP>:${PORT}/"
echo "  首次安装（全新库）：打开 http://<服务器IP>:${PORT}/bootstrap，用 .env 里的 SMARTDOCK_BOOTSTRAP_TOKEN 建第一个负责人（owner）"
echo "  老库升级（已有账号）：直接登录；需要演示数据时见 docker-compose.yml 文件头的手工加载命令"
echo "  日志：docker compose logs -f backend / frontend"
