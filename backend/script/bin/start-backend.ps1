#!/usr/bin/env pwsh
# 本机/可信服务器启动后端（默认 8090，可用 SMARTDOCK_SERVER_PORT 覆盖）：自动加载 gitignored 的 backend\config\smartdock.yml。
# 没有该文件时仍兼容环境变量 SMARTDOCK_AI_CONFIG_KEY / SMARTDOCK_MCP_HEADERS_KEY。
# 可用 $env:SMARTDOCK_CONFIG_FILE 指定另一份 YAML（相对路径按 backend 目录解析）。
# 命令行已带 --server.port 时不再追加默认端口参数。

$ErrorActionPreference = 'Stop'

$backendDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$jar = Join-Path $backendDir 'ruoyi-admin\target\ruoyi-admin.jar'

if (-not (Test-Path -LiteralPath $jar)) {
    [Console]::Error.WriteLine("缺少 $jar；请先在 backend 目录执行：mvn clean package -DskipTests")
    exit 1
}

if ($env:SMARTDOCK_CONFIG_FILE) {
    $configArg = $env:SMARTDOCK_CONFIG_FILE
} else {
    $configArg = '.\config\smartdock.yml'
}
$configPath = $configArg
if (-not [System.IO.Path]::IsPathRooted($configPath)) {
    $configPath = Join-Path $backendDir $configPath
}
$configPath = [System.IO.Path]::GetFullPath($configPath)
$hasConfig = Test-Path -LiteralPath $configPath

if (-not $hasConfig -and (-not $env:SMARTDOCK_AI_CONFIG_KEY -or -not $env:SMARTDOCK_MCP_HEADERS_KEY)) {
    $lines = @(
        "缺少配置文件：$configPath",
        "请先在 backend 目录执行 .\script\bin\init-backend-config.ps1 生成配置（已有密钥见 backend\config.example.yml）；",
        "或设置环境变量 SMARTDOCK_AI_CONFIG_KEY / SMARTDOCK_MCP_HEADERS_KEY 后重试。"
    )
    [Console]::Error.WriteLine(($lines -join [Environment]::NewLine))
    exit 1
}

if (-not (Get-Command java -ErrorAction SilentlyContinue)) {
    [Console]::Error.WriteLine("找不到 java，请先安装 JDK 21 并加入 PATH。")
    exit 1
}

$port = '8090'
if ($env:SMARTDOCK_SERVER_PORT) {
    $port = $env:SMARTDOCK_SERVER_PORT
}
$hasPortArg = $false
foreach ($arg in $args) {
    if ($arg -like '--server.port=*' -or $arg -eq '--server.port') {
        $hasPortArg = $true
    }
}

Push-Location $backendDir
try {
    $javaArgs = @('-Duser.timezone=GMT+8', '-Dfile.encoding=UTF-8', '-Dsun.jnu.encoding=UTF-8', '-jar', $jar)
    if (-not $hasPortArg) {
        $javaArgs += "--server.port=$port"
    }
    if ($hasConfig) {
        $uriPath = ($configArg -replace '\\', '/')
        $javaArgs += "--spring.config.additional-location=optional:file:$uriPath"
    }
    $javaArgs += $args
    & java @javaArgs
    exit $LASTEXITCODE
} finally {
    Pop-Location
}
