#!/usr/bin/env bash
# 构建本机（macOS / Linux）可用的 llama.cpp 二进制，供 desktop/locallm.py 使用。
# Windows 请用 scripts/build-native.ps1。
set -euo pipefail

LLAMA_COMMIT="${LLAMA_COMMIT:-4a1463166047b40dcb533ef91d66d15a485e9f75}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
VENDOR="$ROOT/.vendor/llama.cpp"

if [ ! -d "$VENDOR" ]; then
  mkdir -p "$(dirname "$VENDOR")"
  git clone https://github.com/ggml-org/llama.cpp.git "$VENDOR"
  git -C "$VENDOR" checkout "$LLAMA_COMMIT"
fi

cmake -B "$VENDOR/build" -G Ninja -S "$VENDOR" \
  -DCMAKE_BUILD_TYPE=Release \
  -DBUILD_SHARED_LIBS=OFF \
  -DLLAMA_CURL=OFF \
  -DLLAMA_BUILD_TESTS=OFF \
  -DLLAMA_BUILD_EXAMPLES=ON \
  -DLLAMA_BUILD_SERVER=ON

cmake --build "$VENDOR/build" -j "${JOBS:-4}" --target llama-server llama-finetune llama-quantize

mkdir -p "$ROOT/desktop/bin"
cp "$VENDOR/build/bin/llama-server"   "$ROOT/desktop/bin/"
cp "$VENDOR/build/bin/llama-finetune" "$ROOT/desktop/bin/"
cp "$VENDOR/build/bin/llama-quantize" "$ROOT/desktop/bin/"
echo "已生成: $ROOT/desktop/bin"
