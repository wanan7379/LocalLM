#!/usr/bin/env bash
# 打包容器部署材料，作为 Release 资产上传：dist/locallm-container-<版本>.tar.gz
#
# 用法: scripts/package-container.sh [版本]
# 内容: deploy/docker、deploy/k8s、deploy/scripts 与 docs/容器部署.md
# 解包后即可直接在仓库外构建镜像 / 部署 k8s，无需 clone 源码。
set -euo pipefail

REPO_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
VERSION="${1:-0.10.1}"
STAGE_ROOT="$REPO_DIR/build/container"
NAME="locallm-container-$VERSION"
STAGE="$STAGE_ROOT/$NAME"
OUT="$REPO_DIR/dist/$NAME.tar.gz"

for d in deploy/docker deploy/k8s deploy/scripts; do
  [ -d "$REPO_DIR/$d" ] || { echo "缺少目录 $d"; exit 1; }
done
[ -f "$REPO_DIR/docs/容器部署.md" ] || { echo "缺少 docs/容器部署.md"; exit 1; }

echo "== 准备目录 =="
rm -rf "$STAGE_ROOT"
mkdir -p "$STAGE/deploy" "$STAGE/docs" "$REPO_DIR/dist"

echo "== 复制文件 =="
cp -a "$REPO_DIR/deploy/docker" "$REPO_DIR/deploy/k8s" "$REPO_DIR/deploy/scripts" "$STAGE/deploy/"
cp "$REPO_DIR/docs/容器部署.md" "$STAGE/docs/"
chmod 755 "$STAGE/deploy/scripts/"*.sh

echo "== 打包 =="
tar -C "$STAGE_ROOT" -czf "$OUT" "$NAME"
echo "  -> $OUT ($(du -h "$OUT" | cut -f1))"
