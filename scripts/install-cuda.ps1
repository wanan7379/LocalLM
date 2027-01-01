# 一键安装桌面端 NVIDIA CUDA 加速包（Windows x64）
#
#   irm https://raw.githubusercontent.com/wanan7379/LocalLM/main/scripts/install-cuda.ps1 | iex
#   .\install-cuda.ps1 -Version 0.10.1
#   .\install-cuda.ps1 -Dest "C:\Program Files\LocalLM\bin"
#   $env:LOCALLM_MIRROR = "gitee"; .\install-cuda.ps1

[CmdletBinding()]
param(
    [string]$Version = "latest",
    [string]$Dest = "",
    [string]$Mirror = $env:LOCALLM_MIRROR
)

$ErrorActionPreference = "Stop"
$Repo = "wanan7379/LocalLM"
$GiteeRepo = "wananonline/LocalLM"

function Say($msg) { Write-Host "[LocalLM] $msg" -ForegroundColor Green }
function Warn($msg) { Write-Host "[LocalLM] $msg" -ForegroundColor Yellow }
function Die($msg) { Write-Host "[LocalLM] $msg" -ForegroundColor Red; exit 1 }

if (-not [Environment]::Is64BitOperatingSystem) { Die "只支持 64 位 Windows" }

if (-not $Dest) {
    $Dest = Join-Path $env:LOCALAPPDATA "Programs\LocalLM\bin"
    if (-not (Test-Path $Dest)) { $Dest = "C:\Program Files\LocalLM\bin" }
}
if (-not (Test-Path $Dest)) { Die "找不到 $Dest，请用 -Dest 指定 LocalLM 的 bin 目录" }

# 最新 tag：GitHub 优先，失败走 Gitee
$tag = ""
if ($Mirror -ne "gitee") {
    try {
        $rel = Invoke-RestMethod -Uri "https://api.github.com/repos/$Repo/releases/latest" `
            -Headers @{ "User-Agent" = "LocalLM-Installer" } -TimeoutSec 20
        $tag = $rel.tag_name
    } catch {
        $tag = ""
    }
}
if (-not $tag) {
    Warn "GitHub 不可用，改用 Gitee 镜像"
    $rel = Invoke-RestMethod -Uri "https://gitee.com/api/v5/repos/$GiteeRepo/releases/latest" `
        -Headers @{ "User-Agent" = "LocalLM-Installer" } -TimeoutSec 20
    $tag = $rel.tag_name
}
if (-not $tag) { Die "查不到最新版本，请用 -Version 指定" }
if ($Version -ne "latest") { $tag = "v$Version" }

$ver = $tag.TrimStart('v', 'V')
$name = "LocalLM-$ver-cuda-win64.zip"
$tmp = Join-Path $env:TEMP ("locallm-cuda-" + [Guid]::NewGuid().ToString("N").Substring(0, 8))
New-Item -ItemType Directory -Path $tmp -Force | Out-Null
$zip = Join-Path $tmp $name

function Get-Pack([string]$url) {
    Say "下载 $name（约 450 MB）"
    $old = $ProgressPreference
    $ProgressPreference = "SilentlyContinue"
    Invoke-WebRequest -Uri $url -OutFile $zip -UseBasicParsing
    $ProgressPreference = $old
}

if ($Mirror -eq "gitee") {
    Get-Pack "https://gitee.com/$GiteeRepo/releases/download/$tag/$name"
} else {
    try {
        Get-Pack "https://github.com/$Repo/releases/download/$tag/$name"
    } catch {
        Warn "GitHub 下载失败，改用 Gitee 镜像"
        Get-Pack "https://gitee.com/$GiteeRepo/releases/download/$tag/$name"
    }
}

Say "解压并安装到 $Dest"
Expand-Archive -Path $zip -DestinationPath $tmp -Force
$pkg = Get-ChildItem $tmp -Directory | Where-Object { $_.Name -eq "LocalLM-cuda" } | Select-Object -First 1
if (-not $pkg) { Die "压缩包结构不对" }
Copy-Item (Join-Path $pkg.FullName "bin\*") $Dest -Recurse -Force
Remove-Item $tmp -Recurse -Force -ErrorAction SilentlyContinue

Say "完成：重启 LocalLM，服务页打开 GPU 开关，日志出现「GPU 后端：cuda」即生效"
