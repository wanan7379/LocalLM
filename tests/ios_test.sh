#!/usr/bin/env bash
# iOS 客户端网络层测试：swiftc 编译 ios/LocalLM/ChatApi.swift，
# 让它对着假网关发真实请求，再断言发出去的报文形状。
#
# Linux 上 URLSession 在 FoundationNetworking 里（iOS 不需要），
# 所以编译前会生成一份只补了 import 的副本，不改动仓库里的源码。
set -uo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
FAKES="$ROOT/tests/fakes/fake_openai.py"
SRC="$ROOT/ios/LocalLM/ChatApi.swift"
TEST="$ROOT/tests/ios/ChatApiTest.swift"

if ! command -v swiftc >/dev/null 2>&1; then
  echo "没有 swiftc，跳过 iOS 测试（需要 Swift 工具链）"
  exit 0
fi

WORK="$(mktemp -d)"
cleanup() {
  [ -n "${SERVER_PID:-}" ] && kill "$SERVER_PID" 2>/dev/null
  rm -rf "$WORK"
}
trap cleanup EXIT

python3 - "$SRC" "$WORK/ChatApi.swift" <<'PY'
import sys
src, dst = sys.argv[1], sys.argv[2]
code = open(src, encoding="utf-8").read()
shim = "import Foundation\n#if canImport(FoundationNetworking)\nimport FoundationNetworking\n#endif"
code = code.replace("import Foundation", shim, 1)
open(dst, "w", encoding="utf-8").write(code)
PY
cp "$TEST" "$WORK/main.swift"

echo "== 编译 iOS 网络层"
if ! swiftc -swift-version 5 -o "$WORK/iostest" "$WORK/ChatApi.swift" "$WORK/main.swift" 2>"$WORK/build.log"; then
  cat "$WORK/build.log"
  echo "iOS 客户端：编译失败"
  exit 1
fi
echo "  编译通过"

PORT="$(python3 -c 'import socket;s=socket.socket();s.bind(("127.0.0.1",0));print(s.getsockname()[1]);s.close()')"
export REQUEST_LOG="$WORK/req.jsonl"
python3 "$FAKES" --port "$PORT" >"$WORK/fake.log" 2>&1 &
SERVER_PID=$!
for _ in $(seq 1 40); do
  if python3 - "$PORT" <<'PY' 2>/dev/null
import socket, sys
socket.create_connection(("127.0.0.1", int(sys.argv[1])), 0.2).close()
PY
  then break; fi
  sleep 0.2
done

BASE="http://127.0.0.1:$PORT/v1" "$WORK/iostest"
RC=$?

echo "== 语音转写请求检查"
python3 - "$REQUEST_LOG" <<'PY'
import json, sys
rows = [json.loads(l) for l in open(sys.argv[1], encoding="utf-8") if l.strip()]
audio = [r for r in rows if "audio/transcriptions" in r["path"]]
ok = []
if not audio:
    ok.append(("发出 /audio/transcriptions 请求", False, "没记录到"))
else:
    r = audio[-1]
    ok.append(("走 /v1/audio/transcriptions", r["path"].startswith("/v1/audio/transcriptions"), r["path"]))
    ok.append(("query 带 response_format=json", "response_format=json" in r["path"], r["path"]))
    ok.append(("query 带 language", "language=" in r["path"], r["path"]))
    ok.append(("裸 body 上传（octet-stream）", r["content_type"].startswith("application/octet-stream"), r["content_type"]))
    ok.append(("Authorization 带上", r["auth"] == "Bearer test-key", str(r["auth"])))
    ok.append(("音频字节确实发出", r["size"] == len("RIFFxxxxWAVEfmt "), str(r["size"])))
chat = [r for r in rows if "chat/completions" in r["path"]]
ok.append(("对话请求全部带鉴权", all(r["auth"] == "Bearer test-key" for r in chat), str(len(chat))))
bad = [c for c in ok if not c[1]]
for name, passed, detail in ok:
    print(("  \033[1;32m✔\033[0m " if passed else "  \033[1;31m✘\033[0m ") + name + ("" if passed else f"\n      {detail}"))
print(f"\n请求明细：{len(rows)} 条，失败 {len(bad)} 项")
sys.exit(1 if bad else 0)
PY
LOG_RC=$?

if [ "$RC" -ne 0 ] || [ "$LOG_RC" -ne 0 ]; then
  exit 1
fi
exit 0
