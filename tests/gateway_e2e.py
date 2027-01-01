#!/usr/bin/env python3
"""网关端到端测试：跑真实的 ServerMain（容器/无界面入口），只把 llama-server
和 whisper-cli 换成测试替身，验证各端共用的那套 HTTP 能力是否正常：

- /health、/v1/models（别名、视觉、ctx、gpu 元数据）
- /v1/chat/completions：鉴权、按 model 路由、别名重写、思考链路注入、
  联网搜索字段剥离与上下文注入、SSE 透传
- /v1/audio/transcriptions：multipart 与裸 body、text/json 两种格式、whisper 参数
- /v1/train：状态查询、鉴权、缺语料 400、未知基座 404、缺训练器 503、停止
- CORS / OPTIONS、未知模型 404、无模型 503

用法：python3 tests/gateway_e2e.py [-v]
需要先有可运行的桌面 jar（desktop/build/libs/LocalLM-*.jar），
也可用 LOCALLM_JAR 指定路径。
"""
import json
import os
import shutil
import socket
import subprocess
import sys
import tempfile
import time
import http.client
import urllib.parse
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
FAKES = Path(__file__).resolve().parent / "fakes"
VERBOSE = "-v" in sys.argv
KEY = "test-key-123"

passed = []
failed = []


def check(name, ok, detail=""):
    if ok:
        passed.append(name)
        print(f"  \033[1;32m✔\033[0m {name}")
    else:
        failed.append((name, detail))
        print(f"  \033[1;31m✘\033[0m {name}" + (f"\n      {detail}" if detail else ""))


def free_port():
    s = socket.socket()
    s.bind(("127.0.0.1", 0))
    p = s.getsockname()[1]
    s.close()
    return p


def find_jar():
    if os.environ.get("LOCALLM_JAR"):
        return Path(os.environ["LOCALLM_JAR"])
    for pattern in ("LocalLM-linux-x64.jar", "LocalLM-linux.jar", "LocalLM-*.jar"):
        for p in (ROOT / "desktop" / "build" / "libs").glob(pattern):
            if "win" in p.name or "macos" in p.name:
                continue
            return p
    return None


def req(port, method, path, body=None, headers=None):
    conn = http.client.HTTPConnection("127.0.0.1", port, timeout=60)
    h = dict(headers or {})
    if body is not None and "Content-Type" not in h:
        h["Content-Type"] = "application/json"
    data = body if isinstance(body, (bytes, type(None))) else json.dumps(body).encode()
    conn.request(method, path, body=data, headers=h)
    r = conn.getresponse()
    payload = r.read()
    info = {"status": r.status, "headers": dict(r.getheaders()), "raw": payload}
    info["text"] = payload.decode("utf-8", "replace")
    try:
        info["json"] = json.loads(payload) if payload else {}
    except json.JSONDecodeError:
        info["json"] = {}
    conn.close()
    return info


def chat(port, model, stream=False, extra=None, key=KEY):
    body = {"model": model, "messages": [{"role": "user", "content": "你好"}], "stream": stream}
    body.update(extra or {})
    headers = {"Content-Type": "application/json"}
    if key:
        headers["Authorization"] = f"Bearer {key}"
    return req(port, "POST", "/v1/chat/completions", body, headers)


def echo_of(text):
    """从回复里取出假后端回显的请求（SSE 时取最后一个 content 分片）"""
    if text.lstrip().startswith("data:"):
        for line in text.splitlines():
            if not line.startswith("data:"):
                continue
            payload = line[5:].strip()
            if payload == "[DONE]":
                continue
            try:
                obj = json.loads(payload)
            except json.JSONDecodeError:
                continue
            content = (obj.get("choices") or [{}])[0].get("delta", {}).get("content")
            if content:
                return json.loads(content)
        return {}
    try:
        obj = json.loads(text)
        return json.loads(obj["choices"][0]["message"]["content"])
    except Exception:
        return {}


