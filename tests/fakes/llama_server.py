#!/usr/bin/env python3
"""测试替身：假装是 llama-server。

网关 / 多实例管理只依赖 llama-server 的三个行为：
`--port` 监听、`/health` 探活、`/v1/chat/completions` 返回（可为 SSE）。
这里把收到的请求原样“回显”进回复内容，测试就能断言网关到底转发了什么
（模型别名重写、思考注入、联网搜索字段剥离、Authorization 透传）。

用法与真 llama-server 一致：llama-server.py --model x.gguf --alias a --port 8081 [--api-key k]
"""
import json
import os
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

ARGS = sys.argv[1:]


def arg(name, default=None):
    return ARGS[ARGS.index(name) + 1] if name in ARGS else default


PORT = int(arg("--port", "8081"))
ALIAS = arg("--alias", "local")
API_KEY = arg("--api-key", "")
MODEL = arg("--model", "")
# 每个实例单独一个文件，免得两个进程同时写；测试用它断言网关到底发了几轮检索规划
LOG = os.environ.get("FAKE_LOG", "")


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.0"  # 一个连接只处理一次请求，测试里够用

    def log_message(self, *a):
        pass

    def _json(self, code, obj):
        data = json.dumps(obj, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def _auth_ok(self):
        if not API_KEY:
            return True
        return (self.headers.get("Authorization") or "") == "Bearer " + API_KEY

    def do_GET(self):
        if self.path.startswith("/health"):
            self._json(200, {"status": "ok"})
            return
        if self.path.startswith("/v1/models") or self.path.startswith("/models"):
            self._json(200, {"object": "list", "data": [{"id": ALIAS, "object": "model"}]})
            return
        self._json(404, {"error": "not found"})

    def do_POST(self):
        if not self._auth_ok():
            self._json(401, {"error": {"message": "invalid api key"}})
            return
        length = int(self.headers.get("Content-Length") or 0)
        raw = self.rfile.read(length).decode("utf-8", "replace") if length else ""
        try:
            body = json.loads(raw) if raw else {}
        except json.JSONDecodeError:
            body = {"_raw": raw}
        echo = {
            "alias": ALIAS,
            "model": body.get("model"),
            "auth": self.headers.get("Authorization"),
            "thinking": body.get("chat_template_kwargs"),
            "reasoning_format": body.get("reasoning_format"),
            "web_search": body.get("web_search"),
            "web_search_variants": [k for k in body if "search" in k.lower()],
            "messages": body.get("messages"),
            "path": self.path,
            "stream": body.get("stream"),
        }
        msgs = body.get("messages") or []
        first = str((msgs[0] or {}).get("content", "")) if msgs else ""
        planning = "检索规划" in first and body.get("stream") is not True
        if LOG:
            with open(f"{LOG}.{PORT}", "a", encoding="utf-8") as f:
                f.write(json.dumps({
                    "planning": planning,
                    "stream": body.get("stream"),
                    "max_tokens": body.get("max_tokens"),
                    "thinking": body.get("chat_template_kwargs"),
                    "search_keys": [k for k in body if "search" in k.lower()],
                    "roles": [(m or {}).get("role") for m in msgs],
                }, ensure_ascii=False) + "\n")
        if planning:
            # 检索规划：只回一个检索词数组，网关据此去搜索
            self._json(200, {
                "model": ALIAS,
                "choices": [{"index": 0, "message": {
                    "role": "assistant",
                    "content": "[\"LocalLM 边想边搜 测试\"]",
                    "reasoning_content": "",
                }}],
            })
            return
        if body.get("stream"):
            self.send_response(200)
            self.send_header("Content-Type", "text/event-stream")
            self.send_header("Cache-Control", "no-cache")
            self.end_headers()
            for delta in ({"reasoning_content": "想一下"}, {"content": json.dumps(echo, ensure_ascii=False)}):
                chunk = {"choices": [{"delta": delta, "index": 0}]}
                self.wfile.write(("data: " + json.dumps(chunk, ensure_ascii=False) + "\n\n").encode())
                self.wfile.flush()
            self.wfile.write(b"data: [DONE]\n\n")
            self.wfile.flush()
            return
        self._json(200, {
            "model": ALIAS,
            "choices": [{"index": 0, "message": {
                "role": "assistant",
                "content": json.dumps(echo, ensure_ascii=False),
                "reasoning_content": "想一下",
            }}],
        })


if __name__ == "__main__":
    print(f"[fake llama-server] model={MODEL} alias={ALIAS} port={PORT} key={'set' if API_KEY else '-'}", flush=True)
    ThreadingHTTPServer(("127.0.0.1", PORT), Handler).serve_forever()
