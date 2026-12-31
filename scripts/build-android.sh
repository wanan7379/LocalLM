#!/usr/bin/env bash
# 交叉编译 Android 原生二进制（llama-server / llama-finetune / llama-quantize），
# 并按 jniLibs 规则重命名后放进 App，供运行时以子进程方式执行。
#
# 依赖：ANDROID_NDK（NDK r27+）、cmake、ninja、git
# 用法：ANDROID_NDK=/path/to/ndk ./scripts/build-android.sh [arm64-v8a]
set -euo pipefail

LLAMA_COMMIT="${LLAMA_COMMIT:-4a1463166047b40dcb533ef91d66d15a485e9f75}"
ABI="${1:-arm64-v8a}"
API="${API:-24}"
# GPU=cpu（默认）| vulkan：vulkan 需要宿主机有 glslc（apt install glslc）
GPU="${GPU:-cpu}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
VENDOR="$ROOT/.vendor/llama.cpp"
OUT="$ROOT/app/src/main/jniLibs/$ABI"

: "${ANDROID_NDK:?请先设置 ANDROID_NDK 环境变量}"

if [ ! -d "$VENDOR" ]; then
  mkdir -p "$(dirname "$VENDOR")"
  git clone https://github.com/ggml-org/llama.cpp.git "$VENDOR"
  git -C "$VENDOR" checkout "$LLAMA_COMMIT"
fi

GPU_FLAGS=()
BUILD_API="$API"
OUT_NAME="libllamaserver.so"
TARGETS=(llama-server llama-finetune llama-quantize)
if [ "$GPU" = "vulkan" ]; then
  # Vulkan 1.1 的 stub 从 API 28 才有，老系统继续用 CPU 版
  GPU_FLAGS+=(-DGGML_VULKAN=ON)
  BUILD_API=28
  OUT_NAME="libllamaserver_vk.so"
  TARGETS=(llama-server)
fi

cmake -B "$VENDOR/build-android-$ABI-$GPU" -S "$VENDOR" -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI="$ABI" \
  -DANDROID_PLATFORM="android-$BUILD_API" \
  -DANDROID_STL=c++_static \
  -DCMAKE_BUILD_TYPE=Release \
  -DBUILD_SHARED_LIBS=OFF \
  -DGGML_OPENMP=OFF \
  -DGGML_NATIVE=OFF \
  -DGGML_CPU_KLEIDIAI=OFF \
  -DLLAMA_CURL=OFF \
  -DLLAMA_BUILD_TESTS=OFF \
  -DLLAMA_BUILD_SERVER=ON \
  -DLLAMA_BUILD_EXAMPLES=ON \
  -DLLAMA_BUILD_TOOLS=ON \
  "${GPU_FLAGS[@]}"

cmake --build "$VENDOR/build-android-$ABI-$GPU" -j "${JOBS:-4}" --target "${TARGETS[@]}"

STRIP="$(ls "$ANDROID_NDK"/toolchains/llvm/prebuilt/*/bin/llvm-strip | head -1)"
mkdir -p "$OUT"
cp "$VENDOR/build-android-$ABI-$GPU/bin/llama-server" "$OUT/$OUT_NAME"
if [ "$GPU" = "cpu" ]; then
  cp "$VENDOR/build-android-$ABI-$GPU/bin/llama-finetune" "$OUT/libllamafinetune.so"
  cp "$VENDOR/build-android-$ABI-$GPU/bin/llama-quantize" "$OUT/libllamaquantize.so"
fi
"$STRIP" --strip-unneeded "$OUT"/*.so

echo "原生库已就绪（GPU=$GPU）: $OUT"
echo "接着构建 APK: ./gradlew :app:assembleDebug"
