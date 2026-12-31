#!/usr/bin/env bash
# 在 Windows 上使用 MSYS2 编译 LocalLM 的 exe（llama-server / llama-quantize / whisper-cli）
#
# 用法（在 MSYS2 MINGW64 终端里执行）：
#   ./scripts/build-windows-msys2.sh
#
# 前置：
#   pacman -S --needed mingw-w64-x86_64-gcc mingw-w64-x86_64-cmake \
#                     mingw-w64-x86_64-ninja git zip
#
# 说明：
#   - 源码/构建目录都放在仓库下的 .vendor/（已在 .gitignore 中，不会提交）
#   - 产物输出到 dist/win64/，可直接覆盖到发行包的 bin/ 目录
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
VENDOR="$ROOT/.vendor"
OUT="$ROOT/dist/win64"
JOBS="${JOBS:-$(nproc)}"
# GPU=cpu（默认）| vulkan：Vulkan 版需先装 mingw-w64-x86_64-vulkan-headers / vulkan-loader
GPU="${GPU:-cpu}"

mkdir -p "$VENDOR" "$OUT"

fetch() {
  local dir="$1" url="$2"
  if [ ! -d "$VENDOR/$dir/.git" ]; then
    git clone --depth 1 "$url" "$VENDOR/$dir"
  fi
}

fetch llama https://github.com/ggml-org/llama.cpp
fetch whisper https://github.com/ggml-org/whisper.cpp

# mingw 的 winnt.h 没有 THREAD_POWER_THROTTLING_STATE，补丁一次即可
patch_mingw() {
  local f="$1"
  if grep -q '#if _WIN32_WINNT >= 0x0602$' "$f" 2>/dev/null; then
    sed -i 's/#if _WIN32_WINNT >= 0x0602$/#if _WIN32_WINNT >= 0x0602 \&\& !defined(__MINGW32__)/' "$f"
    echo "已打补丁: $f"
  fi
}
patch_mingw "$VENDOR/llama/ggml/src/ggml-cpu/ggml-cpu.c"
patch_mingw "$VENDOR/whisper/ggml/src/ggml-cpu/ggml-cpu.c"

COMMON=(
  -G Ninja
  -DCMAKE_BUILD_TYPE=Release
  -DBUILD_SHARED_LIBS=OFF
  -DGGML_NATIVE=OFF
  -DGGML_OPENMP=OFF
  -DLLAMA_CURL=OFF
  -DLLAMA_BUILD_TESTS=OFF
  -DLLAMA_BUILD_EXAMPLES=OFF
  -DLLAMA_BUILD_TOOLS=ON
)
if [ "$GPU" = "vulkan" ]; then
  COMMON+=(-DGGML_VULKAN=ON)
fi

echo "== 编译 llama.cpp（GPU=$GPU）=="
cmake -S "$VENDOR/llama" -B "$VENDOR/llama/build-win-msys2-$GPU" "${COMMON[@]}"
cmake --build "$VENDOR/llama/build-win-msys2-$GPU" --target llama-server llama-quantize -j "$JOBS"

echo "== 编译 whisper.cpp =="
cmake -S "$VENDOR/whisper" -B "$VENDOR/whisper/build-win-msys2" \
  -G Ninja -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF \
  -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF -DWHISPER_BUILD_TESTS=OFF
cmake --build "$VENDOR/whisper/build-win-msys2" --target whisper-cli -j "$JOBS"

cp "$VENDOR/llama/build-win-msys2-$GPU/bin/llama-server.exe"   "$OUT/"
cp "$VENDOR/llama/build-win-msys2-$GPU/bin/llama-quantize.exe" "$OUT/"
cp "$VENDOR/whisper/build-win-msys2/bin/whisper-cli.exe"  "$OUT/"

echo "== 完成（GPU=$GPU）=="
ls -la "$OUT"
echo
echo "Vulkan 版把 bin/vulkan-1.dll 一起分发；没有 Vulkan 设备的机器会在启动时自动回退 CPU"
