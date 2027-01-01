#!/usr/bin/env bash
# 部署 LocalLM 聚合服务到 Kubernetes（kustomize）
#
#   ./deploy/scripts/k8s-deploy.sh                  # CPU 版
#   ./deploy/scripts/k8s-deploy.sh --gpu            # Vulkan GPU 版（自动把 CPU 版缩到 0）
#   ./deploy/scripts/k8s-deploy.sh --nvidia         # NVIDIA CUDA 版（镜像 <版本>-cuda）
#   ./deploy/scripts/k8s-deploy.sh -v 0.10.0 --image registry.example.com/locallm
#   ./deploy/scripts/k8s-deploy.sh --delete
#
# 镜像要先让集群能拿到：推到私有仓库后用 --image 指定，或
#   kind load docker-image locallm:0.10.0 --name kind
#   minikube image load locallm:0.10.0
set -euo pipefail

VERSION="${LOCALLM_VERSION:-0.10.0}"
IMAGE="locallm"
GPU=0
NVIDIA=0
DELETE=0
WAIT=1

say() { printf '\033[1;32m[LocalLM]\033[0m %s\n' "$*"; }
die() { printf '\033[1;31m[LocalLM]\033[0m %s\n' "$*" >&2; exit 1; }

usage() {
  cat <<EOF
用法: k8s-deploy.sh [选项]
  -v, --version <x.y.z>   镜像标签，默认 $VERSION
  -i, --image <镜像名>    镜像仓库前缀，默认 $IMAGE
      --gpu               部署 Vulkan GPU 版（需要宿主机 /dev/dri，已配 nodeSelector）
      --nvidia            部署 NVIDIA CUDA 版（需要 nvidia-device-plugin）
      --delete            删除全部资源
      --no-wait           不等待 rollout
  -h, --help              显示帮助
EOF
}

while [ $# -gt 0 ]; do
  case "$1" in
    -v|--version) VERSION="${2:?缺少版本号}"; shift 2 ;;
    -i|--image) IMAGE="${2:?缺少镜像名}"; shift 2 ;;
    --gpu) GPU=1; shift ;;
    --nvidia) NVIDIA=1; shift ;;
    --delete) DELETE=1; shift ;;
    --no-wait) WAIT=0; shift ;;
    -h|--help) usage; exit 0 ;;
    *) die "未知参数: $1" ;;
  esac
done

command -v kubectl >/dev/null 2>&1 || die "没找到 kubectl（需要 1.21+，自带 kustomize）"

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
KDIR="$ROOT/deploy/k8s"
TARGET=locallm
TAG="$VERSION"
if [ "$GPU" = "1" ]; then
  KDIR="$ROOT/deploy/k8s/overlays/gpu"
  TARGET=locallm-gpu
fi
if [ "$NVIDIA" = "1" ]; then
  KDIR="$ROOT/deploy/k8s/overlays/nvidia"
  TARGET=locallm-nvidia
  TAG="$VERSION-cuda"
fi

if [ "$DELETE" = "1" ]; then
  say "删除 locallm 资源（$([ "$NVIDIA" = 1 ] && echo NVIDIA || ([ "$GPU" = 1 ] && echo Vulkan || echo CPU))）"
  kubectl delete -k "$KDIR" --ignore-not-found
  exit 0
fi

say "应用清单 $KDIR"
kubectl kustomize "$KDIR" | kubectl apply -f -

# 清单里写的是发布时的默认标签，这里按参数覆盖（GPU/NVIDIA 各用自己的镜像）
say "设置镜像 $IMAGE:$TAG"
kubectl -n locallm set image deploy/locallm locallm="$IMAGE:$VERSION" >/dev/null 2>&1 || true
[ "$GPU" = "1" ] && kubectl -n locallm set image deploy/locallm-gpu locallm="$IMAGE:$VERSION" >/dev/null 2>&1 || true
[ "$NVIDIA" = "1" ] && kubectl -n locallm set image deploy/locallm-nvidia locallm="$IMAGE:$TAG" >/dev/null 2>&1 || true

if [ "$GPU" = "1" ] || [ "$NVIDIA" = "1" ]; then
  say "GPU 版与 CPU 版共用模型卷，把 CPU 版缩到 0"
  kubectl -n locallm scale deploy/locallm --replicas=0 >/dev/null 2>&1 || true
fi

# Service 默认指向 CPU 版的标签，切到 GPU/NVIDIA 时跟着改，port-forward 仍然可用
say "Service 指向 $TARGET"
kubectl -n locallm patch svc locallm --type merge \
  -p "{\"spec\":{\"selector\":{\"app.kubernetes.io/name\":\"$TARGET\"}}}" >/dev/null 2>&1 || true

if [ "$WAIT" = "1" ]; then
  say "等待 $TARGET 就绪"
  kubectl -n locallm rollout status "deploy/$TARGET" --timeout=180s || true
fi

cat <<EOF

查看状态：
  kubectl -n locallm get pods,pvc
  kubectl -n locallm logs -f deploy/$TARGET

放模型（模型卷在 Pod 里是 /data/models）：
  POD=\$(kubectl -n locallm get pod -l app.kubernetes.io/name=$TARGET -o jsonpath='{.items[0].metadata.name}')
  kubectl -n locallm cp /path/to/model.gguf \$POD:/data/models/
  kubectl -n locallm rollout restart deploy/$TARGET

本机验证：
  kubectl -n locallm port-forward svc/locallm 8080:8080
  curl http://127.0.0.1:8080/v1/models
EOF
