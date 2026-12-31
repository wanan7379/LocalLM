# LocalLM

在手机本地跑大模型，并且**用几个网址就能训练它**。

内核基于 [llama.cpp](https://github.com/ggml-org/llama.cpp)，同一套 C++ 代码可覆盖 Android / iOS / macOS / Linux / Windows。
本仓库当前交付 **Android 版**（可训练 + OpenAI 兼容服务），桌面端提供同流程的命令行脚本。

## 功能

- **本地推理**：GGUF 模型完全跑在设备上，无网络依赖，支持流式输出
- **多模态**：图片（SmolVLM 256M/500M/2.2B）、语音（Voxtral-Mini-3B，支持录音与本地音频文件）、视频（本地抽 4 帧送视觉模型，不依赖 ffmpeg）
- **语音转写**：`/v1/audio/transcriptions`，录音结束自动转文字填入输入框
- **多会话**：会话列表、新建、切换、清空、删除，本地持久化（`sessions.json`）
- **推理过程**：R1 类模型会先输出思考内容，界面里可折叠展开「思考过程」
- **URL 训练**：粘贴若干链接 → 自动抓取清洗 → 生成问答语料 → 端上微调 → 自动切换新模型
- **OpenAI 兼容服务**：`http://127.0.0.1:8080/v1`，可直接用 OpenAI SDK / curl 调用
- **模型目录**：内置 19 个常用 gguf（135M ~ 3B），按体量分类，支持自定义链接与本地导入

## 架构

```
┌──────────────── Android App (Kotlin + Compose) ────────────────┐
│  对话  │  训练  │  服务  │  模型                                  │
└───┬────┴───┬───┴───┬───┴───┬───────────────────────────────────┘
    │        │       │       │
    │   UrlCrawler   │   ModelStore（下载 / 导入 / 当前模型）
    │        │       │       │
    │   TrainManager │   ServerManager ──► 127.0.0.1:8080/v1
    │        │       │       │
┌───▼────────▼───────▼───────▼───────────────────────────────────┐
│ 原生层（NDK 交叉编译，静态链接，arm64-v8a）                      │
│  libllamafinetune.so   libllamaquantize.so   libllamaserver.so  │
└────────────────────────────────────────────────────────────────┘
```

原生二进制以 `lib*.so` 命名打入 APK，安装后从 `nativeLibraryDir` 以子进程方式执行；
服务与训练都通过 `ProcessBuilder` 拉起，日志以行（`\n` 与进度条的 `\r`）实时回流到界面。

## 快速开始

### 安装现成 APK

到 [Releases](https://github.com/wanan7379/LocalLM/releases) 下载最新 `LocalLM-*-arm64-debug.apk`：

```bash
adb install LocalLM-0.2.0-arm64-debug.apk
```

要求：Android 8.0（API 26）及以上，arm64 设备。

### 从源码构建

原生库已随仓库提供，正常只需要构建 APK：

```bash
# 需要 JDK 17、Android SDK（platform 35 / build-tools 35）
echo "sdk.dir=$ANDROID_HOME" > local.properties
gradle :app:assembleDebug          # 或直接用 Android Studio 打开
```

重新编译原生库（NDK r27+）：

```bash
ANDROID_NDK=/path/to/ndk ./scripts/build-android.sh arm64-v8a
```

## 使用流程

1. **模型** → 选一个模型下载（8 GB 机型建议 Qwen2.5-0.5B 或 Qwen3-0.6B 的 Q4）
2. **训练** → 粘贴链接 → 调轮数/上下文 → 开始训练（进度、loss 实时显示）
3. **服务** → 启动服务，得到 `http://127.0.0.1:8080/v1`
4. **对话** → 直接开聊，或让其他 App 通过 HTTP 调用

### OpenAI 兼容接口

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/v1/models` | 模型列表 |
| POST | `/v1/chat/completions` | 对话（支持流式） |
| POST | `/v1/completions` | 文本补全 |
| POST | `/v1/embeddings` | 向量 |

```bash
curl http://127.0.0.1:8080/v1/chat/completions \
  -H "Content-Type: application/json" \
  -d '{"model":"local","messages":[{"role":"user","content":"你好"}]}'
```

```python
from openai import OpenAI
client = OpenAI(base_url="http://127.0.0.1:8080/v1", api_key="none")
print(client.chat.completions.create(
    model="local",
    messages=[{"role": "user", "content": "你好"}],
).choices[0].message.content)
```

## 关于端上训练

llama.cpp 的反向传播只作用在 **F32 权重**上，所以量化模型会先用 `llama-quantize --outtype F32`
还原成 F32 再训练（App 内自动完成，产物缓存在应用私有目录）。由此带来两个现实约束：

| 基座 | F32 权重 | 训练时大致内存 | 建议 |
| --- | --- | --- | --- |
| SmolLM2-135M | ~540 MB | ~1.5 GB | 最稳，任何 6 GB 机型可跑 |
| Qwen2.5-0.5B | ~2.5 GB | ~5 GB | 8 GB 以上机型 |
| 1.5B 及以上 | ≥6 GB | ≥12 GB | 不建议在手机训练 |

训练是**全参微调**（SGD + 交叉熵），全部在本机完成，不上传任何数据。

## 支持的模型

内置目录覆盖：SmolLM2-135M/360M、Qwen3-0.6B、Qwen2.5-0.5B/1.5B/3B、Llama-3.2-1B/3B、
gemma-2-2b、Qwen2.5-Coder-1.5B、DeepSeek-R1-Distill-Qwen-1.5B（Q4 与 F16 两种量化）。
只要是 llama.cpp 支持的 GGUF，都可以用「自定义下载」或「本地导入」加入。

> 仓库不分发模型权重。模型版权归各自作者所有，使用时请遵守对应许可（Qwen 系列 Apache-2.0，
> Llama 系列 Meta Llama License 等）。

## 其他平台

| 平台 | 现状 |
| --- | --- |
| Android | ✅ 本仓库，可训练 + 服务 |
| macOS / Linux / Windows | ✅ `desktop/locallm.py`，同一训练流程；先跑 `scripts/build-native.sh` / `build-native.ps1` |
| iOS | ⚠️ 需 Xcode 壳，核心 C++ 一致；商店政策限制「端上下载模型/训练」，一般走自签 |
| HarmonyOS NEXT | ⚠️ 不能装 APK，需 ArkTS + 同一套 NDK 原生库重写壳；鸿蒙 4 及以下可用兼容层安装本 APK |

桌面端用法：

```bash
python3 desktop/locallm.py train --base model-f16.gguf --url https://example.com/a --url https://example.com/b
python3 desktop/locallm.py serve --model desktop/models/trained-xxx.gguf --port 8080
```

## 目录结构

```
app/src/main/java/io/locallm/app/
├── crawl/UrlCrawler.kt      抓取 + 清洗 + 分块 + 语料构造
├── engine/
│   ├── Native.kt            原生二进制定位与子进程封装
│   ├── ModelStore.kt        模型下载 / 导入 / 选择
│   ├── ServerManager.kt     llama-server 生命周期（OpenAI 接口）
│   ├── ChatClient.kt        SSE 流式对话客户端
│   └── GgufMeta.kt          GGUF 头解析（参数量 / 量化类型）
├── train/TrainManager.kt    训练流水线
└── ui/                      Compose 界面
app/src/main/jniLibs/arm64-v8a/   预编译原生二进制
scripts/                          原生库构建脚本
desktop/                          桌面端命令行
```

## License

[MIT](LICENSE)。内置的 llama.cpp 二进制遵循其 MIT 协议。
