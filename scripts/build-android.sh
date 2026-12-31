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
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
VENDOR="$ROOT/.vendor/llama.cpp"
OUT="$ROOT/app/src/main/jniLibs/$ABI"

: "${ANDROID_NDK:?请先设置 ANDROID_NDK 环境变量}"

if [ ! -d "$VENDOR" ]; then
  mkdir -p "$(dirname "$VENDOR")"
  git clone https://github.com/ggml-org/llama.cpp.git "$VENDOR"
  git -C "$VENDOR" checkout "$LLAMA_COMMIT"
fi

cmake -B "$VENDOR/build-android-$ABI" -S "$VENDOR" -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI="$ABI" \
  -DANDROID_PLATFORM="android-$API" \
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
  -DLLAMA_BUILD_TOOLS=ON

cmake --build "$VENDOR/build-android-$ABI" -j "${JOBS:-4}" \
  --target llama-server llama-finetune llama-quantize

STRIP="$(ls "$ANDROID_NDK"/toolchains/llvm/prebuilt/*/bin/llvm-strip | head -1)"
mkdir -p "$OUT"
cp "$VENDOR/build-android-$ABI/bin/llama-server"   "$OUT/libllamaserver.so"
cp "$VENDOR/build-android-$ABI/bin/llama-finetune" "$OUT/libllamafinetune.so"
cp "$VENDOR/build-android-$ABI/bin/llama-quantize" "$OUT/libllamaquantize.so"
"$STRIP" --strip-unneeded "$OUT"/*.so

echo "原生库已就绪: $OUT"
echo "接着构建 APK: ./gradlew :app:assembleDebug"
