#!/usr/bin/env bash
# 部署 LocalLM 聚合服务到 Kubernetes（kustomize）
#
#   ./deploy/scripts/k8s-deploy.sh                  # CPU 版
#   ./deploy/scripts/k8s-deploy.sh --gpu            # GPU 版（自动把 CPU 版缩到 0）
#   ./deploy/scripts/k8s-deploy.sh -v 0.9.3 --image registry.example.com/locallm
#   ./deploy/scripts/k8s-deploy.sh --delete
#
# 镜像要先让集群能拿到：推到私有仓库后用 --image 指定，或
#   kind load docker-image locallm:0.9.3 --name kind
#   minikube image load locallm:0.9.3
set -euo pipefail

VERSION="${LOCALLM_VERSION:-0.9.3}"
IMAGE="locallm"
GPU=0
DELETE=0
WAIT=1

say() { printf '\033[1;32m[LocalLM]\033[0m %s\n' "$*"; }
die() { printf '\033[1;31m[LocalLM]\033[0m %s\n' "$*" >&2; exit 1; }

usage() {
  cat <<EOF
用法: k8s-deploy.sh [选项]
  -v, --version <x.y.z>   镜像标签，默认 $VERSION
  -i, --image <镜像名>    镜像仓库前缀，默认 $IMAGE
      --gpu               部署 GPU 版（需要宿主机 /dev/dri，已配 nodeSelector）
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
    --delete) DELETE=1; shift ;;
    --no-wait) WAIT=0; shift ;;
    -h|--help) usage; exit 0 ;;
    *) die "未知参数: $1" ;;
  esac
done

command -v kubectl >/dev/null 2>&1 || die "没找到 kubectl（需要 1.21+，自带 kustomize）"

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
KDIR="$ROOT/deploy/k8s"
[ "$GPU" = "1" ] && KDIR="$ROOT/deploy/k8s/overlays/gpu"

if [ "$DELETE" = "1" ]; then
  say "删除 locallm 资源（$([ "$GPU" = 1 ] && echo GPU || echo CPU)）"
  kubectl delete -k "$KDIR" --ignore-not-found
  exit 0
fi

say "渲染并应用 $KDIR（镜像 $IMAGE:$VERSION）"
# 用管道覆盖镜像名，避免改仓库里的 kustomization.yaml
kubectl kustomize "$KDIR" \
  | sed -E "s|^([[:space:]]*image:[[:space:]]*)$IMAGE(:.+)?$|\1$IMAGE:$VERSION|" \
  | kubectl apply -f -

if [ "$GPU" = "1" ]; then
  say "GPU 版与 CPU 版共用模型卷，把 CPU 版缩到 0"
  kubectl -n locallm scale deploy/locallm --replicas=0
  TARGET=locallm-gpu
else
  TARGET=locallm
fi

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
