#!/usr/bin/env bash
# 一键跑全部测试：各端能力 + 发布一致性
#
#   ./tests/run-all.sh              # 全部（含联网的发布检查）
#   ./tests/run-all.sh --offline    # 跳过联网检查
#
# 各套用例的定位：
#   static_checks.py   六端清单/权限/版本号/脚本/文档 静态一致性（不需要工具链）
#   release_checks.py  GitHub 与 Gitee 镜像、安装脚本地址是否还可用（联网）
#   gateway_e2e.py     真实 ServerMain + 假 llama-server/whisper-cli 的端到端
#   jvm/               桌面逻辑单测 + Android GGUF 解析（跑在打包好的 jar 上）
#   ios_test.sh        iOS 网络层（swiftc 编译后对着假网关跑）
set -uo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OFFLINE=0
[ "${1:-}" = "--offline" ] && OFFLINE=1

TOTAL_FAIL=0
SKIPPED=()

say() { printf '\033[1;36m== %s\033[0m\n' "$*"; }
ok() { printf '\033[1;32m✔ %s\033[0m\n' "$*"; }
bad() { printf '\033[1;31m✘ %s\033[0m\n' "$*"; }
skip() { printf '\033[1;33m· %s\033[0m\n' "$*"; SKIPPED+=("$1"); }

# JDK：桌面 jar 是 17 目标，Java 17/21/25 都能跑
if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then
  JAVA="$JAVA_HOME/bin/java"
else
  JAVA="$(command -v java || true)"
fi

JAR="${LOCALLM_JAR:-$ROOT/desktop/build/libs/LocalLM-linux-x64.jar}"
[ -f "$JAR" ] || JAR="$(ls "$ROOT"/desktop/build/libs/LocalLM-linux*.jar 2>/dev/null | head -1 || true)"

# javac 必须与要跑的 java 同一个 JDK：PATH 里的 javac 可能是 25，编出的 class 17 跑不了
if [ -n "${JAVA:-}" ] && [ -x "${JAVA%/*}/javac" ]; then
  JAVAC="${JAVA%/*}/javac"
else
  JAVAC="$(command -v javac || true)"
fi

# Kotlin 编译器：直接借 Gradle 发行版里的 embeddable 包，省得再装 SDK
GLIB=""
if command -v gradle >/dev/null 2>&1; then
  GLIB="$(cd "$(dirname "$(command -v gradle)")/../lib" 2>/dev/null && pwd || true)"
fi
KOTLINC_CP=""
if [ -n "$GLIB" ] && [ -f "$GLIB/kotlin-compiler-embeddable-2.0.21.jar" ]; then
  # 编译器自身的依赖（stdlib / trove / coroutines…）都在 gradle 发行版里，全带上最省事
  KOTLINC_CP="$(ls "$GLIB"/*.jar "$GLIB"/plugins/*.jar 2>/dev/null | tr '\n' ':')"
fi

# Kotlin 2.0.21 的编译器跑不了 JDK 22+，编译 Android 用例时优先找 17/21
java_major() { "$1" -version 2>&1 | head -1 | sed -E 's/.*version "([0-9]+).*/\1/'; }
KOTLIN_JAVA="$JAVA"
if [ -n "${JAVA:-}" ] && [ "$(java_major "$JAVA")" -ge 22 ] 2>/dev/null; then
  for c in /usr/lib/jvm/*/bin/java "$HOME"/.local/share/mise/installs/java/17*/bin/java \
           "$HOME"/.local/share/mise/installs/java/21*/bin/java; do
    if [ -x "$c" ] && [ "$(java_major "$c")" -lt 22 ]; then KOTLIN_JAVA="$c"; break; fi
  done
fi

say "1/6 静态一致性（六端清单 / 权限 / 版本 / 脚本 / 文档）"
if python3 "$ROOT/tests/static_checks.py"; then ok "静态一致性"; else bad "静态一致性"; TOTAL_FAIL=$((TOTAL_FAIL + 1)); fi

