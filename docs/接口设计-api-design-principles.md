# 接口设计（api-design-principles）

> 产出方式：按 `skills/api-design-principles/SKILL.md` 的 REST 设计原则整理。
> 对照实现：`main` 的 `docs/服务与接口.md`（v0.10.1）。本文是 Flutter 版**客户端与服务端两侧共同遵守**的契约。

## 1. 范围

Flutter 版涉及两套接口：

| 接口 | 提供方 | 消费方 | 说明 |
| --- | --- | --- | --- |
| 本地聚合网关 `/v1/*` | Flutter 桌面/Android 端（P2 实现） | 自家 UI、第三方 OpenAI 客户端 | 与 `main` 行为逐条对齐 |
| 上游服务调用 | 被连的机器（`main` 或 Flutter 版） | iOS/鸿蒙等纯客户端端 | 客户端只按本文调用 |

两套共用同一份契约，所以**客户端与网关不要各写一套解析逻辑**：
错误体、SSE 分片、`/v1/models` 结构都由 `lib/core/net/` 统一处理。

## 2. 设计原则落地

| 原则 | 本项目的做法 |
| --- | --- |
| 资源化路径 | `/v1/models`、`/v1/logs`、`/v1/audio/transcriptions`、`/v1/train`；只有 chat 沿用 OpenAI 的动作式路径 |
| 版本固定 | 路径固定 `/v1`；破坏性变更另开 `/v2`，`/v1` 只增不改 |
| 字段容错 | 请求侧未知字段透传给模型实例；响应侧未识别字段忽略，不抛异常 |
| 一致的错误体 | 所有错误都是 `{"error": {"message","type","param","code"}}` |
| 幂等 | `GET` 全幂等；`POST /v1/train` 非幂等（重复启动返回 `409`）；`POST /v1/train/stop` 幂等 |
| 鉴权最小面 | `/v1/models`、`/health` 免鉴权，其余要 `Authorization: Bearer sk-...` |
| 可观测 | 每次请求落一条链路日志，`X-Request-Id` 随响应返回，便于与日志对齐 |

## 3. 通用约定

### 3.1 请求头

| 头 | 必需 | 说明 |
| --- | --- | --- |
| `Content-Type: application/json` | JSON 请求必需 | 语音转写用 `multipart/form-data` |
| `Authorization: Bearer sk-...` | 需要鉴权的接口 | 缺失或错误 → `401` |
| `Accept: text/event-stream` | 流式可选 | 不传也会按 `stream` 字段判断 |
| `X-Request-Id` | 可选 | 客户端可自带，服务端没收到就生成 |

### 3.2 错误体

```json
{
  "error": {
    "message": "模型 qwen-2.5-0.5b-instruct 不存在或未运行，可用模型：llama-3.2-1b-instruct",
    "type": "invalid_request_error",
    "param": "model",
    "code": "model_not_found"
  }
}
```

| 场景 | 状态码 | `type` | `code` | `param` |
| --- | --- | --- | --- | --- |
| 密钥缺失/错误 | 401 | `invalid_request_error` | `invalid_api_key` | — |
| `messages` 为空或不是数组 | 400 | `invalid_request_error` | `missing_required_parameter` | `messages` |
| 请求体不是合法 JSON | 400 | `invalid_request_error` | `invalid_json` | — |
| 模型不存在或未运行 | 404 | `invalid_request_error` | `model_not_found` | `model` |
| 没有实例在跑 | 503 | `service_unavailable` | `no_instance` | — |
| 训练器/whisper 模型缺失 | 503 | `service_unavailable` | `backend_missing` | — |
| 已有训练任务 | 409 | `conflict` | `train_busy` | — |
| 语料不足 | 400 | `invalid_request_error` | `corpus_too_small` | `files` |
| 上游超时 | 504 | `service_unavailable` | `upstream_timeout` | — |

客户端映射规则：`401` → 「密钥不对」、`404` → 「模型不存在」、`503` → 「没有实例在跑」、
`504` → 「上游超时，稍后重试」，其余显示 `message` 原文。

