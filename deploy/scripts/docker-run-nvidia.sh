#!/usr/bin/env bash
# 启动 LocalLM 聚合服务容器（NVIDIA CUDA 版）
#
# 需要宿主机装好 NVIDIA 驱动与 nvidia-container-toolkit（`nvidia-smi` 能跑、`docker run --gpus all` 可用）。
#   ./deploy/scripts/docker-run-nvidia.sh
#   ./deploy/scripts/docker-run-nvidia.sh -p 8092 -m /srv/locallm-nvidia
#   ./deploy/scripts/docker-run-nvidia.sh --no-build
set -euo pipefail

VERSION="${LOCALLM_VERSION:-0.10.0}"
NAME="locallm-nvidia"
PORT="8082"
IMAGE=""
MODELS=""
API_KEY=""
HOST_DIR=""
VOLUME="locallm-nvidia-data"
BUILD=1

say() { printf '\033[1;32m[LocalLM]\033[0m %s\n' "$*"; }
warn() { printf '\033[1;33m[LocalLM]\033[0m %s\n' "$*"; }
die() { printf '\033[1;31m[LocalLM]\033[0m %s\n' "$*" >&2; exit 1; }

usage() {
  cat <<EOF
用法: docker-run-nvidia.sh [选项]
  -p, --port <端口>        宿主机端口，默认 8082
  -m, --models <目录>      模型目录绑定到 /data（默认用命名卷 $VOLUME）
  -k, --api-key <口令>     开启鉴权（Authorization: Bearer <口令>）
      --models-list <列表> 只加载指定模型，"别名=文件.gguf" 逗号分隔
      --ctx <长度>         上下文长度，默认沿镜像里的 4096
  -n, --name <容器名>      默认 $NAME
  -v, --version <x.y.z>    发行版本，默认 $VERSION
  -i, --image <镜像:标签>  直接指定镜像，默认 locallm:<版本>-cuda
      --no-build           不检查/构建镜像
  -h, --help               显示帮助
EOF
}

CTX=""
while [ $# -gt 0 ]; do
  case "$1" in
    -p|--port) PORT="${2:?缺少端口}"; shift 2 ;;
    -m|--models) HOST_DIR="${2:?缺少目录}"; shift 2 ;;
    -k|--api-key) API_KEY="${2:?缺少口令}"; shift 2 ;;
    --models-list) MODELS="${2:?缺少模型列表}"; shift 2 ;;
    --ctx) CTX="${2:?缺少上下文长度}"; shift 2 ;;
    -n|--name) NAME="${2:?缺少容器名}"; shift 2 ;;
    -v|--version) VERSION="${2:?缺少版本号}"; shift 2 ;;
    -i|--image) IMAGE="${2:?缺少镜像名}"; shift 2 ;;
    --no-build) BUILD=0; shift ;;
    -h|--help) usage; exit 0 ;;
    *) die "未知参数: $1" ;;
  esac
done

command -v docker >/dev/null 2>&1 || die "没找到 docker（需要 Docker 20.10+）"
command -v nvidia-smi >/dev/null 2>&1 || \
  die "宿主机没有 nvidia-smi：先装 NVIDIA 驱动与 nvidia-container-toolkit，或改用 docker-run-cpu.sh"
IMAGE="${IMAGE:-locallm:$VERSION-cuda}"

if [ "$BUILD" = "1" ] && ! docker image inspect "$IMAGE" >/dev/null 2>&1; then
  ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
  say "本地没有 $IMAGE，先构建 CUDA 镜像（首次要编译 llama.cpp，比较慢）"
  "$ROOT/deploy/scripts/docker-build.sh" -v "$VERSION" --backend cuda -t "$IMAGE"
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

say "启动 $NAME（NVIDIA CUDA，$PORT → 8080）"
docker run -d --name "$NAME" \
  --restart unless-stopped \
  --gpus all \
  -p "$PORT:8080" \
  -v "$MOUNT" \
  -e LOCALLM_PORT=8080 \
  -e LOCALLM_GPU=1 \
  -e LOCALLM_MODELS="$MODELS" \
  -e LOCALLM_API_KEY="$API_KEY" \
  ${CTX:+-e LOCALLM_CTX="$CTX"} \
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
fi

warn "确认 CUDA 是否真的生效：docker logs $NAME | grep -E 'GPU 后端|CUDA'"

cat <<EOF

放模型：
  docker cp /path/to/model.gguf $NAME:/data/models/
  docker restart $NAME

验证：
  curl http://127.0.0.1:$PORT/v1/models
  docker exec $NAME nvidia-smi
EOF
