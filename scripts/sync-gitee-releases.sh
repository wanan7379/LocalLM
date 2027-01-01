#!/usr/bin/env bash
# 把 GitHub 的 Releases 同步到 Gitee（名称、说明、附件）
#
#   GH_TOKEN=xxx GITEE_TOKEN=xxx ./scripts/sync-gitee-releases.sh --all
#   GH_TOKEN=xxx GITEE_TOKEN=xxx ./scripts/sync-gitee-releases.sh -t v0.10.1
#   ./scripts/sync-gitee-releases.sh --all --dry-run
#   GH_TOKEN=xxx GITEE_TOKEN=xxx ./scripts/sync-gitee-releases.sh --all --relatest
#
# 注意 Gitee 的 /releases/latest 取“最后创建”的发行版（创建时间，PATCH 不改变顺序），
# 所以脚本按 tag 由旧到新创建，让最新版最后落地；若 latest 仍指错（历史遗留），
# 加 --relatest 会删掉最新版的发行版再重建一次。
#
# Gitee 的两条硬限制决定了镜像策略：
# - 单附件 ≤ 100 MB：Windows/macOS/x64 Linux 安装包、CUDA 加速包都超限，只在说明里给 GitHub 链接
# - 仓库附件总量 1 GB：默认只给**最新一个版本**传附件（APK、arm64 deb、校验和、容器材料），
#   历史版本只同步名称与说明；需要全量时加 --assets all（注意配额）
set -euo pipefail

GH_REPO="${GH_REPO:-wanan7379/LocalLM}"
GITEE_OWNER="${GITEE_OWNER:-wananonline}"
GITEE_REPO_NAME="${GITEE_REPO_NAME:-LocalLM}"
GITEE_API="https://gitee.com/api/v5/repos/$GITEE_OWNER/$GITEE_REPO_NAME"
GH_API="https://api.github.com/repos/$GH_REPO"
MAX_BYTES=$((100 * 1024 * 1024 - 1024 * 1024))   # 100 MiB 上限留 1 MiB 余量
TAG=""
ALL=0
DRY=0
RELATEST=0
NEWEST=""
ASSETS="latest"

say() { printf '\033[1;32m[LocalLM]\033[0m %s\n' "$*"; }
warn() { printf '\033[1;33m[LocalLM]\033[0m %s\n' "$*"; }
die() { printf '\033[1;31m[LocalLM]\033[0m %s\n' "$*" >&2; exit 1; }

usage() {
  cat <<EOF
用法: sync-gitee-releases.sh [选项]
  -t, --tag <vX.Y.Z>   只同步某个 tag
      --all            同步全部 release
      --assets <策略>   latest（默认，只给最新版传附件）/ all / none
      --relatest        重建最新版发行版，修正 Gitee 的 latest 指向
      --dry-run        只打印计划，不写 Gitee
  -h, --help           显示帮助
环境变量: GH_TOKEN（GitHub 令牌，可选但有更高 API 速率）、GITEE_TOKEN（必填）
EOF
}

while [ $# -gt 0 ]; do
  case "$1" in
    -t|--tag) TAG="${2:?缺少 tag}"; shift 2 ;;
    --all) ALL=1; shift ;;
    --assets) ASSETS="${2:?缺少策略}"; shift 2 ;;
    --relatest) RELATEST=1; shift ;;
    --dry-run) DRY=1; shift ;;
    -h|--help) usage; exit 0 ;;
    *) die "未知参数: $1" ;;
  esac
done

[ "$ALL" = "1" ] || [ -n "$TAG" ] || { usage; exit 1; }
case "$ASSETS" in latest|all|none) ;; *) die "--assets 只能是 latest / all / none" ;; esac
[ "$DRY" = "1" ] || [ -n "${GITEE_TOKEN:-}" ] || die "需要 GITEE_TOKEN"

TMP="$(mktemp -d)"
trap 'rm -rf -- "$TMP"' EXIT

# Gitee 侧偶尔 TLS 抖动，统一带重试
gcurl() { curl -s --retry 6 --retry-delay 2 --retry-all-errors -m 300 "$@"; }

