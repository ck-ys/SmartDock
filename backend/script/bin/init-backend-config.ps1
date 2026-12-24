#!/usr/bin/env pwsh
# 为全新空库生成外部 YAML 配置（三把随机加密密钥 + 首次开机口令）。
# 用法：在仓库根目录执行 .\backend\script\bin\init-backend-config.ps1，或在 backend 目录执行 .\script\bin\init-backend-config.ps1。
# 已有数据的库不要运行本脚本：请把原来的密钥填进 backend\config\smartdock.yml。
# 可用 $env:SMARTDOCK_CONFIG_FILE 指定另一份路径。

$ErrorActionPreference = 'Stop'

$backendDir = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if ($env:SMARTDOCK_CONFIG_FILE) {
    $configFile = $env:SMARTDOCK_CONFIG_FILE
    if (-not [System.IO.Path]::IsPathRooted($configFile)) {
        $configFile = Join-Path (Get-Location).Path $configFile
    }
    $configFile = [System.IO.Path]::GetFullPath($configFile)
} else {
    $configFile = Join-Path $backendDir 'config\smartdock.yml'
}

if (Test-Path -LiteralPath $configFile) {
    Write-Host "配置已存在，未覆盖：$configFile"
    Write-Host "已有数据的库请沿用原来的密钥；换钥匙步骤见 docs\deploy.md。"
    exit 0
}

function New-RandomBytes([int]$count) {
    $buf = New-Object byte[] $count
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($buf) } finally { $rng.Dispose() }
    return ,$buf
}

function New-RandomBase64([int]$count) {
    $buf = New-RandomBytes $count
    return [Convert]::ToBase64String($buf)
}

function New-RandomHex([int]$count) {
    $buf = New-RandomBytes $count
    return (-join ($buf | ForEach-Object { $_.ToString('x2') }))
}

try {
    do {
        $aiKey = New-RandomBase64 24
        $mcpKey = New-RandomBase64 24
        $kbKey = New-RandomBase64 24
    } while ($aiKey -eq $mcpKey -or $kbKey -eq $aiKey -or $kbKey -eq $mcpKey)
    $bootstrapToken = New-RandomHex 16

    $configDir = Split-Path -Parent $configFile
    if (-not (Test-Path -LiteralPath $configDir)) {
        New-Item -ItemType Directory -Force -Path $configDir | Out-Null
    }

    $content = @"
# 由 backend/script/bin/init-backend-config.ps1 生成（已 gitignore，勿提交）。
smartdock:
  encrypt:
    ai-config-key: $aiKey
    mcp-headers-key: $mcpKey
    kb-credential-key: $kbKey
  bootstrap:
    token: $bootstrapToken
"@ -replace "`r`n", "`n"

    $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
    [System.IO.File]::WriteAllText($configFile, $content, $utf8NoBom)
} catch {
    [Console]::Error.WriteLine("生成配置失败：$($_.Exception.Message)")
    exit 1
}

Write-Host "已生成配置文件：$configFile"
Write-Host "首次开机口令（打开 /bootstrap 时使用）：$bootstrapToken"
Write-Host "下一步：在 backend 目录执行 .\script\bin\start-backend.ps1"
