#!/usr/bin/env bash
# 生成桌面端 NVIDIA CUDA 加速包（可选资产）
#
#   scripts/package-cuda.sh [版本]
#
# 产物：
#   dist/LocalLM-<版本>-cuda-linux-x64.tar.zst
#   dist/LocalLM-<版本>-cuda-win64.zip
#
# 内容来自官方 llama.cpp 的 CUDA 构建（固定 b13844，与仓库编译的 CPU/Vulkan 版同源）：
#   llama-*-bin-ubuntu-cuda-12.8-x64.tar.gz + cudart-*-ubuntu-cuda-12.8-x64.tar.gz
#   llama-*-bin-win-cuda-12.4-x64.zip     + cudart-*-win-cuda-12.4-x64.zip
# 首次运行会下载约 1.6 GB 到 .vendor/cuda，之后复用。
set -euo pipefail

VERSION=${1:-0.10.0}
LLAMA_TAG=${LLAMA_TAG:-b13844}
ROOT=/workspace
VENDOR=$ROOT/.vendor
REPO=$ROOT/locallm
DIST=$REPO/dist
CUDA=$VENDOR/cuda
BASE="https://github.com/ggml-org/llama.cpp/releases/download/$LLAMA_TAG"

LIN_BIN="llama-$LLAMA_TAG-bin-ubuntu-cuda-12.8-x64.tar.gz"
LIN_RT="cudart-llama-$LLAMA_TAG-bin-ubuntu-cuda-12.8-x64.tar.gz"
WIN_BIN="llama-$LLAMA_TAG-bin-win-cuda-12.4-x64.zip"
WIN_RT="cudart-llama-bin-win-cuda-12.4-x64.zip"

say() { printf '\033[1;32m[LocalLM]\033[0m %s\n' "$*"; }

mkdir -p "$CUDA" "$DIST"

fetch() {
  local f="$1"
  [ -f "$CUDA/$f" ] && return 0
  say "下载 $f"
  curl -fL --retry 3 -o "$CUDA/$f" "$BASE/$f"
}

say "== 准备官方 CUDA 构建 =="
fetch "$LIN_BIN"; fetch "$LIN_RT"; fetch "$WIN_BIN"; fetch "$WIN_RT"

rm -rf "$CUDA/lin" "$CUDA/win" "$CUDA/pkg"
mkdir -p "$CUDA/lin" "$CUDA/win"
tar -xzf "$CUDA/$LIN_BIN" -C "$CUDA/lin"
tar -xzf "$CUDA/$LIN_RT" -C "$CUDA/lin"
unzip -qo "$CUDA/$WIN_BIN" -d "$CUDA/win"
unzip -qo "$CUDA/$WIN_RT" -d "$CUDA/win"

LIN_SRC=$(find "$CUDA/lin" -maxdepth 1 -type d -name "llama-*" | head -1)
LIN_RT_DIR=$(find "$CUDA/lin" -maxdepth 1 -type d -name "cudart-*" | head -1)
[ -x "$LIN_SRC/llama-server" ] || { echo "缺少 Linux llama-server"; exit 1; }

say "== Linux x64 包 =="
LSTAGE="$CUDA/pkg/linux-x64/LocalLM-cuda"
mkdir -p "$LSTAGE/bin"
cp "$LIN_SRC/llama-server" "$LSTAGE/bin/llama-server-cuda"
# 只带运行需要的库：ggml / llama / mtmd 以及 CUDA 运行库
cp -a "$LIN_SRC"/lib*.so* "$LSTAGE/bin/"
cp "$LIN_RT_DIR/libcudart.so.12" "$LIN_RT_DIR/libcublas.so.12" "$LIN_RT_DIR/libcublasLt.so.12" "$LSTAGE/bin/"
chmod 755 "$LSTAGE/bin/llama-server-cuda"

