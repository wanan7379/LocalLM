# 构建 Windows 可用的 llama.cpp 二进制（需要 cmake + ninja + MSVC）
param(
    [string]$LlamaCommit = "4a1463166047b40dcb533ef91d66d15a485e9f75",
    [int]$Jobs = 4
)

$ErrorActionPreference = "Stop"
$Root = Split-Path -Parent $PSScriptRoot
$Vendor = Join-Path $Root ".vendor\llama.cpp"

if (-not (Test-Path $Vendor)) {
    New-Item -ItemType Directory -Force -Path (Split-Path $Vendor) | Out-Null
    git clone https://github.com/ggml-org/llama.cpp.git $Vendor
    git -C $Vendor checkout $LlamaCommit
}

cmake -B "$Vendor\build" -S $Vendor -DCMAKE_BUILD_TYPE=Release `
    -DBUILD_SHARED_LIBS=OFF -DLLAMA_CURL=OFF -DLLAMA_BUILD_TESTS=OFF `
    -DLLAMA_BUILD_EXAMPLES=ON -DLLAMA_BUILD_SERVER=ON
cmake --build "$Vendor\build" --config Release -j $Jobs --target llama-server llama-finetune llama-quantize

$out = Join-Path $Root "desktop\bin"
New-Item -ItemType Directory -Force -Path $out | Out-Null
foreach ($exe in @("llama-server.exe", "llama-finetune.exe", "llama-quantize.exe")) {
    Copy-Item "$Vendor\build\bin\Release\$exe" $out -Force
}
Write-Host "已生成: $out"
