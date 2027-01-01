#!/usr/bin/env bash
# 启动 LocalLM 聚合服务容器（Vulkan GPU 版）
#
# 需要宿主机有 /dev/dri（Intel / AMD 显卡）；NVIDIA 显卡容器里走不到 Vulkan，请用 CPU 脚本。
#   ./deploy/scripts/docker-run-gpu.sh
#   ./deploy/scripts/docker-run-gpu.sh -p 8091 -m /srv/locallm-gpu
#   ./deploy/scripts/docker-run-gpu.sh --no-build
set -euo pipefail

VERSION="${LOCALLM_VERSION:-0.10.0}"
NAME="locallm-gpu"
PORT="8081"
IMAGE=""
MODELS=""
API_KEY=""
HOST_DIR=""
VOLUME="locallm-gpu-data"
BUILD=1

say() { printf '\033[1;32m[LocalLM]\033[0m %s\n' "$*"; }
warn() { printf '\033[1;33m[LocalLM]\033[0m %s\n' "$*"; }
die() { printf '\033[1;31m[LocalLM]\033[0m %s\n' "$*" >&2; exit 1; }

usage() {
  cat <<EOF
用法: docker-run-gpu.sh [选项]
  -p, --port <端口>        宿主机端口，默认 8081
  -m, --models <目录>      模型目录绑定到 /data（默认用命名卷 $VOLUME）
  -k, --api-key <口令>     开启鉴权（Authorization: Bearer <口令>）
      --models-list <列表> 只加载指定模型，"别名=文件.gguf" 逗号分隔
  -n, --name <容器名>      默认 $NAME
  -v, --version <x.y.z>    发行版本，默认 $VERSION
  -i, --image <镜像:标签>  直接指定镜像，默认 locallm:<版本>
      --no-build           不检查/构建镜像
  -h, --help               显示帮助
EOF
}

while [ $# -gt 0 ]; do
  case "$1" in
    -p|--port) PORT="${2:?缺少端口}"; shift 2 ;;
    -m|--models) HOST_DIR="${2:?缺少目录}"; shift 2 ;;
    -k|--api-key) API_KEY="${2:?缺少口令}"; shift 2 ;;
    --models-list) MODELS="${2:?缺少模型列表}"; shift 2 ;;
    -n|--name) NAME="${2:?缺少容器名}"; shift 2 ;;
    -v|--version) VERSION="${2:?缺少版本号}"; shift 2 ;;
    -i|--image) IMAGE="${2:?缺少镜像名}"; shift 2 ;;
    --no-build) BUILD=0; shift ;;
    -h|--help) usage; exit 0 ;;
    *) die "未知参数: $1" ;;
  esac
done

command -v docker >/dev/null 2>&1 || die "没找到 docker（需要 Docker 20.10+）"
[ -e /dev/dri ] || die "宿主机没有 /dev/dri，没有可用的 Vulkan 设备，请改用 docker-run-cpu.sh"
IMAGE="${IMAGE:-locallm:$VERSION}"

if [ "$BUILD" = "1" ] && ! docker image inspect "$IMAGE" >/dev/null 2>&1; then
  ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
  say "本地没有 $IMAGE，先构建"
  "$ROOT/deploy/scripts/docker-build.sh" -v "$VERSION" -t "$IMAGE"
fi

if [ -n "$HOST_DIR" ]; then
  mkdir -p "$HOST_DIR/models" "$HOST_DIR/logs"
  MOUNT="$HOST_DIR:/data"
  say "模型目录 $HOST_DIR/models"
else
  docker volume inspect "$VOLUME" >/dev/null 2>&1 || docker volume create "$VOLUME" >/dev/null
  MOUNT="$VOLUME:/data"
fi

if docker container inspect "$NAME" >/dev/null 2>&1; then
  say "容器 $NAME 已存在，先删除"
  docker rm -f "$NAME" >/dev/null
fi

say "启动 $NAME（Vulkan GPU，$PORT → 8080）"
docker run -d --name "$NAME" \
  --restart unless-stopped \
  -p "$PORT:8080" \
  -v "$MOUNT" \
  --device /dev/dri:/dev/dri \
  --group-add video \
  -e LOCALLM_PORT=8080 \
  -e LOCALLM_GPU=1 \
  -e LOCALLM_MODELS="$MODELS" \
  -e LOCALLM_API_KEY="$API_KEY" \
  "$IMAGE" >/dev/null

say "容器已启动，等待网关就绪…"
for _ in $(seq 1 30); do
  if curl -fsS "http://127.0.0.1:$PORT/health" >/dev/null 2>&1; then break; fi
  sleep 1
done

if curl -fsS "http://127.0.0.1:$PORT/health" >/dev/null 2>&1; then
  say "就绪：http://127.0.0.1:$PORT/v1"
else
  warn "网关还没起来，看日志：docker logs -f $NAME"
  warn "没有 GPU 设备时实例会回退 CPU，日志里能看到「回退」提示"
fi

cat <<EOF

放模型：
  docker cp /path/to/model.gguf $NAME:/data/models/
  docker restart $NAME

验证：
  curl http://127.0.0.1:$PORT/v1/models
  docker logs $NAME | grep -i -e vulkan -e 回退
EOF
