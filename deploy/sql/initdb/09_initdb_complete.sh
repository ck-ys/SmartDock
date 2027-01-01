#!/bin/sh
# SmartDock 首装完成标志：官方 PostgreSQL 入口按文件名序执行完 00..08 之后才会跑到这里。
# 只写 PGDATA 下的标志文件，不写任何业务表；install.sh 用 docker exec test -f 确认后才发布执行凭据。
if [ -z "${PGDATA:-}" ]; then
  echo "09_initdb_complete.sh: PGDATA 未设置，无法写入首装完成标志" >&2
  exit 1
fi
printf 'smartdock-initdb-complete\n' > "$PGDATA/smartdock-initdb-complete"
