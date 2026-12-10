<#
SmartDock verification gate.

Runs, in order and stops at the first failure:
  1. backend local group tests (Maven, ruoyi-admin + dependencies)
  2. frontend vitest suite
  3. frontend production build
  4. document converter unit tests (Python, no network / no LibreOffice needed)

Usage:
  powershell -ExecutionPolicy Bypass -File .\verify.ps1
  powershell -ExecutionPolicy Bypass -File .\verify.ps1 -JavaHome 'C:\Program Files\Java\jdk-21' -Mvn 'C:\tools\maven\bin\mvn.cmd'
  powershell -ExecutionPolicy Bypass -File .\verify.ps1 -SkipBackend
  powershell -ExecutionPolicy Bypass -File .\verify.ps1 -IncludeRedteam

Notes:
  - JAVA_HOME must point to JDK 21. If it is not set, the script looks for jdk-21*
    under the usual Program Files locations.
  - Maven settings / local repository are NOT hard-coded. Set MAVEN_OPTS or pass
    -Settings / -Repo if your environment needs them.
  - The RedteamCore8Test group needs database overrides; it is excluded by default.
#>
param(
    [string]$JavaHome = $env:JAVA_HOME,
    [string]$Mvn = '',
    [string]$Settings = '',
    [string]$Repo = '',
    [switch]$IncludeRedteam,
    [switch]$SkipBackend,
    [switch]$SkipFrontend,
    [switch]$SkipConverter
)

$ErrorActionPreference = 'Stop'
$Root = $PSScriptRoot
if (-not $Root) { $Root = (Get-Location).Path }

function Fail([string]$Message) {
    Write-Host ""
    Write-Host "[FAIL] $Message" -ForegroundColor Red
    exit 1
}

function Run-Step([string]$Label, [scriptblock]$Body) {
    Write-Host ""
    Write-Host "== $Label ==" -ForegroundColor Cyan
    & $Body
    if ($LASTEXITCODE -ne 0) {
        Fail "$Label (exit $LASTEXITCODE)"
    }
}

function Resolve-JavaHome {
    if ($JavaHome -and (Test-Path (Join-Path $JavaHome 'bin\java.exe'))) {
        return $JavaHome
    }
    $bases = @('C:\Program Files\Java', 'D:\Program Files\Java')
    foreach ($base in $bases) {
        if (-not (Test-Path $base)) { continue }
        $hit = Get-ChildItem -Path $base -Directory -Filter 'jdk-21*' -ErrorAction SilentlyContinue |
            Sort-Object Name -Descending | Select-Object -First 1
        if ($hit) { return $hit.FullName }
    }
    return ''
}

function Resolve-Mvn {
    if ($Mvn) { return $Mvn }
    $cmd = Get-Command mvn.cmd -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    $cmd = Get-Command mvn -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    return ''
}

$resolvedJava = Resolve-JavaHome
if (-not $resolvedJava) {
    Fail "JDK 21 not found. Set JAVA_HOME or pass -JavaHome."
}
$env:JAVA_HOME = $resolvedJava
$env:PATH = "$resolvedJava\bin;$env:PATH"
Write-Host "Java:  $resolvedJava"

if (-not $SkipBackend) {
    $resolvedMvn = Resolve-Mvn
    if (-not $resolvedMvn) {
        Fail "Maven not found. Add mvn.cmd to PATH or pass -Mvn."
    }
    Write-Host "Maven: $resolvedMvn"
    $backendArgs = @('-DskipTests=false', '-Dsurefire.groups=local')
    if (-not $IncludeRedteam) {
        $backendArgs += '-Dsurefire.excludes=**/RedteamCore8Test.java'
    }
    if ($Settings) { $backendArgs = @('-s', $Settings) + $backendArgs }
    if ($Repo) { $backendArgs = @("-Dmaven.repo.local=$Repo") + $backendArgs }
    $backendArgs += @('-pl', 'ruoyi-admin', '-am', 'test')

    Push-Location (Join-Path $Root 'backend')
    try {
        Run-Step 'Backend local tests' { & $resolvedMvn @backendArgs }
    } finally {
        Pop-Location
    }
}

if (-not $SkipFrontend) {
    Push-Location (Join-Path $Root 'frontend')
    try {
        # Serial: two timing-sensitive files (prefsStore debounce, useAssistant focus
        # polling) and two 60 KB shiki tests flake when the suite runs in parallel.
        Run-Step 'Frontend vitest' { & npx.cmd vitest run --maxWorkers=1 }
        # 走 build:prod（内含 fail-closed 类型检查 + 6144MB 堆），不要直接调 vite build：
        # 直调会绕过类型门禁，也会在 mermaid 全量构建时按默认堆 OOM（2026-12-11 回归审查 P1-E1）。
        Run-Step 'Frontend build' { & npm.cmd run build:prod }
    } finally {
        Pop-Location
    }
}

if (-not $SkipConverter) {
    Push-Location (Join-Path $Root 'deploy\converter')
    try {
        Run-Step 'Converter unit tests' { & python -m unittest discover -s tests }
    } finally {
        Pop-Location
    }
}

Write-Host ""
Write-Host "All selected checks passed." -ForegroundColor Green
exit 0