say "2/6 发布与镜像（GitHub / Gitee / 安装脚本地址）"
if [ "$OFFLINE" = "1" ]; then
  skip "发布检查（--offline）"
elif python3 "$ROOT/tests/release_checks.py"; then ok "发布与镜像"; else bad "发布与镜像"; TOTAL_FAIL=$((TOTAL_FAIL + 1)); fi

say "3/6 网关端到端（ServerMain + 假后端）"
if [ -z "$JAR" ] || [ ! -f "$JAR" ]; then
  skip "网关端到端（缺 desktop/build/libs/LocalLM-linux-*.jar，先构建）"
else
  if python3 "$ROOT/tests/gateway_e2e.py"; then ok "网关端到端"; else bad "网关端到端"; TOTAL_FAIL=$((TOTAL_FAIL + 1)); fi
fi

say "4/6 桌面逻辑单测"
if [ -z "$JAR" ] || [ ! -f "$JAR" ]; then
  skip "桌面逻辑单测（缺 jar）"
else
  WORK="$(mktemp -d)"
  if "$JAVAC" -encoding UTF-8 -cp "$JAR" -d "$WORK" "$ROOT/tests/jvm/EngineLogicTest.java" 2>"$WORK/err.txt"; then
    if "${JAVA:-java}" -cp "$WORK:$JAR" EngineLogicTest; then ok "桌面逻辑单测"; else bad "桌面逻辑单测"; TOTAL_FAIL=$((TOTAL_FAIL + 1)); fi
  else
    cat "$WORK/err.txt"; bad "桌面逻辑单测编译失败"; TOTAL_FAIL=$((TOTAL_FAIL + 1))
  fi
  rm -rf "$WORK"
fi

say "5/6 Android GGUF 解析"
if [ -z "$KOTLINC_CP" ]; then
  skip "Android GGUF 解析（找不到 Kotlin 编译器，可装 gradle 或设 GLIB）"
else
  WORK="$(mktemp -d)"
  STDLIB="$(ls "$GLIB"/kotlin-stdlib-*.jar | head -1)"
  if "${KOTLIN_JAVA:-java}" -cp "$KOTLINC_CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
      -no-stdlib -no-reflect -nowarn -classpath "$STDLIB" -d "$WORK" \
      "$ROOT/app/src/main/java/io/locallm/app/engine/GgufMeta.kt" \
      "$ROOT/app/src/main/java/io/locallm/app/engine/ModelMeta.kt" \
      "$ROOT/tests/jvm/GgufMetaTest.kt" >"$WORK/build.log" 2>&1; then
    if "${JAVA:-java}" -cp "$WORK:$STDLIB" GgufMetaTestKt; then ok "Android GGUF 解析"; else bad "Android GGUF 解析"; TOTAL_FAIL=$((TOTAL_FAIL + 1)); fi
  else
    tail -5 "$WORK/build.log"; bad "Android GGUF 解析编译失败"; TOTAL_FAIL=$((TOTAL_FAIL + 1))
  fi
  rm -rf "$WORK"
fi

say "6/6 iOS 网络层（swiftc + 假网关）"
if bash "$ROOT/tests/ios_test.sh"; then ok "iOS 网络层"; else bad "iOS 网络层"; TOTAL_FAIL=$((TOTAL_FAIL + 1)); fi

echo
if [ "${#SKIPPED[@]}" -gt 0 ]; then
  printf '\033[1;33m跳过 %d 项：\033[0m%s\n' "${#SKIPPED[@]}" "$(printf '%s; ' "${SKIPPED[@]}")"
fi
if [ "$TOTAL_FAIL" -eq 0 ]; then
  printf '\033[1;32m全部通过\033[0m\n'
  exit 0
fi
printf '\033[1;31m有 %d 套用例失败\033[0m\n' "$TOTAL_FAIL"
exit 1
