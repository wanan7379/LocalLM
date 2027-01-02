#!/usr/bin/env bash
# 把 platforms/<os> 同步到仓库根目录。
#
# Flutter 工具只认根目录下的 android/ ios/ linux/ macos/ windows/ ohos/，
# 而本仓库约定原生壳提交在 platforms/ 下，所以构建前先同步。
#
# 默认用「复制」而不是软链：Gradle / Xcode 会把路径解析成真实路径，
# 软链会让它们以为工程根在 platforms/ 下，从而找不到 `.dart_tool` 而构建失败。
#
# 用法：
#   bash scripts/sync-platforms.sh          # 复制（默认，构建用这个）
#   bash scripts/sync-platforms.sh --link   # 软链（只是浏览/低开销查看时用）
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

PLATFORMS=(android ios linux macos windows ohos)
MODE="copy"
if [ "${1:-}" = "--link" ]; then
  MODE="link"
fi

for platform in "${PLATFORMS[@]}"; do
  if [ ! -d "platforms/$platform" ]; then
    continue
  fi
  if [ "$MODE" = "link" ]; then
    if [ -L "$platform" ]; then
      echo "已链接：$platform -> $(readlink "$platform")"
      continue
    fi
    rm -rf "$platform"
    ln -s "platforms/$platform" "$platform"
    echo "已链接：$platform -> platforms/$platform"
    continue
  fi
  if [ -L "$platform" ]; then
    rm -f "$platform"
  else
    rm -rf "$platform"
  fi
  cp -a "platforms/$platform" "$platform"
  echo "已复制：platforms/$platform -> $platform"
done
