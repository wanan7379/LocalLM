#!/usr/bin/env bash
# LocalLM 一键安装脚本（Linux / macOS）
#
#   curl -fsSL https://raw.githubusercontent.com/wanan7379/LocalLM/main/scripts/install.sh | bash
#   ./scripts/install.sh --version 0.8.3
#   ./scripts/install.sh --from ./dist/LocalLM-0.8.3-linux-x64.deb
#
# 说明：只负责把发行包装进系统，模型仍在应用内下载到用户数据目录。
set -euo pipefail

REPO="wanan7379/LocalLM"
GITEE_REPO="wananonline/LocalLM"
VERSION="${LOCALLM_VERSION:-latest}"
FROM=""
DRY=0

usage() {
  cat <<EOF
用法: install.sh [选项]
  --version <x.y.z>   指定版本（默认 latest）
  --from <文件>       用本地安装包，跳过下载
  --dry-run           只打印将要执行的命令
  -h, --help          显示帮助
EOF
}

while [ $# -gt 0 ]; do
  case "$1" in
    --version) VERSION="${2:?缺少版本号}"; shift 2 ;;
    --from) FROM="${2:?缺少文件路径}"; shift 2 ;;
    --dry-run) DRY=1; shift ;;
    -h|--help) usage; exit 0 ;;
    *) echo "未知参数: $1"; usage; exit 1 ;;
  esac
done

say() { printf '\033[1;32m[LocalLM]\033[0m %s\n' "$*"; }
warn() { printf '\033[1;33m[LocalLM]\033[0m %s\n' "$*"; }
die() { printf '\033[1;31m[LocalLM]\033[0m %s\n' "$*" >&2; exit 1; }

run() {
  if [ "$DRY" = "1" ]; then echo "  + $*"; else "$@"; fi
}

OS="$(uname -s)"
ARCH="$(uname -m)"
case "$ARCH" in
  x86_64|amd64) ARCH=x64 ;;
  arm64|aarch64) ARCH=arm64 ;;
  *) die "不支持的架构: $ARCH" ;;
esac

need_sudo() {
  if [ "$(id -u)" = "0" ]; then echo ""; else echo "sudo"; fi
}
SUDO="$(need_sudo)"

TMP=""
cleanup() { [ -n "$TMP" ] && rm -rf "$TMP"; }
trap cleanup EXIT

download() {
  if [ -z "$TMP" ]; then TMP="$(mktemp -d)"; fi
  local name="$1" url="$2"
  say "下载 $name"
  if command -v curl >/dev/null 2>&1; then
    run curl -fL --retry 3 --progress-bar -o "$TMP/$name" "$url"
  elif command -v wget >/dev/null 2>&1; then
    run wget -O "$TMP/$name" "$url"
  else
    die "需要 curl 或 wget"
  fi
  echo "$TMP/$name"
}

release_url() {
  local name="$1"
  if [ "$VERSION" = "latest" ]; then
    echo "https://github.com/$REPO/releases/latest/download/$name"
  else
    echo "https://github.com/$REPO/releases/download/v$VERSION/$name"
  fi
}

# Gitee 镜像的最新 tag（GitHub 不通时用）
gitee_tag() {
  curl -fsSL --max-time 20 "https://gitee.com/api/v5/repos/$GITEE_REPO/releases/latest" 2>/dev/null |
    tr ',' '\n' | grep -o '"tag_name":"[^"]*"' | head -1 | cut -d'"' -f4
}

# latest 版本不知道文件全名，从 GitHub API 里按后缀挑一个下载地址；
# GitHub 不可用（超时 / 403 / 限流）时改用 Gitee 镜像的固定下载地址
latest_asset() {
  local suffix="$1"
  if [ "${LOCALLM_MIRROR:-}" != "gitee" ]; then
    local json url
    json="$(curl -fsSL --max-time 20 "https://api.github.com/repos/$REPO/releases/latest" 2>/dev/null || true)"
    if [ -n "$json" ]; then
      url="$(echo "$json" | tr ',' '\n' | grep -o 'https://[^"]*'"$suffix"'"' | head -1)"
      if [ -n "$url" ]; then
        echo "$url"
        return
      fi
    fi
    warn "GitHub 不可用，改用 Gitee 镜像"
  fi
  local tag
  tag="$(gitee_tag)"
  [ -n "$tag" ] || die "GitHub 与 Gitee 都查不到最新版本，请用 --from 指定本地安装包"
  echo "https://gitee.com/$GITEE_REPO/releases/download/$tag/LocalLM-${tag#v}$suffix"
}

