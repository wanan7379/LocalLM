# LocalLM Windows 一键安装脚本
#
#   右键「使用 PowerShell 运行」，或在 PowerShell 里：
#   irm https://raw.githubusercontent.com/wanan7379/LocalLM/main/scripts/install.ps1 | iex
#
#   指定版本 / 本地包 / 绿色版：
#   .\install.ps1 -Version 0.8.4
#   .\install.ps1 -LocalFile .\LocalLM-0.8.4-win64.msi
#   .\install.ps1 -Zip        # 解压到 %LOCALAPPDATA%\Programs\LocalLM，不写注册表

[CmdletBinding()]
param(
    [string]$Version = "latest",
    [string]$LocalFile = "",
    [switch]$Zip,
    [switch]$NoLaunch
)

$ErrorActionPreference = "Stop"
$Repo = "wanan7379/LocalLM"
# 国内镜像：GitHub 不通时自动改用 Gitee（也可 $env:LOCALLM_MIRROR="gitee" 强制）
$GiteeRepo = "wananonline/LocalLM"

function Say($msg) { Write-Host "[LocalLM] $msg" -ForegroundColor Green }
function Warn($msg) { Write-Host "[LocalLM] $msg" -ForegroundColor Yellow }
function Die($msg) { Write-Host "[LocalLM] $msg" -ForegroundColor Red; exit 1 }

if ([Environment]::Is64BitOperatingSystem -eq $false) { Die "只支持 64 位 Windows" }

$tmp = Join-Path $env:TEMP ("locallm-" + [Guid]::NewGuid().ToString("N").Substring(0, 8))
New-Item -ItemType Directory -Path $tmp -Force | Out-Null

function Get-ReleaseAsset([string]$suffix) {
    if ($Version -eq "latest") {
        $api = "https://api.github.com/repos/$Repo/releases/latest"
    } else {
        $api = "https://api.github.com/repos/$Repo/releases/tags/v$Version"
    }
    Say "查询版本信息…"
    try {
        if ($env:LOCALLM_MIRROR -eq "gitee") { throw "forced mirror" }
        $release = Invoke-RestMethod -Uri $api -Headers @{ "User-Agent" = "LocalLM-Installer" }
        $asset = $release.assets | Where-Object { $_.name -like "*$suffix" } | Select-Object -First 1
        if (-not $asset) { Die "该版本里找不到 $suffix 产物" }
        return $asset
    } catch {
        Warn "GitHub 不可用，改用 Gitee 镜像"
        $gApi = if ($Version -eq "latest") {
            "https://gitee.com/api/v5/repos/$GiteeRepo/releases/latest"
        } else {
            "https://gitee.com/api/v5/repos/$GiteeRepo/releases/tags/v$Version"
        }
        $gRel = Invoke-RestMethod -Uri $gApi -Headers @{ "User-Agent" = "LocalLM-Installer" }
        $tag = $gRel.tag_name
        if (-not $tag) { $tag = "v$Version" }
        $ver = $tag.TrimStart('v', 'V')
        $name = "LocalLM-$ver$suffix"
        return [pscustomobject]@{
            name = $name
            browser_download_url = "https://gitee.com/$GiteeRepo/releases/download/$tag/$name"
        }
    }
}

function Download([string]$url, [string]$out) {
    Say "下载 $(Split-Path $out -Leaf)"
    $old = $ProgressPreference
    $ProgressPreference = "SilentlyContinue"
    Invoke-WebRequest -Uri $url -OutFile $out -UseBasicParsing
    $ProgressPreference = $old
}

function Test-Signature([string]$path) {
    $sig = Get-AuthenticodeSignature -FilePath $path
    if ($sig.Status -eq "Valid") { Say "签名校验通过：$($sig.SignerCertificate.Subject)" }
    else { Warn "签名状态：$($sig.Status)（自签证书属正常，可导入 signing/windows/locallm-codesign.cer 后不再提示）" }
}

function Install-Msi([string]$msi) {
    Test-Signature $msi
    Say "安装 MSI（会弹出 UAC 确认）"
    $p = Start-Process msiexec.exe -ArgumentList @("/i", "`"$msi`"", "/norestart") -Verb RunAs -PassThru -Wait
    if ($p.ExitCode -ne 0 -and $p.ExitCode -ne 3010) { Die "MSI 安装失败，退出码 $($p.ExitCode)" }
    if ($p.ExitCode -eq 3010) { Warn "安装完成，需要重启系统生效" }
}

function Install-Zip([string]$zip) {
    $dest = Join-Path $env:LOCALAPPDATA "Programs\LocalLM"
    if (Test-Path $dest) { Say "覆盖已有目录 $dest" }
    New-Item -ItemType Directory -Path $dest -Force | Out-Null
    Say "解压到 $dest"
    Expand-Archive -Path $zip -DestinationPath $tmp -Force
    $inner = Get-ChildItem $tmp -Directory | Where-Object { $_.Name -like "LocalLM*" } | Select-Object -First 1
    if (-not $inner) { Die "压缩包结构不对，找不到 LocalLM 目录" }
    Copy-Item (Join-Path $inner.FullName "*") $dest -Recurse -Force
    $bat = Join-Path $dest "启动 LocalLM.bat"
    $sh = New-Object -ComObject WScript.Shell
    $lnk = $sh.CreateShortcut((Join-Path ([Environment]::GetFolderPath("Desktop")) "LocalLM.lnk"))
    $lnk.TargetPath = $bat
    $lnk.WorkingDirectory = $dest
    $lnk.Save()
    Say "已创建桌面快捷方式"
    return $bat
}

if ($LocalFile) {
    if (-not (Test-Path $LocalFile)) { Die "文件不存在：$LocalFile" }
    $file = (Resolve-Path $LocalFile).Path
} elseif ($Zip) {
    $asset = Get-ReleaseAsset "win64.zip"
    $file = Join-Path $tmp $asset.name
    Download $asset.browser_download_url $file
} else {
    $asset = Get-ReleaseAsset "win64.msi"
    $file = Join-Path $tmp $asset.name
    Download $asset.browser_download_url $file
}

$launch = $null
switch -Wildcard ($file) {
    "*.msi" { Install-Msi $file }
    "*.zip" { $launch = Install-Zip $file }
    default { Die "不认识的安装包：$file" }
}

if (-not $NoLaunch) {
    if ($launch -and (Test-Path $launch)) { Start-Process $launch }
    else {
        $exe = Join-Path $env:ProgramFiles "LocalLM\启动 LocalLM.bat"
        if (Test-Path $exe) { Start-Process $exe }
    }
}

Say "完成。模型在应用内下载到 %LOCALAPPDATA%\LocalLM\models"
Say "卸载：设置 → 应用 → LocalLM → 卸载；绿色版直接删目录"