cat > "$LSTAGE/install.sh" <<'SH'
#!/bin/sh
# 把 CUDA 二进制装进 LocalLM 的 bin 目录
set -eu
DEST="${1:-/usr/lib/locallm/bin}"
[ -d "$DEST" ] || { echo "找不到 $DEST，请把 LocalLM 的 bin 目录作为参数传入"; exit 1; }
cp -f "$(dirname "$0")/bin/"* "$DEST/"
chmod 755 "$DEST/llama-server-cuda"
echo "已安装到 $DEST；重启 LocalLM，服务页打开 GPU 开关后日志会显示「GPU 后端：cuda」"
SH
chmod 755 "$LSTAGE/install.sh"

cat > "$LSTAGE/README.txt" <<EOF
LocalLM $VERSION - Linux x64 NVIDIA CUDA 加速包

安装
----
  sudo ./install.sh                       # deb / rpm / pkg 安装到 /usr/lib/locallm/bin
  ./install.sh /path/to/LocalLM/bin       # 免安装目录

要求
----
- NVIDIA 驱动 >= 570（CUDA 12.8 运行时）
- 装完重启 LocalLM，在「服务」页给实例打开 GPU 开关
- 日志出现「GPU 后端：cuda」即生效；驱动不匹配会显示「GPU 初始化失败，回退 CPU 重试」

只包含 llama-server 的 CUDA 版与所需运行库，模型仍需自行下载。
EOF

tar -C "$CUDA/pkg/linux-x64" --zstd -cf "$DIST/LocalLM-$VERSION-cuda-linux-x64.tar.zst" LocalLM-cuda
say "  -> $DIST/LocalLM-$VERSION-cuda-linux-x64.tar.zst"

say "== Windows x64 包 =="
WSTAGE="$CUDA/pkg/win64/LocalLM-cuda"
mkdir -p "$WSTAGE/bin"
cp "$CUDA/win/llama-server.exe" "$WSTAGE/bin/llama-server-cuda.exe"
# llama-server.exe 只是个壳，逻辑在 llama-server-impl.dll 里
for f in llama-server-impl.dll llama.dll mtmd.dll ggml-base.dll ggml-cpu.dll ggml-cuda.dll ggml-rpc-server.dll \
         cudart64_12.dll cublas64_12.dll cublasLt64_12.dll; do
  [ -f "$CUDA/win/$f" ] && cp "$CUDA/win/$f" "$WSTAGE/bin/"
done
# 各 CPU 指令集的 ggml 变体（运行时按 CPU 选一个）
for f in "$CUDA"/win/ggml-cpu-*.dll; do [ -f "$f" ] && cp "$f" "$WSTAGE/bin/"; done

cat > "$WSTAGE/install-cuda.bat" <<'BAT'
@echo off
chcp 65001 >nul
set DEST=%~1
if "%DEST%"=="" set DEST=%LOCALAPPDATA%\Programs\LocalLM\bin
if not exist "%DEST%" (
  echo 找不到 %DEST%，请把 LocalLM 的 bin 目录作为参数传入
  exit /b 1
)
copy /y "%~dp0bin\*" "%DEST%" >nul
echo 已安装到 %DEST%；重启 LocalLM，服务页打开 GPU 开关后日志会显示「GPU 后端：cuda」
BAT

cat > "$WSTAGE/README.txt" <<EOF
LocalLM $VERSION - Windows x64 NVIDIA CUDA 加速包

安装
----
install-cuda.bat                                  （默认装到 %LOCALAPPDATA%\Programs\LocalLM\bin）
install-cuda.bat "C:\Program Files\LocalLM\bin"   （MSI 安装的路径）

要求
----
- NVIDIA 驱动 >= 550（CUDA 12.4 运行时）
- 装完重启 LocalLM，在「服务」页给实例打开 GPU 开关
- 日志出现「GPU 后端：cuda」即生效；驱动不匹配会显示「GPU 初始化失败，回退 CPU 重试」

只包含 llama-server 的 CUDA 版与所需运行库，模型仍需自行下载。
EOF

(cd "$CUDA/pkg/win64" && zip -qr "$DIST/LocalLM-$VERSION-cuda-win64.zip" LocalLM-cuda)
say "  -> $DIST/LocalLM-$VERSION-cuda-win64.zip"

ls -lh "$DIST"/LocalLM-"$VERSION"-cuda-*
