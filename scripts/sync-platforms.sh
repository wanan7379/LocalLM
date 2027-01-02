#!/usr/bin/env bash
# 把 platforms/<os> 链接到仓库根目录。
#
# Flutter 工具只认根目录下的 android/ ios/ linux/ macos/ windows/ ohos/，
# 而本仓库约定原生壳提交在 platforms/ 下，所以构建前先建好链接。
#
# Linux / macOS 用软链；Windows 请在 cmd 里对每个目录执行：
#   mklink /J android  platforms\android
# （J 为目录联接，不需要管理员权限）
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

PLATFORMS=(android ios linux macos windows ohos)

for platform in "${PLATFORMS[@]}"; do
  if [ ! -d "platforms/$platform" ]; then
    continue
  fi
  if [ -L "$platform" ]; then
    echo "已链接：$platform -> $(readlink "$platform")"
    continue
  fi
  if [ -e "$platform" ]; then
    echo "发现实体目录 $platform，先移到 platforms/$platform" >&2
    if [ -d "platforms/$platform" ]; then
      echo "platforms/$platform 已存在，请手动合并后再运行" >&2
      exit 1
    fi
    mv "$platform" "platforms/$platform"
  fi
  ln -s "platforms/$platform" "$platform"
  echo "已链接：$platform -> platforms/$platform"
done
