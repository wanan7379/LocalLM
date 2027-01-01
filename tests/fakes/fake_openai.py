#!/usr/bin/env python3
"""测试替身：一个最小的 OpenAI 兼容服务，用来验证客户端（iOS / 鸿蒙等）发的请求。

与 llama_server.py 的差别：这里的重点是“记录客户端发了什么”。
- 回复的 content 是请求本身（JSON 字符串），客户端测试可以直接断言字段
- 每个请求同时写一行到 $REQUEST_LOG（jsonl），便于外部脚本检查头与查询参数
"""
import json
import os
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

ARGS = sys.argv[1:]
PORT = int(ARGS[ARGS.index("--port") + 1]) if "--port" in ARGS else 18099
LOG = os.environ.get("REQUEST_LOG", "")

# 训练状态：字段与 Android / 桌面网关的 /v1/train 一致
TRAIN_STATUS = {
    "object": "train.status",
    "stage": "training",
    "busy": True,
    "progress": 42,
    "message": "训练中：epoch 1/1",
    "pages": 2,
    "chars": 1234,
    "loss": 1.25,
    "output": None,
    "error": None,
    "log": "data=12/100 loss=1.25\n",
    "options": {"epochs": 1, "ctx": 512, "lr": "1e-4", "optimizer": "sgd", "seed": 42,
                "threads": 0, "chunk_chars": 600, "chunks_per_page": 20, "thread_count": 8},
}


def record(entry):
    if not LOG:
        return
    with open(LOG, "a", encoding="utf-8") as f:
        f.write(json.dumps(entry, ensure_ascii=False) + "\n")


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.0"

    def log_message(self, *a):
        pass

    def _json(self, code, obj):
        data = json.dumps(obj, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def _body(self):
        length = int(self.headers.get("Content-Length") or 0)
        return self.rfile.read(length) if length else b""

    def do_GET(self):
        record({"method": "GET", "path": self.path, "auth": self.headers.get("Authorization")})
        if self.path.rstrip("/").endswith("/train"):
            self._json(200, TRAIN_STATUS)
            return
        if "/logs" in self.path:
            self._json(200, {"object": "list", "data": [
                {"time": 1735689600000, "source": "127.0.0.1", "method": "POST",
                 "path": "/v1/chat/completions", "model": "alpha", "status": 200, "ms": 42},
                {"time": 1735689660000, "source": "10.0.0.2", "method": "POST",
                 "path": "/v1/chat/completions", "model": "nope", "status": 404, "ms": 3},
            ]})
            return
        if self.path.endswith("/models"):
            # 故意混入 mmproj 视觉投影与 whisper 的 .bin：客户端必须自己过滤掉
            self._json(200, {"object": "list", "data": [
                {"id": "alpha"}, {"id": "beta"},
                {"id": "mmproj-alpha"}, {"id": "ggml-tiny.bin"},
            ]})
            return
        self._json(404, {"error": {"message": "not found"}})

    def do_POST(self):
        raw = self._body()
        ctype = self.headers.get("Content-Type") or ""
        entry = {
            "method": "POST",
            "path": self.path,
            "auth": self.headers.get("Authorization"),
            "content_type": ctype,
            "size": len(raw),
        }
        try:
            body = json.loads(raw) if raw and "json" in ctype else {}
        except json.JSONDecodeError:
            body = {}
        if body:
            entry["body"] = body
        record(entry)

        if "audio/transcriptions" in self.path:
            self._json(200, {"text": "这是转写文本"})
            return
        if "train/stop" in self.path:
            self._json(200, dict(TRAIN_STATUS, stage="cancelled", busy=False, progress=0))
            return
        if self.path.rstrip("/").endswith("/train"):
            self._json(202, TRAIN_STATUS)
            return
        if "chat/completions" in self.path:
            echo = {
                "path": self.path,
                "model": body.get("model"),
                "messages": body.get("messages"),
                "thinking": body.get("chat_template_kwargs"),
                "reasoning_format": body.get("reasoning_format"),
                "web_search": body.get("web_search"),
                "stream": body.get("stream"),
                "temperature": body.get("temperature"),
                "max_tokens": body.get("max_tokens"),
                "top_p": body.get("top_p"),
                "top_k": body.get("top_k"),
                "min_p": body.get("min_p"),
                "repeat_penalty": body.get("repeat_penalty"),
                "seed": body.get("seed"),
                "auth": self.headers.get("Authorization"),
            }
            if body.get("stream"):
                # 流式：首包只有 role，正文走增量 delta，最后给 finish_reason 与 [DONE]
                self.send_response(200)
                self.send_header("Content-Type", "text/event-stream")
                self.send_header("Cache-Control", "no-cache")
                self.end_headers()
                chunks = [
                    {"choices": [{"index": 0, "delta": {"role": "assistant"}, "finish_reason": None}]},
                    {"choices": [{"index": 0, "delta": {"reasoning_content": "想一想"}, "finish_reason": None}]},
                    {"choices": [{"index": 0, "delta": {"content": json.dumps(echo, ensure_ascii=False)},
                                  "finish_reason": None}]},
                    {"choices": [{"index": 0, "delta": {}, "finish_reason": "stop"}]},
                ]
                for c in chunks:
                    self.wfile.write(("data: " + json.dumps(c, ensure_ascii=False) + "\n\n").encode())
                    self.wfile.flush()
                self.wfile.write(b"data: [DONE]\n\n")
                self.wfile.flush()
                return
            self._json(200, {"choices": [{"index": 0, "message": {
                "role": "assistant",
                "content": json.dumps(echo, ensure_ascii=False),
                "reasoning_content": "想一想",
            }}]})
            return
        self._json(404, {"error": {"message": "not found"}})


if __name__ == "__main__":
    print(f"[fake openai] port={PORT} log={LOG or '-'}", flush=True)
    ThreadingHTTPServer(("127.0.0.1", PORT), Handler).serve_forever()
