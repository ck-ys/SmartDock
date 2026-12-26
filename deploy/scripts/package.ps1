# Windows 下打正式交付包（等价于 scripts/package.sh）
# 用法：powershell -ExecutionPolicy Bypass -File deploy\scripts\package.ps1 -Tag 20261224
#   可选 -SkipBuild 复用现有 backend jar / frontend dist（仍重新组包与生成清单）。
# 产物：deploy\release\smartdock-<Tag>.tar.gz + .md5
# 包内：deploy/（已剔除 .env/本地沙箱密钥/运行数据）、backend/ruoyi-admin/target/ruoyi-admin.jar、
#       backend/script/sql/、frontend/dist/、manifest.json、migrations.txt、MANIFEST.md5。
param(
  [string]$Tag = (Get-Date -Format 'yyyyMMdd'),
  [switch]$SkipBuild
)
$ErrorActionPreference = 'Stop'

function Get-Md5Hex([string]$Path) {
  $md5 = [System.Security.Cryptography.MD5]::Create()
  $fs = [System.IO.File]::OpenRead($Path)
  try { $hash = $md5.ComputeHash($fs) } finally { $fs.Dispose(); $md5.Dispose() }
  return (-join ($hash | ForEach-Object { $_.ToString('x2') }))
}

function Write-Utf8NoBomLf([string]$Path, [string]$Text) {
  $dir = Split-Path -Path $Path -Parent
  if ($dir -and -not (Test-Path $dir)) { New-Item -ItemType Directory -Path $dir -Force | Out-Null }
  $lf = $Text -replace "`r`n", "`n" -replace "`r", "`n"
  [System.IO.File]::WriteAllText($Path, $lf, (New-Object System.Text.UTF8Encoding($false)))
}

$deploy = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$root = (Resolve-Path (Join-Path $deploy '..')).Path
$out = Join-Path $deploy "release\smartdock-$Tag"

if (-not $SkipBuild) {
  Write-Host '→ 1/4 构建后端（JDK21 + Maven；本机可用 .workshop\tmp\package-backend.ps1）'
  if (Test-Path (Join-Path $root '.workshop\tmp\package-backend.ps1')) {
    & powershell -ExecutionPolicy Bypass -File (Join-Path $root '.workshop\tmp\package-backend.ps1')
    if ($LASTEXITCODE -ne 0) { throw "后端构建失败（exit $LASTEXITCODE）" }
  } else {
    Push-Location (Join-Path $root 'backend')
    try { & mvn -q -P dev -DskipTests clean package -pl ruoyi-admin -am } finally { Pop-Location }
    if ($LASTEXITCODE -ne 0) { throw "后端构建失败（exit $LASTEXITCODE）" }
  }

  Write-Host '→ 2/4 构建前端（npm run build:prod）'
  Push-Location (Join-Path $root 'frontend')
  try {
    & npm install --no-audit --no-fund
    if ($LASTEXITCODE -ne 0) { throw "npm install 失败（exit $LASTEXITCODE）" }
    & npm run build:prod
    if ($LASTEXITCODE -ne 0) { throw "前端构建失败（exit $LASTEXITCODE）" }
  } finally { Pop-Location }
} else {
  Write-Host '→ 1-2/4 跳过构建，复用现有 jar / frontend dist'
}

$jar = Join-Path $root 'backend\ruoyi-admin\target\ruoyi-admin.jar'
$dist = Join-Path $root 'frontend\dist'
$sqlDir = Join-Path $root 'backend\script\sql'
if (-not (Test-Path $jar)) { throw "缺少 $jar" }
if (-not (Test-Path (Join-Path $dist 'index.html'))) { throw "缺少 frontend/dist/index.html" }
if (-not (Test-Path $sqlDir)) { throw "缺少 backend/script/sql" }

Write-Host "→ 3/4 组装 $out"
if (Test-Path $out) { Remove-Item $out -Recurse -Force }
New-Item -ItemType Directory -Path $out -Force | Out-Null

