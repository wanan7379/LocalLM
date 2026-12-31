#!/usr/bin/env python3
"""LocalLM 桌面端（macOS / Linux / Windows）命令行。

和 Android App 使用同一套内核（llama.cpp）与同一套训练流程：
    URL 抓取 -> 清洗分块 -> 生成语料 -> llama-finetune 全参微调 -> llama-server 提供 OpenAI 兼容接口

准备二进制：
    macOS / Linux : bash scripts/build-native.sh
    Windows       : powershell -File scripts/build-native.ps1

用法：
    python3 desktop/locallm.py train --base qwen2.5-0.5b-instruct-fp16.gguf \
        --url https://example.com/a --url https://example.com/b --epochs 1 --ctx 512
    python3 desktop/locallm.py serve --model models/trained-xxx.gguf --port 8080

然后即可按 OpenAI 协议访问 http://127.0.0.1:8080/v1/chat/completions
"""

from __future__ import annotations

import argparse
import html
import os
import re
import subprocess
import sys
import time
import urllib.request
from html.parser import HTMLParser
from pathlib import Path

ROOT = Path(__file__).resolve().parent
BIN = ROOT / "bin"
MODELS = ROOT / "models"
MODELS.mkdir(exist_ok=True)

EXE = ".exe" if os.name == "nt" else ""
UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 Chrome/124.0 Safari/537.36"

SKIP_TAGS = {"script", "style", "noscript", "nav", "header", "footer", "aside", "form", "svg", "iframe"}


class TextExtractor(HTMLParser):
    def __init__(self) -> None:
        super().__init__()
        self.skip = 0
        self.title = ""
        self._in_title = False
        self.blocks: list[str] = []
        self._buf: list[str] = []

    def handle_starttag(self, tag, attrs):
        if tag in SKIP_TAGS:
            self.skip += 1
        if tag == "title":
            self._in_title = True
        if tag in ("p", "li", "h1", "h2", "h3", "h4", "br", "div", "tr"):
            self._flush()

    def handle_endtag(self, tag):
        if tag in SKIP_TAGS and self.skip:
            self.skip -= 1
        if tag == "title":
            self._in_title = False
        if tag in ("p", "li", "h1", "h2", "h3", "h4", "div", "tr"):
            self._flush()

    def handle_data(self, data):
        if self._in_title:
            self.title += data.strip()
            return
        if self.skip:
            return
        self._buf.append(data)

    def _flush(self):
        text = re.sub(r"\s+", " ", html.unescape("".join(self._buf))).strip()
        self._buf.clear()
        if len(text) >= 8:
            self.blocks.append(text)


def fetch(url: str, timeout: int = 30) -> tuple[str, str]:
    req = urllib.request.Request(url, headers={"User-Agent": UA})
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        ctype = resp.headers.get("Content-Type", "")
        raw = resp.read()
    charset = "utf-8"
    m = re.search(r"charset=([\w-]+)", ctype)
    if m:
        charset = m.group(1)
    text = raw.decode(charset, errors="replace")

    if "html" in ctype or text.lstrip().startswith("<"):
        p = TextExtractor()
        p.feed(text)
        title = p.title or url.rsplit("/", 1)[-1] or url
        return title, "\n".join(p.blocks)
    return url.rsplit("/", 1)[-1] or url, text


def chunk(text: str, size: int) -> list[str]:
    out, buf = [], ""
    for para in text.split("\n"):
        if buf and len(buf) + len(para) + 1 > size:
            out.append(buf.strip())
            buf = ""
        buf += para.strip() + "\n"
    if buf.strip():
        out.append(buf.strip())
    return [c for c in out if c.strip()]


def build_dataset(pages: list[tuple[str, str]], size: int = 800) -> str:
    parts = []
    for title, text in pages:
        for i, c in enumerate(chunk(text, size)):
            parts.append(f"问：《{title[:60]}》相关内容（第{i + 1}段）是什么？\n答：{c}\n")
    return "\n".join(parts)


def ensure_bin(name: str) -> Path:
    p = BIN / (name + EXE)
    if not p.exists():
        sys.exit(f"缺少 {p}，请先运行 scripts/build-native.sh 或 scripts/build-native.ps1")
    return p


def run_stream(cmd: list[str]) -> int:
    proc = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, bufsize=1,
                            encoding="utf-8", errors="replace")
    assert proc.stdout is not None
    for line in proc.stdout:
        sys.stdout.write(line if line.endswith("\n") else line + "\n")
        sys.stdout.flush()
    return proc.wait()