# 返回 "下载地址|文件名"
asset_for() {
  local suffix="$1" prefix="$2" ext="$3"
  if [ "$VERSION" = "latest" ]; then
    local url
    url="$(latest_asset "$suffix")"
    [ -n "$url" ] || die "最新版本里找不到 $suffix 产物"
    echo "$url|$(basename "$url")"
  else
    local name="$prefix-$ext"
    if [ "${LOCALLM_MIRROR:-}" = "gitee" ]; then
      echo "https://gitee.com/$GITEE_REPO/releases/download/v$VERSION/$name|$name"
    else
      echo "$(release_url "$name")|$name"
    fi
  fi
}

install_linux() {
  local file="$FROM"
  if [ -z "$file" ]; then
    local spec url name
    if command -v dpkg >/dev/null 2>&1; then
      spec="$(asset_for "-linux-$ARCH.deb" "LocalLM-$VERSION-linux-$ARCH" "deb")"
    elif command -v rpm >/dev/null 2>&1; then
      spec="$(asset_for "-linux-$ARCH.rpm" "LocalLM-$VERSION-linux-$ARCH" "rpm")"
    elif command -v pacman >/dev/null 2>&1; then
      spec="$(asset_for "-linux-$ARCH.pkg.tar.zst" "LocalLM-$VERSION-linux-$ARCH" "pkg.tar.zst")"
    else
      die "没找到 dpkg / rpm / pacman，无法自动安装"
    fi
    url="${spec%%|*}"
    name="${spec##*|}"
    file="$(download "$name" "$url")"
  fi
  [ -f "$file" ] || die "文件不存在: $file"

  case "$file" in
    *.deb)
      say "安装 deb（$ARCH）"
      run $SUDO dpkg -i "$file" || { warn "依赖未满足，尝试 apt 修复"; run $SUDO apt-get -f install -y; }
      ;;
    *.rpm)
      say "安装 rpm（$ARCH）"
      run $SUDO rpm -Uvh --replacepkgs "$file"
      ;;
    *.pkg.tar.zst)
      say "安装 Arch 包（$ARCH）"
      run $SUDO pacman -U --noconfirm "$file"
      ;;
    *) die "不认识的安装包格式: $file" ;;
  esac
  say "完成，运行 locallm 启动（模型在应用内下载到 ~/.local/share/locallm/models）"
}

install_macos() {
  local file="$FROM"
  if [ -z "$file" ]; then
    local spec url name
    spec="$(asset_for "-macos-$ARCH.pkg" "LocalLM-$VERSION-macos-$ARCH" "pkg")"
    url="${spec%%|*}"
    name="${spec##*|}"
    file="$(download "$name" "$url")"
  fi
  [ -f "$file" ] || die "文件不存在: $file"
  case "$file" in
    *.pkg)
      say "安装 pkg（$ARCH）"
      run $SUDO installer -pkg "$file" -target /
      ;;
    *.dmg)
      say "挂载 dmg 并复制到 /Applications"
      local mnt
      mnt="$(mktemp -d)"
      run hdiutil attach "$file" -mountpoint "$mnt" -nobrowse -quiet
      run $SUDO cp -R "$mnt/LocalLM.app" /Applications/
      run hdiutil detach "$mnt" -quiet
      rmdir "$mnt" 2>/dev/null || true
      ;;
    *) die "不认识的安装包格式: $file" ;;
  esac
  say "完成，从「启动台」或 /Applications 打开 LocalLM"
  warn "未做 Apple 公证，首次打开请右键「打开」"
}

case "$OS" in
  Linux) install_linux ;;
  Darwin) install_macos ;;
  *) die "只支持 Linux 与 macOS（当前: $OS）" ;;
esac