### 3.3 一致性要求

- 响应一律 UTF-8 JSON；流式用 `text/event-stream`。
- 时间戳统一毫秒（`created`、日志 `time`）。
- 体积字段同时给字节数（`size_bytes`）与可读串（`size`）。
- 布尔能力位命名统一 `locallm.*`，不往顶层塞自定义字段。

## 4. 接口清单

### 4.1 `GET /health`

```json
{ "status": "ok", "instances": 2, "gateway": "0.1.0" }
```

免鉴权，用于「测试连接」的轻量探活。

### 4.2 `GET /v1/models`

```json
{
  "object": "list",
  "data": [
    {
      "id": "qwen-2.5-0.5b-instruct",
      "object": "model",
      "created": 1735689600,
      "owned_by": "locallm",
      "port": 8081,
      "locallm": {
        "vision": false, "gpu": true, "backend": "vulkan", "ctx": 4096,
        "quant": "Q4_K_M", "params": "0.5B",
        "size_bytes": 397807200, "size": "379 MB",
        "trainable": false, "reasoning": true,
        "web_search": true, "web_search_modes": ["pre", "think"]
      }
    }
  ]
}
```

- 免鉴权；合并所有运行中实例，按 `id` 去重。
- 客户端据 `locallm.vision` 决定图片入口、`reasoning` 决定思考开关、`trainable` 决定能否当训练基座。

### 4.3 `GET /v1/models/{id}`

单个模型对象，字段与列表元素一致；不存在 → `404 model_not_found`。

### 4.4 `POST /v1/chat/completions`

请求（只列本项目用到的字段，其余透传）：

| 字段 | 类型 | 默认 | 说明 |
| --- | --- | --- | --- |
| `model` | string | `local` | 实例简化名；`local`/`auto`/`default`/空 → 第一个实例 |
| `messages` | array | — | 必需，非空；`content` 支持字符串/数组/多层数组 |
| `stream` | bool | `true` | 是否 SSE |
| `temperature` | number | 0.7 | |
| `max_tokens` | int | 768 | 兼容 `n_predict` |
| `top_p` | number | 0.95 | |
| `top_k` | int | 40 | |
| `min_p` | number | 0.05 | |
| `repeat_penalty` | number | 1.1 | |
| `presence_penalty` / `frequency_penalty` | number | 0 | |
| `seed` | int | 随机 | |
| `stop` | string \| array | — | |
| `chat_template_kwargs` | object | `{"enable_thinking":true}` | |
| `reasoning_format` | string | `deepseek` | `none` 关闭思考 |
| `stream_options.include_usage` | bool | false | 流式末片带 `usage` |
| `web_search` | bool | false | 兼容 `webSearch`、`locallm_web_search` |
| `web_search_mode` | string | `pre` | `pre` 或 `think` |
| `web_search_rounds` | int | 2 | 1–5，越界收回 |
| `web_search_results` | int | 3 | 1–8，越界收回 |

非流式响应：

```json
{
  "id": "chatcmpl-1735689600123",
  "object": "chat.completion",
  "created": 1735689600123,
  "model": "qwen-2.5-0.5b-instruct",
  "choices": [{
    "index": 0,
    "message": { "role": "assistant", "content": "你好", "reasoning_content": "..." },
    "finish_reason": "stop"
  }],
  "usage": { "prompt_tokens": 12, "completion_tokens": 34, "total_tokens": 46 }
}
```

### 4.5 流式（SSE）契约

事件顺序不可变，客户端按此状态机消费：

| 序号 | 事件 | 必需 | 处理 |
| --- | --- | --- | --- |
| 1 | `data: {...,"choices":[{"delta":{"role":"assistant"},"finish_reason":null}]}` | 是（上游没有就补） | 建 assistant 气泡 |
| 2..n | `data: {...,"choices":[{"delta":{"content":"…"},"finish_reason":null}]}` | 至少一片 | 追加正文；`delta.reasoning_content` 追加到思考块 |
| n+1 | （可选）`data: {...,"choices":[],"usage":{...}}` | `include_usage: true` 时 | 记录用量 |
| n+2 | `data: {...,"choices":[{"delta":{},"finish_reason":"stop"}]}` | 是 | 结束该轮 |
| n+3 | `data: [DONE]` | 是 | 关闭连接 |

