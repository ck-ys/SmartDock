#!/bin/sh
# SmartDock 工具镜像 · 黄金场景上机脚本（给主审在装了 docker 的服务器上用）
# 用最严的一套加固参数（旧版小房间那套，留作对照），起一次性容器跑七条黄金场景（run_golden.py），
# 报告与产物落在这个目录里（bind 挂进容器 /work，容器退出后直接留在宿主机上）。
#
# 用法（镜像名与工作目录都用参数或环境变量传，本脚本不写死任何地址）：
#   ./run-on-host.sh <镜像名> [宿主机工作目录]
#   或：IMAGE=smartdock-tools:1.0 WORK_DIR=/tmp/golden-evidence ./run-on-host.sh
#
# 加固参数是最严的一套（--network none / --read-only / 去能力 / 768m / 1 核 / 128 进程）；
# 沙箱服务默认的墙比这套少（断网、只读根没有；非 root 与去能力靠镜像自带），这里跑过只说明
# 镜像里的工具在更严的条件下也能用。
# --memory-swap 必须与 --memory 相等：只写 --memory 时 Docker 默认还给等量的交换分区，
# 768 MB 的房间实际能用 1536 MB（主审 2026-12-08 在 12 上实测）。
set -eu

IMAGE="${IMAGE:-${1:-}}"
WORK_DIR="${WORK_DIR:-${2:-golden-evidence}}"

if [ -z "$IMAGE" ]; then
  echo "用法：IMAGE=<镜像名> WORK_DIR=<宿主机工作目录> $0 [镜像名] [工作目录]" >&2
  exit 2
fi
if ! command -v docker >/dev/null 2>&1; then
  echo "这台机器没有 docker 命令：黄金场景只能在装了 docker 的服务器上跑。" >&2
  exit 2
fi
docker image inspect "$IMAGE" >/dev/null 2>&1 \
  || { echo "镜像不存在：$IMAGE（先在 deploy/ 目录执行 docker compose --profile tools build tools）" >&2; exit 2; }

# bind 挂载必须用绝对路径
case "$WORK_DIR" in
  /*) ;;
  *)  WORK_DIR="$(cd "$WORK_DIR" 2>/dev/null && pwd || pwd)/$WORK_DIR" ;;
esac
mkdir -p "$WORK_DIR"
# 容器里是 uid 65534（ nobody ），得让它写得进这个目录：root 跑就把目录归它；
# 不是 root 改不了归属，退一步放开写权限（带 sticky 位，同 /tmp 的规矩：谁建的谁才能删）
if ! chown 65534:65534 "$WORK_DIR" 2>/dev/null; then
  chmod 1777 "$WORK_DIR"
fi

# 12 位小写十六进制任务号（与跑脚本的任务号形态一致，只用于容器名）
JOB_ID="$(LC_ALL=C tr -dc 'a-f0-9' </dev/urandom | head -c 12)"
CONTAINER="sd-job-$JOB_ID"

echo "镜像：$IMAGE"
echo "证据目录：$WORK_DIR（容器内 /work）"
echo "容器：$CONTAINER（用完即删）"

# ---- 加固参数：最严的一套（旧版小房间那套，留作对照）----
TS="$(date +%Y%m%d-%H%M%S)"
RAW_LOG="$WORK_DIR/golden-run-$TS.log"
RC=0
docker run --rm --name "$CONTAINER" \
  --label smartdock.sandbox=1 --label smartdock.tools-test=1 \
  --network none --user 65534:65534 --memory 768m --memory-swap 768m --cpus 1 --pids-limit 128 \
  --cap-drop ALL --security-opt no-new-privileges --read-only \
  --tmpfs /tmp:size=64m,mode=1777,noexec --env HOME=/tmp --env TZ=Asia/Shanghai \
  --mount type=bind,src="$WORK_DIR",dst=/work --workdir /work \
  "$IMAGE" python3 /opt/smartdock/scenarios/run_golden.py >"$RAW_LOG" || RC=$?

# 跑批过程（含最后那行 JSON 报告）都落在日志里；报告单抽一份 report.json 便于程序读
cat "$RAW_LOG"
grep -e '^{' "$RAW_LOG" | tail -n 1 >"$WORK_DIR/golden-report-$TS.json" || true

echo "-----"
echo "跑批日志：$RAW_LOG"
echo "报告副本：$WORK_DIR/golden-report-$TS.json（一行 JSON）"
echo "逐条产物：$WORK_DIR/golden/out/<场景>/"
echo "退出码：$RC（0 = 七条全过；1 = 有失败，失败现场保留在 $WORK_DIR/golden/work/<场景>/）"
exit "$RC"
