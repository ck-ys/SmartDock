#!/usr/bin/env bash
# 打正式交付包（等价于 deploy/scripts/package.ps1）
# 用法：cd deploy && bash scripts/package.sh [版本标签]
# 产物：deploy/release/smartdock-<Tag>.tar.gz + .md5
set -euo pipefail

cd "$(dirname "$0")/.."
DEPLOY="$(pwd)"
ROOT="$(cd .. && pwd)"
TAG="${1:-$(date +%Y%m%d)}"
OUT="$DEPLOY/release/smartdock-$TAG"

echo "→ 1/4 构建后端（跳过测试；要跑测试去掉 -DskipTests）"
mvn -f "$ROOT/backend/pom.xml" -q -P dev clean package -DskipTests

echo "→ 2/4 构建前端"
npm --prefix "$ROOT/frontend" install --no-audit --no-fund
npm --prefix "$ROOT/frontend" run build:prod

echo "→ 3/4 组装 $OUT"
rm -rf "$OUT"
mkdir -p "$OUT/deploy"
rsync -a \
  --exclude '/data/' --exclude '/logs/' --exclude '/backups/' --exclude '/release/' --exclude '/update/' --exclude '/state/' \
  --exclude '/.env' --exclude '/local-sandbox.env' \
  --exclude '/opensandbox/config.toml' --exclude '/opensandbox/config.local.toml' \
  --exclude '__pycache__/' --exclude '*.pyc' \
  "$ROOT/deploy/" "$OUT/deploy/"
mkdir -p "$OUT/backend/ruoyi-admin/target" "$OUT/frontend" "$OUT/backend/script"
cp "$ROOT/backend/ruoyi-admin/target/ruoyi-admin.jar" "$OUT/backend/ruoyi-admin/target/"
cp -r "$ROOT/frontend/dist" "$OUT/frontend/dist"
rsync -a "$ROOT/backend/script/sql/" "$OUT/backend/script/sql/"

# 文本文件统一 LF（只处理文本扩展名）
find "$OUT/deploy" "$OUT/backend/script/sql" -type f \( \
  -name '*.sh' -o -name '*.ps1' -o -name '*.yml' -o -name '*.yaml' -o -name '*.conf' -o \
  -name '*.sql' -o -name '*.md' -o -name '*.txt' -o -name '*.json' -o -name '*.toml' -o \
  -name '*.example' -o -name '*.py' -o -name '*.ini' -o -name '*.cfg' -o -name '*.properties' -o \
  -name '*.html' -o -name '*.css' -o -name '*.js' -o -name '*.mjs' -o -name 'Dockerfile' \
  -o -name 'logrotate-smartdock' \) -print0 | xargs -0 -r sed -i 's/\r$//'

# 迁移清单
MIG_DIR="$OUT/backend/script/sql/migration"
if [ -d "$MIG_DIR" ]; then
  find "$MIG_DIR" -maxdepth 1 -type f -name '*.sql' -printf '%f\n' | LC_ALL=C sort > "$OUT/migrations.txt"
else
  : > "$OUT/migrations.txt"
fi

COMMIT="$(git -C "$ROOT" rev-parse HEAD)"
BRANCH="$(git -C "$ROOT" rev-parse --abbrev-ref HEAD)"
DIRTY="false"; [ -n "$(git -C "$ROOT" status --porcelain)" ] && DIRTY="true"
BUILT_AT="$(date -Iseconds)"
JAR_OUT="$OUT/backend/ruoyi-admin/target/ruoyi-admin.jar"
JAR_MD5="$(md5sum "$JAR_OUT" | awk '{print $1}')"
JAR_SIZE="$(stat -c '%s' "$JAR_OUT")"
INDEX_MD5="$(md5sum "$OUT/frontend/dist/index.html" | awk '{print $1}')"
DIST_FILES="$(find "$OUT/frontend/dist" -type f | wc -l | tr -d ' ')"
MIG_JSON="$(sed 's/.*/"&"/' "$OUT/migrations.txt" | paste -sd, - || true)"
cat > "$OUT/manifest.json" <<EOF
{
  "schemaVersion": 1,
  "product": "smartdock",
  "tag": "$TAG",
  "commit": "$COMMIT",
  "branch": "$BRANCH",
  "dirty": $DIRTY,
  "builtAt": "$BUILT_AT",
  "buildProfile": "dev",
  "jar": {
    "path": "backend/ruoyi-admin/target/ruoyi-admin.jar",
    "md5": "$JAR_MD5",
    "size": $JAR_SIZE
  },
  "frontend": {
    "path": "frontend/dist",
    "indexMd5": "$INDEX_MD5",
    "fileCount": $DIST_FILES
  },
  "migrations": [$MIG_JSON],
  "migrationsFile": "migrations.txt",
  "md5File": "MANIFEST.md5"
}
EOF

# 全包 MANIFEST.md5（md5sum -c 兼容；不包含自身）
(
  cd "$OUT"
  find . -type f ! -name MANIFEST.md5 -print0 | LC_ALL=C sort -z | xargs -0 md5sum > MANIFEST.md5
)

echo "→ 4/4 打包 tar.gz"
(cd "$DEPLOY/release" && tar -czf "smartdock-$TAG.tar.gz" "smartdock-$TAG" && md5sum "smartdock-$TAG.tar.gz" > "smartdock-$TAG.tar.gz.md5")
echo "✓ 交付包：$DEPLOY/release/smartdock-$TAG.tar.gz"
echo "  manifest：tag=$TAG commit=$COMMIT dirty=$DIRTY"
echo "  服务器首装：mkdir -p /opt/smartdock && tar -xzf smartdock-$TAG.tar.gz -C /opt/smartdock --strip-components=1"
echo "              cd /opt/smartdock/deploy && bash scripts/install.sh --public-url http://<公网IP>"