gh_get() {
  local url="$1" out="$2"
  if [ -n "${GH_TOKEN:-}" ]; then
    curl -fsSL --retry 3 -H "Authorization: Bearer $GH_TOKEN" \
      -H "Accept: application/vnd.github+json" -o "$out" "$url"
  else
    curl -fsSL --retry 3 -H "Accept: application/vnd.github+json" -o "$out" "$url"
  fi
}

jget() { python3 -c "import json,sys
try:
    print(json.load(sys.stdin).get('$1',''))
except Exception:
    print('')"; }

sync_one() {
  local tag="$1" latest="$2"
  local rel="$TMP/one.json"
  gh_get "$GH_API/releases/tags/$tag" "$rel" || { warn "跳过 $tag（GitHub 取不到）"; return; }

  python3 - "$rel" "$TMP/meta" <<'PY'
import json, sys
r = json.load(open(sys.argv[1]))
base = sys.argv[2]
open(base + ".body", "w").write(r.get("body") or "")
open(base + ".name", "w").write(r.get("name") or r["tag_name"])
with open(base + ".assets", "w") as f:
    for a in r.get("assets", []):
        f.write(f'{a["name"]}\t{a["size"]}\t{a["browser_download_url"]}\n')
PY

  local name body
  name="$(cat "$TMP/meta.name")"
  # 去掉上一次追加的镜像说明，保证可重复执行
  body="$(python3 - "$TMP/meta.body" <<'PY'
import sys
text = open(sys.argv[1]).read()
mark = "\n---\n\n### Gitee 镜像说明"
i = text.find(mark)
print(text[:i] if i >= 0 else text, end="")
PY
)"

  local skipped
  skipped="$(awk -F'\t' -v max="$MAX_BYTES" '$2 > max {print}' "$TMP/meta.assets" || true)"
  local want_assets=0
  [ "$ASSETS" = "all" ] && want_assets=1
  [ "$ASSETS" = "latest" ] && [ "$latest" = "1" ] && want_assets=1

  local note=""
  if [ -n "$skipped" ]; then
    note="Gitee 单附件上限 100 MB，以下文件超过限制，请到 GitHub 下载：
https://github.com/$GH_REPO/releases/tag/$tag

\`\`\`
$(awk -F'\t' '{printf "%s (%.0f MB)\n", $1, $2/1048576}' <<< "$skipped")
\`\`\`"
  fi
  if [ "$want_assets" = "0" ] && [ "$ASSETS" = "latest" ]; then
    local extra="历史版本以说明为主（早期镜像的 APK 仍可下载），安装包建议用最新版；GitHub 直链：https://github.com/$GH_REPO/releases/tag/$tag"
    note="${note:+$note

}$extra"
  fi
  if [ -n "$note" ]; then
    body="$body

---

### Gitee 镜像说明

$note"
  fi

  local gid=""
  gid="$(gcurl "$GITEE_API/releases/tags/$tag?access_token=${GITEE_TOKEN:-}" 2>/dev/null | jget id || true)"

  if [ "$DRY" = "1" ]; then
    local cnt
    cnt=$(wc -l < "$TMP/meta.assets")
    say "[dry-run] $tag：$([ -n "$gid" ] && echo 更新 || echo 创建)，资产 $cnt 个，超限 $(echo "$skipped" | grep -c . || true) 个，$([ "$want_assets" = "1" ] && echo 传附件 || echo 只同步说明)"
    return
  fi

  printf '%s' "$body" > "$TMP/body.md"
  if [ -z "$gid" ]; then
    say "创建发行版 $tag"
    gid="$(gcurl -X POST "$GITEE_API/releases" \
      -d "access_token=$GITEE_TOKEN" \
      --data-urlencode "tag_name=$tag" \
      --data-urlencode "name=$name" \
      --data-urlencode "target_commitish=main" \
      -d "prerelease=false" \
      --data-urlencode "body@$TMP/body.md" | jget id || true)"
    [ -n "$gid" ] || { warn "创建 $tag 失败（跳过）"; return; }
  else
    gcurl -X PATCH "$GITEE_API/releases/$gid" \
      -d "access_token=$GITEE_TOKEN" \
      --data-urlencode "tag_name=$tag" \
      --data-urlencode "name=$name" \
      --data-urlencode "body@$TMP/body.md" >/dev/null || warn "更新 $tag 说明失败"
  fi

  [ "$want_assets" = "1" ] || { say "$tag 已同步说明"; return; }

  gcurl "$GITEE_API/releases/$gid/attach_files?access_token=$GITEE_TOKEN" 2>/dev/null |
    python3 -c 'import json,sys
try:
    for a in json.load(sys.stdin):
        print(a.get("name",""))
except Exception:
    pass' > "$TMP/have.txt" || true

  local uploaded=0 failed=0
  while IFS=$'\t' read -r aname asize aurl; do
    [ -z "$aname" ] && continue
    [ "$asize" -gt "$MAX_BYTES" ] && continue
    grep -qxF "$aname" "$TMP/have.txt" && continue
    printf '  上传 %s (%s MB)…\n' "$aname" "$((asize / 1048576))"
    if ! curl -fsSL --retry 3 -o "$TMP/$aname" "$aurl"; then
      warn "  下载失败：$aname"; failed=$((failed + 1)); continue
    fi
    if gcurl -X POST "$GITEE_API/releases/$gid/attach_files" \
      -F "access_token=$GITEE_TOKEN" -F "file=@$TMP/$aname" -o "$TMP/up.json" \
      && ! grep -q '"message"' "$TMP/up.json"; then
      uploaded=$((uploaded + 1))
    else
      warn "  上传失败：$aname（$(head -c 120 "$TMP/up.json" 2>/dev/null)）"
      failed=$((failed + 1))
    fi
    rm -f "$TMP/$aname"
    sleep 1
  done < "$TMP/meta.assets"
  say "$tag 完成：新传 $uploaded 个，失败 $failed 个"
}

if [ -n "$TAG" ]; then
  sync_one "$TAG" 1
else
  gh_get "$GH_API/releases?per_page=100" "$TMP/rels.json"
  python3 - "$TMP/rels.json" > "$TMP/tags.txt" <<'PY'
import json, sys
rels = [r for r in json.load(open(sys.argv[1])) if not r.get("draft")]
for r in rels:
    print(r["tag_name"])
PY
  NEWEST="$(head -1 "$TMP/tags.txt")"
  # 由旧到新创建：Gitee 的 latest 取最后创建的发行版，这样最新版最后落地
  awk '{a[NR]=$0} END {for (i = NR; i > 0; i--) print a[i]}' "$TMP/tags.txt" > "$TMP/tags.rev"
  while read -r t; do
    [ -z "$t" ] && continue
    [ "$t" = "$NEWEST" ] && sync_one "$t" 1 || sync_one "$t" 0
  done < "$TMP/tags.rev"
fi

if [ "$DRY" != "1" ] && [ -n "$NEWEST" ]; then
  cur="$(gcurl "$GITEE_API/releases/latest?access_token=${GITEE_TOKEN:-}" 2>/dev/null | jget tag_name || true)"
  if [ "$cur" != "$NEWEST" ]; then
    if [ "$RELATEST" = "1" ]; then
      say "修正 latest：删除并重建 $NEWEST（当前指向 $cur）"
      gid="$(gcurl "$GITEE_API/releases/tags/$NEWEST?access_token=$GITEE_TOKEN" 2>/dev/null | jget id || true)"
      if [ -n "$gid" ]; then
        gcurl -X DELETE "$GITEE_API/releases/$gid?access_token=$GITEE_TOKEN" >/dev/null || warn "删除失败"
      fi
      sleep 2
      sync_one "$NEWEST" 1
    else
      warn "Gitee latest 当前指向 $cur，不是 $NEWEST（各端备用更新源会拿错版本）"
      warn "加 --relatest 重跑可修正：删掉最新版发行版再重建，让它的创建时间最新"
    fi
  fi
fi

[ "$DRY" = "1" ] || say "同步结束：https://gitee.com/$GITEE_OWNER/$GITEE_REPO_NAME/releases"
