#!/usr/bin/env bash
# 把当前仓库镜像到 Gitee，并在需要时创建发行版、上传 dist 资产
#
#   1. 在 Gitee 建一个空仓库（不要初始化 README）
#   2. GITEE_TOKEN=xxxx ./scripts/mirror-gitee.sh --push
#   3. 发版后同步发行版（可选）：
#      GITEE_TOKEN=xxxx ./scripts/mirror-gitee.sh --release v0.9.5
#
# 说明：代码与 tag 用 git --mirror 推；发行版附件走 Gitee API。
# 各端自动更新在 GitHub 不可用时会回落到 gitee.com/<owner>/<repo>（见 UpdateManager / Engine）。
set -euo pipefail

OWNER="${GITEE_OWNER:-wananonline}"
REPO_NAME="${GITEE_REPO_NAME:-LocalLM}"
REMOTE="${GITEE_REMOTE:-https://gitee.com/$OWNER/$REPO_NAME.git}"
API="https://gitee.com/api/v5/repos/$OWNER/$REPO_NAME"
DIST="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)/dist"
TAG=""
PUSH=0
RELEASE=0
ASSETS=0

say() { printf '\033[1;32m[LocalLM]\033[0m %s\n' "$*"; }
die() { printf '\033[1;31m[LocalLM]\033[0m %s\n' "$*" >&2; exit 1; }

usage() {
  cat <<EOF
用法: mirror-gitee.sh [选项]
  -r, --remote <url>    Gitee 仓库地址，默认 $REMOTE
  -t, --tag <vX.Y.Z>    发行版 tag，默认当前 HEAD 的 tag
      --push            推送全部分支与 tag（git push --mirror）
      --release         在 Gitee 创建该 tag 的发行版（需要 GITEE_TOKEN）
      --assets          把 dist/ 下的产物作为附件上传（需要 GITEE_TOKEN）
  -h, --help            显示帮助
EOF
}

while [ $# -gt 0 ]; do
  case "$1" in
    -r|--remote) REMOTE="${2:?缺少地址}"; shift 2 ;;
    -t|--tag) TAG="${2:?缺少 tag}"; shift 2 ;;
    --push) PUSH=1; shift ;;
    --release) RELEASE=1; shift ;;
    --assets) ASSETS=1; shift ;;
    -h|--help) usage; exit 0 ;;
    *) die "未知参数: $1" ;;
  esac
done

[ "$PUSH" = "1" ] || [ "$RELEASE" = "1" ] || [ "$ASSETS" = "1" ] || { usage; exit 1; }

if [ "$PUSH" = "1" ]; then
  say "推送代码与 tag 到 $REMOTE"
  git push --mirror "$REMOTE"
fi

if [ "$RELEASE" = "1" ] || [ "$ASSETS" = "1" ]; then
  [ -n "${GITEE_TOKEN:-}" ] || die "需要 GITEE_TOKEN（Gitee 私人令牌，勾选 projects / releases 权限）"
  [ -n "$TAG" ] || TAG="$(git describe --tags --abbrev=0 2>/dev/null || true)"
  [ -n "$TAG" ] || die "没有 tag，用 --tag 指定"

  ID=""
  JSON="$(curl -fsS "$API/releases/tags/$TAG" 2>/dev/null || true)"
  if [ -n "$JSON" ]; then
    ID="$(echo "$JSON" | python3 -c 'import json,sys; print(json.load(sys.stdin).get("id",""))' 2>/dev/null || true)"
    say "发行版已存在：$TAG（id=$ID）"
  fi

  if [ -z "$ID" ] && [ "$RELEASE" = "1" ]; then
    NOTES="$DIST/release-${TAG#v}.md"
    [ -f "$NOTES" ] || NOTES=/dev/null
    say "创建 Gitee 发行版 $TAG"
    BODY="$(curl -fsS -X POST "$API/releases" \
      --data-urlencode "access_token=$GITEE_TOKEN" \
      --data-urlencode "tag_name=$TAG" \
      --data-urlencode "name=LocalLM ${TAG#v}" \
      --data-urlencode "body@$NOTES" \
      --data-urlencode "target_commitish=main" \
      --data-urlencode "prerelease=false")" || die "创建发行版失败"
    ID="$(echo "$BODY" | python3 -c 'import json,sys; print(json.load(sys.stdin).get("id",""))')"
    [ -n "$ID" ] || die "创建发行版失败：$BODY"
  fi

  if [ "$ASSETS" = "1" ]; then
    [ -n "$ID" ] || die "发行版不存在，先加 --release"
    shopt -s nullglob
    for f in "$DIST"/LocalLM-* "$DIST"/locallm-container-* "$DIST"/SHA256SUMS*; do
      say "上传 $(basename "$f")"
      curl -fsS -X POST "$API/releases/$ID/attach_files" \
        -F "access_token=$GITEE_TOKEN" \
        -F "file=@$f" >/dev/null || echo "  上传失败：$(basename "$f")"
    done
  fi

  say "完成，发行版：https://gitee.com/$OWNER/$REPO_NAME/releases/tag/$TAG"
fi