def sse_events(text):
    """把 SSE 正文里的每个 data: 分片解析成对象（跳过 [DONE]）"""
    out = []
    for line in text.splitlines():
        line = line.strip()
        if not line.startswith("data:"):
            continue
        payload = line[5:].strip()
        if not payload or payload == "[DONE]":
            continue
        try:
            out.append(json.loads(payload))
        except json.JSONDecodeError:
            continue
    return out


def first_choice(obj):
    choices = obj.get("choices") or []
    return choices[0] if choices else {}


def multipart(fields, files):
    boundary = "----locallmtest"
    out = b""
    for k, v in fields.items():
        out += (f"--{boundary}\r\nContent-Disposition: form-data; name=\"{k}\"\r\n\r\n{v}\r\n").encode()
    for k, (name, data) in files.items():
        out += (
            f"--{boundary}\r\nContent-Disposition: form-data; name=\"{k}\"; filename=\"{name}\"\r\n"
            f"Content-Type: application/octet-stream\r\n\r\n"
        ).encode() + data + b"\r\n"
    out += f"--{boundary}--\r\n".encode()
    return out, f"multipart/form-data; boundary={boundary}"


def main():
    # LOCALLM_CLASSPATH 用于只重编译了改动类的情况（把补丁目录排在 jar 前面）
    classpath = os.environ.get("LOCALLM_CLASSPATH")
    if not classpath:
        jar = find_jar()
        if not jar or not jar.exists():
            print("找不到桌面 jar（desktop/build/libs/LocalLM-linux-*.jar），先构建再跑；或用 LOCALLM_JAR / LOCALLM_CLASSPATH 指定")
            return 2
        classpath = str(jar)

    work = Path(tempfile.mkdtemp(prefix="locallm-e2e-"))
    (work / "bin").mkdir()
    (work / "models").mkdir()
    (work / "logs").mkdir()

    for src, dst in ((FAKES / "llama_server.py", "llama-server"), (FAKES / "whisper_cli.py", "whisper-cli")):
        target = work / "bin" / dst
        shutil.copy(src, target)
        target.chmod(0o755)
    for name in ("fake-alpha-0.5b-q4_k_m.gguf", "fake-beta-f32.gguf", "mmproj-fake-alpha.gguf", "ggml-tiny.bin"):
        (work / "models" / name).write_bytes(b"GGUF" + name.encode())

    port = free_port()
    whisper_log = work / "whisper.log"
    env = dict(os.environ)
    env.update({
        "LOCALLM_PORT": str(port),
        "LOCALLM_API_KEY": KEY,
        "LOCALLM_MODELS": "alpha=fake-alpha-0.5b-q4_k_m.gguf,beta=fake-beta-f32.gguf",
        "LOCALLM_CTX": "2048",
        "WHISPER_LOG": str(whisper_log),
        "FAKE_LOG": str(work / "fake.log"),
    })
    log = open(work / "server.out", "wb")
    proc = subprocess.Popen(
        ["java", "-Xmx512m", "-Djava.awt.headless=true", f"-Dlocallm.home={work}",
         "-cp", classpath, "io.locallm.desktop.ServerMain"],
        cwd=str(work), env=env, stdout=log, stderr=subprocess.STDOUT,
    )

    base = f"http://127.0.0.1:{port}"
    try:
        ready = False
        for _ in range(120):
            if proc.poll() is not None:
                break
            try:
                if req(port, "GET", "/health")["status"] == 200:
                    models = req(port, "GET", "/v1/models")
                    if len((models.get("json") or {}).get("data") or []) >= 2:
                        ready = True
                        break
            except OSError:
                pass
            time.sleep(0.5)
        if not ready:
            print("网关没起来，日志：")
            print((work / "server.out").read_text(errors="replace")[-3000:])
            return 2

        print("== 健康检查与模型列表")
        h = req(port, "GET", "/health")
        check("/health 返回 ok", h["status"] == 200 and h["json"].get("status") == "ok", h["text"][:200])
        check("/health 带模型数", h["json"].get("models") == 2, h["text"][:200])

        m = req(port, "GET", "/v1/models")
        data = (m.get("json") or {}).get("data") or []
        ids = sorted(d.get("id") for d in data)
        check("/v1/models 免鉴权可读", m["status"] == 200, m["text"][:200])
        check("/v1/models 列出两个别名", ids == ["alpha", "beta"], str(ids))
        by_id = {d["id"]: d for d in data}
        check("视觉模型标记（mmproj 配对）", by_id.get("alpha", {}).get("locallm", {}).get("vision") is True,
              json.dumps(by_id.get("alpha", {}), ensure_ascii=False)[:300])
        check("非视觉模型不误标", by_id.get("beta", {}).get("locallm", {}).get("vision") is False,
              json.dumps(by_id.get("beta", {}), ensure_ascii=False)[:300])
        check("/v1/models 带 ctx", by_id.get("alpha", {}).get("locallm", {}).get("ctx") == 2048,
              json.dumps(by_id.get("alpha", {}), ensure_ascii=False)[:200])
        check("/v1/models 声明思考与搜索",
              all(by_id[a]["locallm"].get("reasoning") and by_id[a]["locallm"].get("web_search") for a in ids))
        check("/v1/models 声明检索方式",
              all(by_id[a]["locallm"].get("web_search_modes") == ["pre", "think"] for a in ids),
              json.dumps(by_id[ids[0]]["locallm"], ensure_ascii=False)[:300])
        check("实例端口各不相同", len({d.get("port") for d in data}) == 2, str([d.get("port") for d in data]))
        alpha_meta = by_id.get("alpha", {}).get("locallm", {})
        beta_meta = by_id.get("beta", {}).get("locallm", {})
        check("/v1/models 带量化标签", alpha_meta.get("quant") == "Q4_K_M", json.dumps(alpha_meta, ensure_ascii=False))
        check("/v1/models 带参数量", alpha_meta.get("params") == "0.5B", json.dumps(alpha_meta, ensure_ascii=False))
        check("/v1/models 带体积",
              isinstance(alpha_meta.get("size_bytes"), int) and alpha_meta.get("size_bytes") > 0
              and bool(alpha_meta.get("size")), json.dumps(alpha_meta, ensure_ascii=False))
        check("量化模型标不可训练", alpha_meta.get("trainable") is False, json.dumps(alpha_meta, ensure_ascii=False))
        check("F32 模型标可训练", beta_meta.get("trainable") is True, json.dumps(beta_meta, ensure_ascii=False))
        check("/v1/models 带 GPU 后端", alpha_meta.get("backend") == "cpu", json.dumps(alpha_meta, ensure_ascii=False))

        root = req(port, "GET", "/")
        eps = (root.get("json") or {}).get("endpoints") or []
        check("根路径给出接口清单", root["status"] == 200 and "/v1/audio/transcriptions" in eps, root["text"][:300])

        print("== 鉴权")
        no_key = chat(port, "alpha", key=None)
        check("缺 API Key 被拒 401", no_key["status"] == 401, no_key["text"][:200])
        wrong = req(port, "POST", "/v1/chat/completions",
                    {"model": "alpha", "messages": []}, {"Authorization": "Bearer wrong"})
        check("错误 API Key 被拒 401", wrong["status"] == 401, wrong["text"][:200])

        print("== 路由与请求改写")
        a = chat(port, "alpha")
        ea = echo_of(a["text"])
        check("按 model 路由到 alpha", a["status"] == 200 and ea.get("alias") == "alpha",
              f'{a["status"]} {ea}')
        b = chat(port, "beta")
        eb = echo_of(b["text"])
        check("按 model 路由到 beta", eb.get("alias") == "beta", str(eb)[:300])
        check("模型名改写为实例别名", eb.get("model") == "beta", str(eb.get("model")))
        check("思考链路默认开启", (eb.get("thinking") or {}).get("enable_thinking") is True, str(eb.get("thinking")))
        check("reasoning_format=deepseek", eb.get("reasoning_format") == "deepseek", str(eb.get("reasoning_format")))
        check("API Key 转发给后端", eb.get("auth") == f"Bearer {KEY}", str(eb.get("auth")))
        check("用户消息原样转发",
              (eb.get("messages") or [{}])[-1].get("content") == "你好", str(eb.get("messages"))[:300])

        local = echo_of(chat(port, "local")["text"])
        check("model=local 落到第一个实例", local.get("alias") == "alpha", str(local)[:200])

        nf = chat(port, "不存在")
        check("未知模型 404 + model_not_found",
              nf["status"] == 404 and (nf["json"].get("error") or {}).get("code") == "model_not_found",
              nf["text"][:300])

        print("== 流式透传（SSE 按 OpenAI 规范收口）")
        s = chat(port, "alpha", stream=True)
        check("SSE 状态 200", s["status"] == 200, str(s["status"]))
        check("SSE 使用 chunked", (s["headers"].get("Transfer-Encoding") or "").lower() == "chunked",
              str(s["headers"]))
        check("SSE 含 reasoning_content 分片", '"reasoning_content"' in s["text"], s["text"][:200])
        check("SSE 以 [DONE] 收尾", s["text"].rstrip().endswith("data: [DONE]"), s["text"][-120:])
        check("SSE 内容可解析", echo_of(s["text"]).get("alias") == "alpha", s["text"][:300])
        events = sse_events(s["text"])
        check("分片 object 为 chat.completion.chunk",
              bool(events) and all(e.get("object") == "chat.completion.chunk" for e in events),
              json.dumps(events[:1], ensure_ascii=False)[:300])
        check("首包下发 role=assistant",
              (first_choice(events[0]).get("delta") or {}).get("role") == "assistant" if events else False,
              json.dumps(events[:1], ensure_ascii=False)[:300])
        check("每个分片都带 finish_reason 字段",
              bool(events) and all("finish_reason" in first_choice(e) for e in events),
              json.dumps(events[-1:], ensure_ascii=False)[:300])
        check("结束分片 finish_reason=stop",
              any(first_choice(e).get("finish_reason") == "stop" for e in events),
              json.dumps([first_choice(e).get("finish_reason") for e in events])[:300])
        check("分片带 id 与 created",
              bool(events) and bool(events[0].get("id")) and isinstance(events[0].get("created"), int)
              and events[0].get("model") == "alpha", json.dumps(events[:1], ensure_ascii=False)[:300])

        su = chat(port, "alpha", stream=True, extra={"stream_options": {"include_usage": True}})
        evu = sse_events(su["text"])
        check("include_usage 时最后补 usage 分片",
              bool(evu) and evu[-1].get("usage") is not None and evu[-1].get("choices") == [],
              json.dumps(evu[-1:], ensure_ascii=False)[:300])

        print("== 非流式响应规范")
        ns = chat(port, "alpha")
        nc = first_choice(ns.get("json") or {})
        check("object=chat.completion", (ns.get("json") or {}).get("object") == "chat.completion",
              ns["text"][:200])
        check("message.role=assistant", (nc.get("message") or {}).get("role") == "assistant",
              json.dumps(nc, ensure_ascii=False)[:200])
        check("finish_reason=stop", nc.get("finish_reason") == "stop",
              json.dumps(nc, ensure_ascii=False)[:200])
        check("响应带 id 与 created",
              bool((ns.get("json") or {}).get("id")) and isinstance((ns.get("json") or {}).get("created"), int),
              ns["text"][:200])

        print("== messages / content 兼容")
        auth = {"Authorization": f"Bearer {KEY}"}

        def post_chat(payload):
            return req(port, "POST", "/v1/chat/completions", payload, auth)

        nested = post_chat({
            "model": "alpha", "messages": [
                {"role": "user", "content": [[{"type": "text", "text": "嵌套数组问句"}]]},
            ],
        })
        msgs_n = echo_of(nested["text"]).get("messages") or []
        check("多层数组 content 拍平成字符串",
              bool(msgs_n) and msgs_n[-1].get("content") == "嵌套数组问句", json.dumps(msgs_n, ensure_ascii=False)[:300])

        multi = post_chat({
            "model": "alpha", "messages": [{
                "role": "user",
                "content": [
                    {"type": "text", "text": "这张图是什么"},
                    {"type": "image_url", "image_url": {"url": "data:image/png;base64,AAA"}},
                ],
            }],
        })
        parts = (echo_of(multi["text"]).get("messages") or [{}])[-1].get("content")
        check("多模态数组原样保留",
              isinstance(parts, list) and len(parts) == 2 and parts[0].get("type") == "text",
              str(parts)[:300])

        no_role = post_chat({"model": "alpha", "messages": [{"content": "没有 role"}]})
        msgs_r = echo_of(no_role["text"]).get("messages") or []
        check("缺 role 时按 user 补",
              bool(msgs_r) and msgs_r[-1].get("role") == "user", json.dumps(msgs_r, ensure_ascii=False)[:200])

        empty_msgs = post_chat({"model": "alpha", "messages": []})
        check("空 messages 返回 400 + param=messages",
              empty_msgs["status"] == 400
              and ((empty_msgs.get("json") or {}).get("error") or {}).get("param") == "messages",
              empty_msgs["text"][:300])

        one_model = req(port, "GET", "/v1/models/alpha")
        check("GET /v1/models/<id> 返回单个模型",
              one_model["status"] == 200 and (one_model.get("json") or {}).get("id") == "alpha",
              one_model["text"][:200])
        check("模型对象字段符合规范",
              (one_model.get("json") or {}).get("object") == "model"
              and bool((one_model.get("json") or {}).get("owned_by")), one_model["text"][:200])

        print("== 流式 + 联网搜索")
        sw = chat(port, "alpha", stream=True, extra={"web_search": True})
        check("流式下联网搜索仍 200", sw["status"] == 200, sw["text"][:200])
        check("流式响应带 X-LocalLM-Search 头",
              (sw["headers"].get("X-LocalLM-Search") or "").startswith("mode="),
              sw["headers"].get("X-LocalLM-Search") or str(sw["headers"]))
        check("流式仍按规范收尾（finish_reason + [DONE]）",
              any(first_choice(e).get("finish_reason") == "stop" for e in sse_events(sw["text"]))
              and sw["text"].rstrip().endswith("data: [DONE]"), sw["text"][-160:])

        print("== 联网搜索")
        ws = chat(port, "alpha", extra={"web_search": True})
        ews = echo_of(ws["text"])
        check("web_search 字段不转发给模型", ews.get("web_search") is None and not ews.get("web_search_variants"),
              str(ews)[:300])
        msgs = ews.get("messages") or []
        if len(msgs) > 1 and (msgs[0] or {}).get("role") == "system":
            check("搜索上下文注入为 system 消息", "搜索" in (msgs[0].get("content") or "") or len(msgs[0]["content"]) > 20,
                  (msgs[0].get("content") or "")[:200])
        else:
            print("  · 搜索没拿到结果（网络受限），跳过注入断言")
        plain = chat(port, "alpha")
        check("不带 web_search 时不注入 system", len(echo_of(plain["text"]).get("messages") or []) == 1,
              str(echo_of(plain["text"]).get("messages"))[:200])

        print("== 边想边搜（think）")
        th = chat(port, "alpha", extra={
            "web_search": True,
            "web_search_mode": "think",
            "web_search_rounds": 3,
            "web_search_results": 2,
        })
        eth = echo_of(th["text"])
        check("think 模式仍返回 200", th["status"] == 200, th["text"][:200])
        check("think 参数不转发给模型", not eth.get("web_search_variants"),
              str(eth.get("web_search_variants")))
        hdr = th["headers"].get("X-LocalLM-Search") or ""
        check("think 模式带 X-LocalLM-Search 头", hdr.startswith("mode=think"), hdr or str(th["headers"]))
        check("响应头带轮数/检索词数/字数",
              all(k in hdr for k in ("rounds=", "queries=", "chars=")), hdr)
        rows = []
        for p in sorted(work.glob("fake.log.*")):
            rows += [json.loads(x) for x in p.read_text(encoding="utf-8").splitlines() if x.strip()]
        plans = [r for r in rows if r.get("planning")]
        check("think 模式触发检索规划", len(plans) >= 1,
              json.dumps(rows[-3:], ensure_ascii=False)[:300])
        if plans:
            check("检索规划关思考且短输出",
                  (plans[-1].get("thinking") or {}).get("enable_thinking") is False
                  and plans[-1].get("max_tokens") == 120,
                  json.dumps(plans[-1], ensure_ascii=False)[:300])
            check("检索规划请求也剥掉了搜索字段", plans[-1].get("search_keys") == [],
                  json.dumps(plans[-1], ensure_ascii=False)[:300])
        pre = chat(port, "alpha", extra={"web_search": True})
        phdr = pre["headers"].get("X-LocalLM-Search") or ""
        check("默认 pre 模式标 mode=pre", phdr.startswith("mode=pre"), phdr or str(pre["headers"]))
        edge = chat(port, "alpha", extra={"web_search": True, "web_search_mode": "think",
                                         "web_search_rounds": 99, "web_search_results": 99})
        check("轮数/条数越界不报错（夹到上限）", edge["status"] == 200, edge["text"][:200])

        print("== CORS")
        opt = req(port, "OPTIONS", "/v1/chat/completions", headers={"Origin": "http://x"})
        check("OPTIONS 返回 204", opt["status"] == 204, str(opt["status"]))
        check("CORS 放行任意来源",
              opt["headers"].get("Access-Control-Allow-Origin") == "*", str(opt["headers"]))
        check("CORS 允许 Authorization",
              "authorization" in (opt["headers"].get("Access-Control-Allow-Headers") or "").lower(),
              str(opt["headers"]))

        print("== 链路日志")
        time.sleep(0.3)  # 网关是响应写完才记日志，给最后那个 OPTIONS 一点落库时间
        auth = {"Authorization": f"Bearer {KEY}"}
        lg = req(port, "GET", "/v1/logs", headers=auth)
        rows = (lg.get("json") or {}).get("data") or []
        check("/v1/logs 返回记录", lg["status"] == 200 and len(rows) > 0, lg["text"][:300])
        chats = [r for r in rows if r.get("path") == "/v1/chat/completions"]
        check("记录了对话请求", len(chats) >= 3, str(len(chats)))
        alpha = [r for r in chats if r.get("model") == "alpha" and r.get("status") == 200]
        check("日志带模型名与状态", len(alpha) >= 1, json.dumps(chats[-1:], ensure_ascii=False)[:300])
        if alpha:
            r0 = alpha[-1]
            check("日志带来源 IP", r0.get("source") == "127.0.0.1", str(r0.get("source")))
            check("日志带耗时（毫秒整数）",
                  isinstance(r0.get("ms"), int) and r0.get("ms") >= 0, str(r0.get("ms")))
            check("日志带请求方法与时间戳",
                  r0.get("method") == "POST" and isinstance(r0.get("time"), int), json.dumps(r0))
        check("401 也进日志", any(r.get("status") == 401 for r in rows),
              str([r.get("status") for r in rows]))
        check("未知模型 404 进日志",
              any(r.get("status") == 404 and r.get("model") == "不存在" for r in rows),
              json.dumps([r for r in rows if r.get("status") == 404], ensure_ascii=False)[:300])
        check("OPTIONS 进日志", any(r.get("method") == "OPTIONS" and r.get("status") == 204 for r in rows),
              str([r.get("method") for r in rows]))
        check("/v1/logs 需要鉴权", req(port, "GET", "/v1/logs")["status"] == 401)
        one = req(port, "GET", "/v1/logs?limit=1", headers=auth)
        check("?limit 只取最近一条",
              len((one.get("json") or {}).get("data") or []) == 1,
              json.dumps(one.get("json"), ensure_ascii=False)[:200])

        print("== 语音转写")
        audio = b"RIFF" + b"\x00" * 200 + b"WAVEfmt "
        body, ctype = multipart({"language": "zh", "response_format": "json"}, {"file": ("a.wav", audio)})
        t = req(port, "POST", "/v1/audio/transcriptions", body,
                {"Content-Type": ctype, "Authorization": f"Bearer {KEY}"})
        text = (t.get("json") or {}).get("text") or ""
        check("multipart 转写返回 text", t["status"] == 200 and "本地模型转写结果" in text,
              f'{t["status"]} {t["text"][:300]}')
        check("日志噪声被过滤", "whisper_init" not in text and "decode_time" not in text and "[00:00" not in text,
              text[:300])
        check("whisper 收到 language=zh", whisper_log.exists() and '"zh"' in whisper_log.read_text(), "no whisper.log")

        r = req(port, "POST", "/v1/audio/transcriptions?response_format=text&language=en", audio,
                {"Content-Type": "application/octet-stream", "Authorization": f"Bearer {KEY}"})
        check("裸 body + response_format=text 返回纯文本",
              r["status"] == 200 and "本地模型转写结果" in r["text"]
              and "text/plain" in (r["headers"].get("Content-Type") or ""), f'{r["status"]} {r["text"][:200]}')
        args = json.loads(whisper_log.read_text().splitlines()[-1])
        check("whisper 参数跟随 language=en", "-l" in args and args[args.index("-l") + 1] == "en", str(args))

        empty = req(port, "POST", "/v1/audio/transcriptions", b"",
                    {"Content-Type": "application/octet-stream", "Authorization": f"Bearer {KEY}"})
        check("空音频 400", empty["status"] == 400, str(empty["status"]))

        print("== 训练接口")
        st = req(port, "GET", "/v1/train", headers=auth)
        body_st = st.get("json") or {}
        check("GET /v1/train 返回状态", st["status"] == 200 and body_st.get("object") == "train.status",
              st["text"][:200])
        check("状态含阶段与进度",
              body_st.get("stage") in ("idle", "prepare", "dataset", "training", "done", "error", "cancelled")
              and isinstance(body_st.get("progress"), int), json.dumps(body_st, ensure_ascii=False)[:300])
        check("状态含语料规模与参数",
              "chars" in body_st and "pages" in body_st and isinstance(body_st.get("options"), dict),
              json.dumps(body_st, ensure_ascii=False)[:300])
        check("状态含日志字段", isinstance(body_st.get("log"), str), str(type(body_st.get("log"))))
        check("/v1/train 需要鉴权", req(port, "GET", "/v1/train")["status"] == 401)

        no_corpus = req(port, "POST", "/v1/train", {"model": "alpha", "epochs": 1}, auth)
        check("没有语料回 400", no_corpus["status"] == 400
              and (no_corpus.get("json") or {}).get("error", {}).get("code") == "no_corpus",
              no_corpus["text"][:300])

        bad_model = req(port, "POST", "/v1/train",
                        {"model": "不存在", "text": "语料" * 40}, auth)
        check("未知基座回 404", bad_model["status"] == 404
              and (bad_model.get("json") or {}).get("error", {}).get("code") == "model_not_found",
              bad_model["text"][:300])

        start = req(port, "POST", "/v1/train",
                    {"model": "alpha", "urls": ["https://example.com/a"], "epochs": 2,
                     "lr": "2e-4", "optimizer": "adamw", "chunk_chars": 400}, auth)
        check("启动训练回 202 或明确说明缺训练器", start["status"] in (202, 503),
              f'{start["status"]} {start["text"][:300]}')
        if start["status"] == 503:
            check("缺训练器时提示二进制名与期望路径",
                  "llama-finetune" in start["text"] and "trainer_unavailable" in start["text"],
                  start["text"][:300])
            check("拒绝后状态仍是空闲", (req(port, "GET", "/v1/train", headers=auth)
                                        .get("json") or {}).get("busy") is False)
        stop = req(port, "POST", "/v1/train/stop", {}, auth)
        check("POST /v1/train/stop 返回状态", stop["status"] == 200
              and (stop.get("json") or {}).get("object") == "train.status", stop["text"][:200])
    finally:
        proc.terminate()
        try:
            proc.wait(timeout=20)
        except subprocess.TimeoutExpired:
            proc.kill()
        log.close()
        if VERBOSE:
            print("\n--- 服务端日志 ---")
            print((work / "server.out").read_text(errors="replace")[-4000:])
        shutil.rmtree(work, ignore_errors=True)

    print(f"\n网关端到端：{len(passed)} 通过，{len(failed)} 失败")
    for name, detail in failed:
        print(f"  失败：{name} | {detail}")
    return 0 if not failed else 1


if __name__ == "__main__":
    sys.exit(main())
