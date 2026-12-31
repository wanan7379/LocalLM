#!/usr/bin/env bash
# 打 Android 发行包：构建 debug APK，复制成 Release 里的名字
#   dist/LocalLM-<版本>-arm64-debug.apk
#
# 用法：./scripts/package-android.sh [版本]
#   不传版本时从 app/build.gradle.kts 的 versionName 读
# 依赖：JDK 17（AGP 8.7 不支持 JDK 21+）、Android SDK（local.properties 的 sdk.dir）
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
VERSION="${1:-$(grep -oE 'versionName = "[^"]+"' "$ROOT/app/build.gradle.kts" | head -1 | cut -d'"' -f2)}"
DIST="$ROOT/dist"
APK="$ROOT/app/build/outputs/apk/debug/app-debug.apk"

say() { printf '\033[1;32m[LocalLM]\033[0m %s\n' "$*"; }
warn() { printf '\033[1;33m[LocalLM]\033[0m %s\n' "$*"; }

[ -n "$VERSION" ] || { echo "读不到 versionName"; exit 1; }

if [ -n "${JAVA_HOME:-}" ] && ! "${JAVA_HOME}/bin/java" -version 2>&1 | grep -q 'version "17'; then
  warn "AGP 8.7 需要 JDK 17，当前 JAVA_HOME=${JAVA_HOME}"
fi

mkdir -p "$DIST"
say "构建 debug APK（版本 $VERSION）"
( cd "$ROOT" && gradle :app:assembleDebug --console=plain )

[ -f "$APK" ] || { echo "没找到 $APK"; exit 1; }
OUT="$DIST/LocalLM-$VERSION-arm64-debug.apk"
cp "$APK" "$OUT"
say "  -> $OUT"
ls -lh "$OUT"
