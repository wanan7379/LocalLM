#!/usr/bin/env bash
# 一键安装桌面端 NVIDIA CUDA 加速包（Linux x64）
#
#   curl -fsSL https://raw.githubusercontent.com/wanan7379/LocalLM/main/scripts/install-cuda.sh | bash
#   ./scripts/install-cuda.sh --version 0.10.0
#   ./scripts/install-cuda.sh --dest /opt/LocalLM/bin
#   LOCALLM_MIRROR=gitee ./scripts/install-cuda.sh      # 强制走 Gitee 镜像
set -euo pipefail

REPO="wanan7379/LocalLM"
GITEE_REPO="wananonline/LocalLM"
VERSION="${LOCALLM_VERSION:-latest}"
DEST="/usr/lib/locallm/bin"

say() { printf '\033[1;32m[LocalLM]\033[0m %s\n' "$*"; }
warn() { printf '\033[1;33m[LocalLM]\033[0m %s\n' "$*"; }
die() { printf '\033[1;31m[LocalLM]\033[0m %s\n' "$*" >&2; exit 1; }

usage() {
  cat <<EOF
用法: install-cuda.sh [选项]
  -v, --version <x.y.z>  指定版本（默认 latest）
  -d, --dest <目录>      LocalLM 的 bin 目录，默认 $DEST
      --mirror gitee     走 Gitee 镜像
  -h, --help             显示帮助
EOF
}

MIRROR="${LOCALLM_MIRROR:-}"
while [ $# -gt 0 ]; do
  case "$1" in
    -v|--version) VERSION="${2:?缺少版本号}"; shift 2 ;;
    -d|--dest) DEST="${2:?缺少目录}"; shift 2 ;;
    --mirror) MIRROR="${2:?缺少镜像名}"; shift 2 ;;
    -h|--help) usage; exit 0 ;;
    *) die "未知参数: $1" ;;
  esac
done

[ "$(uname -m)" = "x86_64" ] || die "CUDA 加速包目前只提供 x86_64"
command -v curl >/dev/null || die "需要 curl"
[ -d "$DEST" ] || die "找不到 $DEST，请用 --dest 指定 LocalLM 的 bin 目录"

TAG=""
if [ "$VERSION" = "latest" ]; then
  if [ "$MIRROR" != "gitee" ]; then
    TAG="$(curl -fsSL --max-time 20 "https://api.github.com/repos/$REPO/releases/latest" 2>/dev/null |
      tr ',' '\n' | grep -o '"tag_name": *"[^"]*"' | head -1 | cut -d'"' -f4 || true)"
  fi
  if [ -z "$TAG" ]; then
    warn "GitHub 不可用，改用 Gitee 镜像"
    TAG="$(curl -fsSL --max-time 20 "https://gitee.com/api/v5/repos/$GITEE_REPO/releases/latest" 2>/dev/null |
      tr ',' '\n' | grep -o '"tag_name":"[^"]*"' | head -1 | cut -d'"' -f4 || true)"
  fi
  [ -n "$TAG" ] || die "查不到最新版本，请用 --version 指定"
else
  TAG="v$VERSION"
fi
VER="${TAG#v}"

NAME="LocalLM-$VER-cuda-linux-x64.tar.zst"
if [ "$MIRROR" = "gitee" ]; then
  URL="https://gitee.com/$GITEE_REPO/releases/download/$TAG/$NAME"
else
  URL="https://github.com/$REPO/releases/download/$TAG/$NAME"
fi

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

say "下载 $NAME（约 500 MB）"
if ! curl -fL --retry 3 --progress-bar -o "$TMP/$NAME" "$URL"; then
  warn "GitHub 下载失败，改用 Gitee 镜像"
  curl -fL --retry 3 --progress-bar -o "$TMP/$NAME" \
    "https://gitee.com/$GITEE_REPO/releases/download/$TAG/$NAME"
fi

say "解包"
tar -xf "$TMP/$NAME" -C "$TMP"
PKG="$(find "$TMP" -maxdepth 2 -type d -name "LocalLM-cuda" | head -1)"
[ -n "$PKG" ] || die "压缩包结构不对"

say "安装到 $DEST"
if [ -w "$DEST" ]; then
  sh "$PKG/install.sh" "$DEST"
else
  sudo sh "$PKG/install.sh" "$DEST"
fi

cat <<EOF

完成。继续：
  1. 重启 LocalLM（或重新启动服务）
  2. 「服务」页给实例打开 GPU 开关
  3. 日志里出现「GPU 后端：cuda」即生效
EOF