每片信封字段：`id`、`object: chat.completion.chunk`、`created`、`model`。

客户端容错（必须实现）：

- `delta.content` 可能是数组 → 拍平成字符串；
- 同一片里 `role` 与 `content` 同时出现 → 先建角色再追加；
- 缺 `finish_reason: stop` 直接收到 `[DONE]` → 按正常结束处理；
- 无关事件（`: keep-alive` 注释行、`event:` 行）忽略。

### 4.6 `GET /v1/logs`

```
GET /v1/logs?limit=50
```

```json
{"object":"list","data":[
  {"time":1735689600000,"source":"192.168.1.9","method":"POST",
   "path":"/v1/chat/completions","model":"qwen-2.5-0.5b-instruct","status":200,"ms":812}
]}
```

- 需鉴权；默认最近 200 条，`limit` 取 1–200。
- 客户端「清空」只清本地展示，不动服务端缓冲（服务端环形缓冲自动淘汰）。

### 4.7 `POST /v1/audio/transcriptions`

`multipart/form-data`：

| 字段 | 必需 | 说明 |
| --- | --- | --- |
| `file` | 是 | `wav`/`mp3`/`flac` |
| `language` | 否 | 默认 `auto` |
| `response_format` | 否 | `json`（默认）或 `text` |

```json
{ "text": "转写结果" }
```

无 whisper 模型 → `503 backend_missing`。

### 4.8 训练接口

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| `GET` | `/v1/train` | 查状态 |
| `POST` | `/v1/train` | 启动，成功 `202` |
| `POST` | `/v1/train/stop` | 停止，幂等 |

状态体：

```json
{
  "running": true, "stage": "finetune", "progress": 0.42,
  "message": "第 3/8 轮", "loss": 1.234, "pages": 52, "chars": 184320,
  "log": ["..."],
  "model": "qwen-2.5-0.5b-instruct"
}
```

启动请求体：

```json
{
  "model": "qwen-2.5-0.5b-instruct",
  "files": ["/abs/corpus.txt"], "urls": ["https://example.com/a"], "text": "粘贴正文",
  "epochs": 3, "ctx": 2048, "lr": 0.0001, "optimizer": "adamw",
  "seed": 42, "threads": 4, "chunk_chars": 1024, "segments_per_source": 200
}
```

`stage` 取值：`idle` / `prepare` / `quantize` / `finetune` / `done` / `failed` / `stopped`。
客户端轮询间隔 1s，面板关闭即停止轮询。

## 5. 客户端调用策略

| 关注点 | 策略 |
| --- | --- |
| 超时 | 普通请求 30s；对话非流式 120s；流式按「首包 60s、片间 60s」 |
| 重试 | 仅 `GET` 与幂等读接口重试 1 次（指数退避 300ms）；`POST` 不自动重试 |
| 鉴权 | Key 从设置读，`dio` 拦截器统一加 `Authorization` |
| 日志 | 每个请求记方法/路径/耗时/状态到本地环形缓冲，与服务端 `/v1/logs` 一起展示 |
| 取消 | 流式用 `CancelToken`，「停止」即取消并保留已收内容 |

## 6. 版本与兼容

- `/v1` 字段只增不减；新增能力放在 `locallm.*` 下，不改顶层语义。
- 客户端遇到未知 `locallm` 字段忽略，不因缺字段崩溃（全部按可空处理）。
- 网关对 llama-server 的补丁属于实现细节，不暴露新字段给第三方客户端。

## 7. 自检

- [x] 每个端点有方法、路径、请求、响应、错误
- [x] 错误码与 `main` 一致，状态码语义到位
- [x] SSE 契约按顺序可测
- [x] 版本策略明确
- [x] 鉴权范围最小化