def download(url: str) -> Path:
    name = url.split("?")[0].rstrip("/").rsplit("/", 1)[-1] or f"model-{int(time.time())}.gguf"
    if not name.endswith(".gguf"):
        name += ".gguf"
    target = MODELS / name
    if target.exists():
        return target
    print(f"下载模型 -> {target}")
    tmp = target.with_suffix(".part")
    urllib.request.urlretrieve(url, tmp)
    tmp.rename(target)
    return target


def to_f32(base: Path) -> Path:
    """只有 F32 权重能参与反向传播，量化模型先还原成 F32 再训练。"""
    if ".f32." in base.name:
        return base
    target = base.with_name(base.stem + ".f32.gguf")
    if target.exists():
        return target
    print("转换 F32 训练权重 …")
    code = run_stream([
        str(ensure_bin("llama-quantize")),
        "--allow-requantize", "--max-buffer-size", "256",
        str(base), str(target), "F32", str(os.cpu_count() or 4),
    ])
    if code != 0 or not target.exists():
        sys.exit("F32 转换失败")
    return target


def cmd_train(args) -> int:
    base = Path(args.base)
    if args.base.startswith("http"):
        base = download(args.base)
    if not base.exists():
        sys.exit(f"基座模型不存在: {base}")
    base = to_f32(base)

    pages = []
    for url in args.url:
        print(f"抓取 {url}")
        try:
            title, text = fetch(url)
        except Exception as e:  # noqa: BLE001
            print(f"  失败: {e}")
            continue
        if len(text) < 40:
            print("  内容过少，跳过")
            continue
        print(f"  标题: {title} / {len(text)} 字符")
        pages.append((title, text))
    if not pages:
        sys.exit("没有抓取到有效内容")

    dataset = build_dataset(pages, args.chunk)
    ds_path = MODELS / f"dataset-{int(time.time())}.txt"
    ds_path.write_text(dataset, encoding="utf-8")
    print(f"语料已生成: {ds_path} ({len(dataset)} 字符)")

    out = Path(args.out) if args.out else MODELS / f"trained-{int(time.time())}.gguf"
    n_threads = str(os.cpu_count() or 4)
    cmd = [
        str(ensure_bin("llama-finetune")),
        "-m", str(base),
        "-f", str(ds_path),
        "-o", str(out),
        "-c", str(args.ctx), "-b", str(args.ctx), "-ub", str(args.ctx),
        "-t", n_threads,
        "--epochs", str(args.epochs),
        "-opt", "sgd", "-lr", "1e-4", "-val-split", "0.0", "--seed", "42",
    ]
    print("开始训练:", " ".join(cmd))
    code = run_stream(cmd)
    if code != 0:
        sys.exit(f"训练失败，退出码 {code}")
    print(f"训练完成: {out}")
    return 0


def cmd_serve(args) -> int:
    model = Path(args.model)
    if not model.exists():
        sys.exit(f"模型不存在: {model}")
    cmd = [
        str(ensure_bin("llama-server")),
        "-m", str(model),
        "--host", args.host, "--port", str(args.port),
        "-c", str(args.ctx), "-t", str(os.cpu_count() or 4),
        "--jinja", "--no-warmup",
    ]
    print(f"OpenAI 兼容服务: http://{args.host}:{args.port}/v1")
    print("示例: curl http://127.0.0.1:%d/v1/chat/completions "
          "-H 'Content-Type: application/json' "
          "-d '{\"model\":\"local\",\"messages\":[{\"role\":\"user\",\"content\":\"你好\"}]}'" % args.port)
    return run_stream(cmd)


def main() -> int:
    ap = argparse.ArgumentParser(description="LocalLM 桌面端")
    sub = ap.add_subparsers(dest="cmd", required=True)

    t = sub.add_parser("train", help="从 URL 训练模型")
    t.add_argument("--base", required=True, help="基座 gguf 路径或下载链接")
    t.add_argument("--url", action="append", required=True, help="可重复传入多个链接")
    t.add_argument("--out", default=None)
    t.add_argument("--epochs", type=int, default=1)
    t.add_argument("--ctx", type=int, default=512)
    t.add_argument("--chunk", type=int, default=800)
    t.set_defaults(func=cmd_train)

    s = sub.add_parser("serve", help="启动 OpenAI 兼容服务")
    s.add_argument("--model", required=True)
    s.add_argument("--host", default="127.0.0.1")
    s.add_argument("--port", type=int, default=8080)
    s.add_argument("--ctx", type=int, default=2048)
    s.set_defaults(func=cmd_serve)

    args = ap.parse_args()
    return args.func(args)


if __name__ == "__main__":
    raise SystemExit(main())