# 复制 deploy/：跳过运行数据与本地密钥（绝不进包）
$srcDeploy = $deploy
$dstDeploy = Join-Path $out 'deploy'
New-Item -ItemType Directory -Path $dstDeploy -Force | Out-Null
$skipPrefix = '^(data|logs|backups|release|update|state)(/|$)'
$skipFiles = @('.env', 'local-sandbox.env', 'opensandbox/config.toml', 'opensandbox/config.local.toml')
Get-ChildItem -LiteralPath $srcDeploy -Recurse -Force -File | ForEach-Object {
  $rel = $_.FullName.Substring($srcDeploy.Length).TrimStart('\', '/') -replace '\\', '/'
  if ($rel -match $skipPrefix) { return }
  if ($skipFiles -contains $rel) { return }
  if ($rel -match '(^|/)__pycache__/|\.pyc$') { return }
  $target = Join-Path $dstDeploy ($rel -replace '/', '\')
  $parent = Split-Path -Path $target -Parent
  if (-not (Test-Path $parent)) { New-Item -ItemType Directory -Path $parent -Force | Out-Null }
  Copy-Item -LiteralPath $_.FullName -Destination $target -Force
}

New-Item -ItemType Directory -Path (Join-Path $out 'backend\ruoyi-admin\target') -Force | Out-Null
Copy-Item -LiteralPath $jar -Destination (Join-Path $out 'backend\ruoyi-admin\target\ruoyi-admin.jar') -Force
New-Item -ItemType Directory -Path (Join-Path $out 'frontend') -Force | Out-Null
Copy-Item -LiteralPath $dist -Destination (Join-Path $out 'frontend\dist') -Recurse -Force
New-Item -ItemType Directory -Path (Join-Path $out 'backend\script') -Force | Out-Null
Copy-Item -LiteralPath $sqlDir -Destination (Join-Path $out 'backend\script\sql') -Recurse -Force

# 文本文件统一 LF（只处理文本扩展名；含 NUL 的二进制跳过）
$textExt = @('.sh','.ps1','.yml','.yaml','.conf','.sql','.md','.txt','.json','.toml','.example','.py','.ini','.cfg','.properties','.html','.css','.js','.mjs','.bat','.cmd','.env')
$textNames = @('Dockerfile','.gitignore','.dockerignore','whitelist.txt','logrotate-smartdock')
Get-ChildItem -LiteralPath $out -Recurse -Force -File | ForEach-Object {
  $ext = $_.Extension.ToLowerInvariant()
  if (-not ($textExt -contains $ext -or $textNames -contains $_.Name)) { return }
  $bytes = [System.IO.File]::ReadAllBytes($_.FullName)
  if ([Array]::IndexOf($bytes, [byte]0) -ge 0) { return }
  $text = [System.Text.Encoding]::UTF8.GetString($bytes)
  if ($text.Contains("`r")) {
    Write-Utf8NoBomLf $_.FullName $text
  }
}
Write-Host '    文本行尾已规范为 LF'

# 迁移清单
$migDir = Join-Path $out 'backend\script\sql\migration'
$migrations = @()
if (Test-Path $migDir) {
  $migrations = @(Get-ChildItem -LiteralPath $migDir -File -Filter '*.sql' | Sort-Object Name | ForEach-Object { $_.Name })
}
Write-Utf8NoBomLf (Join-Path $out 'migrations.txt') (($migrations -join "`n") + "`n")

# git 元信息（commit 固定记录；dirty=true 表示包含未提交工作区改动，构建日志会写明）
$commit = (& git -C $root rev-parse HEAD).Trim()
$branch = (& git -C $root rev-parse --abbrev-ref HEAD).Trim()
$gitStatus = ((& git -C $root status --porcelain) -join "`n")
$dirty = $gitStatus.Trim().Length -gt 0
$builtAt = (Get-Date).ToString('yyyy-MM-ddTHH:mm:sszzz')

$jarOut = Join-Path $out 'backend\ruoyi-admin\target\ruoyi-admin.jar'
$distOut = Join-Path $out 'frontend\dist'
$distFiles = @(Get-ChildItem -LiteralPath $distOut -Recurse -Force -File)
$indexMd5 = Get-Md5Hex (Join-Path $distOut 'index.html')
$manifestObj = [ordered]@{
  schemaVersion = 1
  product = 'smartdock'
  tag = $Tag
  commit = $commit
  branch = $branch
  dirty = $dirty
  builtAt = $builtAt
  buildProfile = 'dev'
  jar = [ordered]@{
    path = 'backend/ruoyi-admin/target/ruoyi-admin.jar'
    md5 = (Get-Md5Hex $jarOut)
    size = (Get-Item $jarOut).Length
  }
  frontend = [ordered]@{
    path = 'frontend/dist'
    indexMd5 = $indexMd5
    fileCount = $distFiles.Count
  }
  migrations = $migrations
  migrationsFile = 'migrations.txt'
  md5File = 'MANIFEST.md5'
}
$manifestJson = ($manifestObj | ConvertTo-Json -Depth 6)
Write-Utf8NoBomLf (Join-Path $out 'manifest.json') ($manifestJson + "`n")

# 全包 MANIFEST.md5（md5sum -c 兼容；不包含 MANIFEST.md5 自身）
$lines = New-Object System.Collections.Generic.List[string]
Get-ChildItem -LiteralPath $out -Recurse -Force -File | Sort-Object FullName | ForEach-Object {
  $rel = $_.FullName.Substring($out.Length).TrimStart('\', '/') -replace '\\', '/'
  if ($rel -eq 'MANIFEST.md5') { return }
  $lines.Add((Get-Md5Hex $_.FullName) + '  ' + $rel)
}
Write-Utf8NoBomLf (Join-Path $out 'MANIFEST.md5') (($lines -join "`n") + "`n")

Write-Host '→ 4/4 打包 tar.gz'
$tar = Join-Path $deploy "release\smartdock-$Tag.tar.gz"
Push-Location (Join-Path $deploy 'release')
try { & tar -czf "smartdock-$Tag.tar.gz" "smartdock-$Tag" } finally { Pop-Location }
if ($LASTEXITCODE -ne 0) { throw "tar 打包失败（exit $LASTEXITCODE）" }
$tarMd5 = Get-Md5Hex $tar
Write-Utf8NoBomLf ($tar + '.md5') ("$tarMd5  smartdock-$Tag.tar.gz`n")

Write-Host "✓ 交付包：$tar"
Write-Host "  md5：$tarMd5"
Write-Host "  manifest：tag=$Tag commit=$commit dirty=$dirty"
Write-Host "  服务器首装（以 /opt/smartdock 为目标目录）："
Write-Host "    mkdir -p /opt/smartdock && tar -xzf smartdock-$Tag.tar.gz -C /opt/smartdock --strip-components=1"
Write-Host "    cd /opt/smartdock/deploy && bash scripts/install.sh --public-url http://<公网IP>"
