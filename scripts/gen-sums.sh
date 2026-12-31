#!/usr/bin/env bash
# 生成发行包的 SHA256SUMS（可选 GPG 分离签名：SHA256SUMS.asc）
#
# 用法：./scripts/gen-sums.sh [目录] [--sign]
#   默认目录 dist/；--sign 时用 signing/linux 下的 GPG 密钥签 SHA256SUMS
#
# 只收录发布用的产物，跳过源码包、日志与临时文件；重复执行会整体重写，
# 所以必须等所有包都打好之后再跑。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DIR="${1:-$ROOT/dist}"
SIGN=0
for a in "$@"; do [ "$a" = "--sign" ] && SIGN=1; done
[ -d "$DIR" ] || { echo "目录不存在：$DIR"; exit 1; }

say() { printf '\033[1;32m[LocalLM]\033[0m %s\n' "$*"; }

cd "$DIR"
mapfile -t FILES < <(
  ls -1 2>/dev/null | grep -E '^LocalLM-[0-9].*\.(apk|zip|msi|deb|rpm|pkg\.tar\.zst|dmg|pkg|tar\.zst)$|^locallm-container-[0-9].*\.tar\.gz$' | sort
)
[ "${#FILES[@]}" -gt 0 ] || { echo "$DIR 里没有可校验的产物"; exit 1; }

sha256sum "${FILES[@]}" > SHA256SUMS
say "  -> $DIR/SHA256SUMS（${#FILES[@]} 个文件）"
cat SHA256SUMS

if [ "$SIGN" = "1" ]; then
  KEY="${LOCALLM_GPG_KEY:-}"
  ARGS=(--batch --yes --armor --detach-sign --output SHA256SUMS.asc)
  [ -n "$KEY" ] && ARGS+=(--local-user "$KEY")
  gpg "${ARGS[@]}" SHA256SUMS
  say "  -> $DIR/SHA256SUMS.asc"
fi
