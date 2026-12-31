#!/usr/bin/env bash
# 构建 LocalLM 聚合服务容器镜像
#
# 镜像基于 Releases 里的 Linux deb 组装（自带 JRE 17、llama-server、whisper-cli），
# 不在容器里编译原生库，所以构建只需要 docker 和网络。
#
#   ./deploy/scripts/docker-build.sh                  # 当前架构 + 默认版本
#   ./deploy/scripts/docker-build.sh -v 0.9.3 -t locallm:0.9.3
#   ./deploy/scripts/docker-build.sh --arch arm64     # 交叉构建 arm64（需要 buildx + qemu）
#   ./deploy/scripts/docker-build.sh --push registry.example.com/locallm:0.9.3
set -euo pipefail

REPO="wanan7379/LocalLM"
VERSION="${LOCALLM_VERSION:-0.9.3}"
ARCH=""
TAG=""
PUSH=""
NO_CACHE=""

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
DOCKER_DIR="$ROOT/deploy/docker"

say() { printf '\033[1;32m[LocalLM]\033[0m %s\n' "$*"; }
die() { printf '\033[1;31m[LocalLM]\033[0m %s\n' "$*" >&2; exit 1; }

usage() {
  cat <<EOF
用法: docker-build.sh [选项]
  -v, --version <x.y.z>   发行版本，默认 $VERSION
  -a, --arch <x64|arm64>  目标架构，默认当前机器
  -t, --tag <镜像:标签>   镜像名，默认 locallm:<版本>
      --push <镜像:标签>  构建后推到仓库
      --no-cache          不用构建缓存
  -h, --help              显示帮助
EOF
}

while [ $# -gt 0 ]; do
  case "$1" in
    -v|--version) VERSION="${2:?缺少版本号}"; shift 2 ;;
    -a|--arch) ARCH="${2:?缺少架构}"; shift 2 ;;
    -t|--tag) TAG="${2:?缺少镜像名}"; shift 2 ;;
    --push) PUSH="${2:?缺少镜像名}"; shift 2 ;;
    --no-cache) NO_CACHE="--no-cache"; shift ;;
    -h|--help) usage; exit 0 ;;
    *) die "未知参数: $1" ;;
  esac
done

command -v docker >/dev/null 2>&1 || die "没找到 docker（需要 Docker 20.10+）"

case "$(uname -m)" in
  x86_64|amd64) HOST_ARCH=x64 ;;
  arm64|aarch64) HOST_ARCH=arm64 ;;
  *) die "不支持的宿主机架构: $(uname -m)" ;;
esac
TARGET_ARCH="${ARCH:-$HOST_ARCH}"
case "$TARGET_ARCH" in
  x64|arm64) ;;
  *) die "架构只能是 x64 或 arm64" ;;
esac

TAG="${TAG:-$PUSH}"
TAG="${TAG:-locallm:$VERSION}"
DEB_URL="https://github.com/$REPO/releases/download/v$VERSION/LocalLM-$VERSION-linux-$TARGET_ARCH.deb"

say "镜像 $TAG（$TARGET_ARCH，deb $VERSION）"

BUILD_ARGS=(
  --build-arg "VERSION=$VERSION"
  --build-arg "DEB_URL=$DEB_URL"
  -t "$TAG"
  -f "$DOCKER_DIR/Dockerfile"
)

if [ "$TARGET_ARCH" = "$HOST_ARCH" ]; then
  # shellcheck disable=SC2086
  docker build $NO_CACHE "${BUILD_ARGS[@]}" "$DOCKER_DIR"
else
  PLATFORM="linux/amd64"
  [ "$TARGET_ARCH" = "arm64" ] && PLATFORM="linux/arm64"
  say "交叉构建 $PLATFORM（需要 docker buildx 与 binfmt/qemu）"
  docker buildx build --platform "$PLATFORM" --load "${BUILD_ARGS[@]}" "$DOCKER_DIR"
fi

say "完成：$TAG"
if [ -n "$PUSH" ]; then
  say "推送 $PUSH"
  docker push "$PUSH"
fi

cat <<EOF

下一步：
  ./deploy/scripts/docker-run-cpu.sh            # 起 CPU 容器（8080）
  ./deploy/scripts/docker-run-gpu.sh            # 起 GPU 容器（8081，需要 /dev/dri）
  docker cp my-model.gguf locallm:/data/models/ # 塞模型进去
EOF
