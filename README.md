# LocalLM

在**自己设备上**跑的大模型：本地推理、OpenAI 兼容接口、给几个链接就能微调。
Android 与 Windows 双端可用，版本号统一为 **0.8.0**。

推理内核统一用 [llama.cpp](https://github.com/ggml-org/llama.cpp)，语音转写用 [whisper.cpp](https://github.com/ggml-org/whisper.cpp)，
所以各平台模型行为一致，差异只在壳层与加速后端。

---

## 目录

- [功能](#功能)
- [平台支持](#平台支持)
- [下载与安装](#下载与安装)
- [快速开始](#快速开始)
- [本地服务](#本地服务)
  - [多实例与自定义端口](#多实例与自定义端口)
  - [统一入口（多模型聚合）](#统一入口多模型聚合)
  - [模型名](#模型名)
  - [分享给别人用（API Key）](#分享给别人用api-key)
  - [跨公网](#跨公网)
- [模型](#模型)
- [多模态](#多模态)
- [端上训练](#端上训练)
- [自动更新](#自动更新)
- [构建](#构建)
- [目录结构](#目录结构)
- [已知限制](#已知限制)
- [License](#license)

---

## 功能

| 能力 | 说明 |
| --- | --- |
| 本地推理 | GGUF 完全跑在设备上，零网络依赖，SSE 流式输出 |
| OpenAI 兼容 | `/v1/chat/completions`、`/completions`、`/models`、`/embeddings`、`/audio/transcriptions` |
| 多实例 | 每个模型一个进程，端口独立、GPU 开关独立，可同时对外提供多个模型 |
| 统一入口 | 网关端口（默认 `8080`）聚合所有实例：`/v1/models` 一次列出全部模型，按 `model` 名自动路由 |
| 线程分摊 | 总核数按实例数平分，多个实例同时跑不会互相抢线程 |
| 自动更新 | Android 从 GitHub Releases 检查、下载并覆盖安装；Windows 检查后下载安装包 |
| 自定义端口 | 新增实例时指定；冲突自动 +1 |
| 模型名简化 | `--alias` 传给 llama-server，`/v1/models` 不再返回绝对路径 |
| GPU 开关 | 实例级 `-ngl 99`，启动时用 `--list-devices` 探测后端是否可用 |
| 局域网共享 | 绑定 `0.0.0.0` + `--api-key`，同网段设备直接调用 |
| 服务保活 | Android：前台服务 + CPU 唤醒锁；桌面：进程常驻 |
| URL 训练 | 链接 → 抓正文 → 生成问答语料 → 全参微调 → 自动切换新模型 |
| 多模态 | 图片（SmolVLM）、视频（本地抽 4 帧）、语音（Voxtral） |
| 语音转写 | 内置 whisper-cli，配 75–466 MB 小模型即可离线转写 |
| 会话管理 | 多会话新建/切换/清空/删除，本地持久化 |
| 推理过程 | R1 类模型思考内容折叠展示，流式中也能展开、可滚动 |
| Markdown | 代码块（语言标签/横滚/复制）、行内代码、粗斜体、列表、引用、表格 |

---

## 平台支持

| 平台 | 状态 | 形态 |
| --- | --- | --- |
| Android | ✅ 0.8.0 | `arm64-v8a`，minSdk 26，原生库内置 APK |
| Windows | ✅ 0.8.0 | 免安装 zip / MSI，自带 JRE 17，x64 |
| Linux / macOS | ⚠️ 部分 | 桌面端同源，替换 `bin/` 下可执行文件即可运行 |
| iOS | ⏳ 未做 | 需 Xcode 壳 + 自签；商店不接受下载模型与端上训练 |
| 鸿蒙 NEXT | ⏳ 未做 | 需 ArkTS 重写壳；鸿蒙 4 及以下可用兼容层装 APK |

GPU：llama.cpp 支持 CUDA / Vulkan / Metal。发行包内是 **CPU（AVX2）** 版；
GPU 开关与探测已就位，替换成 Vulkan/CUDA 版二进制即生效，详见[构建](#构建)。

---

## 下载与安装

到 [Releases](https://github.com/wanan7379/LocalLM/releases) 取对应产物：

| 产物 | 用法 |
| --- | --- |
| `LocalLM-0.8.0-arm64-debug.apk` | `adb install -r`，或手机点击安装（允许未知来源） |
| `LocalLM-0.8.0-win64.zip` | 解压，双击「启动 LocalLM.bat」 |
| `LocalLM-0.8.0-win64.msi` | 安装到 `Program Files\LocalLM`，创建桌面/开始菜单快捷方式 |

Android 自 0.3.0 起签名固定，可直接覆盖升级；0.2.0 及更早需先卸载（会清数据）。

---

## 快速开始

### Android

1. 「模型」页下载一个 gguf —— 8 GB 内存推荐 `Qwen2.5-0.5B-Instruct Q4_K_M`（469 MB）
2. 点「使用」设为当前模型
3. 「服务」页「新增服务」→ 选模型 → 端口 8081 → 「添加并启动」
4. 「对话」页提问；顶部下拉随时换模型

### Windows

1. 运行「启动 LocalLM.bat」（或安装 MSI 后用快捷方式）
2. 左侧「模型」页粘贴 gguf 地址下载，或直接把 gguf 丢进 `models\`
3. 「服务」页填端口 → 启动
4. 「对话」「训练」页开始用

---

## 本地服务

### 多实例与自定义端口

Android「服务」页：

- **新增服务**：选模型 → 填端口 → 可选 GPU → 「添加并启动」
- **实例列表**：每个实例显示「简化名 · 端口 · CPU/GPU · 状态」，可单停、移除
- **全部停止**：一键收掉所有进程
- **端口**：实例端口从 `8081` 起，与网关端口（`8080`）冲突或已被占用时自动 +1
- **线程**：每个实例的线程数 = 设备核数 ÷ 实例数（上限 6），避免多实例同时抢满 CPU

端口冲突时会自动往后找可用端口。实例间互不影响：一个模型加载失败不会影响其他实例。

Windows 端当前为单实例 + 自定义端口 + 简化模型名 + GPU 开关，多实例在下一版补齐。

### 统一入口（多模型聚合）

以前每个 `llama-server` 只认识自己的模型，所以连哪个端口就只能看到一个模型。
0.8.0 在 App 内加了一个轻量网关（默认 `8080`），对外只暴露一个入口：

- 有实例启动时网关自动开启，「服务」页可以改端口、关闭、复制 Base URL
- `GET /v1/models` 合并所有运行中实例的简化名
- `POST /v1/chat/completions` 读取请求体里的 `model`，转发到对应实例；SSE 边收边发，不缓冲
- 未知的 `model`（例如 `local`）回落到第一个运行中的实例
- 鉴权、局域网开关与实例一致：开 `0.0.0.0` 后同网段可用，带 `Authorization: Bearer <key>`

```bash
curl http://127.0.0.1:8080/v1/models
# {"object":"list","data":[
#   {"id":"qwen2.5-0.5b-instruct","port":8081,...},
#   {"id":"llama-3.2-1b-instruct","port":8082,...}]}

curl http://127.0.0.1:8080/v1/chat/completions \
  -H "Content-Type: application/json" \
  -d '{"model":"qwen2.5-0.5b-instruct","messages":[{"role":"user","content":"你好"}]}'
```

实例端口仍然可以单独访问（每个端口只认自己的模型），适合排查问题。

### 模型名

启动时传 `--alias`，把 `DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf` 简化为
`deepseek-r1-distill-qwen-1.5b`（去掉量化后缀与扩展名）。所以：

```bash
curl http://127.0.0.1:8080/v1/models
# {"data":[{"id":"deepseek-r1-distill-qwen-1.5b", ...}]}
```

调用时 `model` 字段填这个简化名即可，填 `local` 也能被接受。
连着网关（`8080`）时，`/v1/models` 返回的是所有运行中实例的简化名合集。

### 分享给别人用（API Key）

Android「服务 → 分享给别人用」：

1. 打开「允许局域网访问」（服务从 `127.0.0.1` 改绑 `0.0.0.0`）
2. 「生成密钥」—— `SecureRandom` 生成 `sk-` 前缀 24 字节串，作为 `--api-key` 传给 llama-server
3. **重启实例**让主机/密钥变更生效
4. 页面会显示 `http://<内网IP>:<端口>/v1`，连同 Key 一起发给对方

对方这样调：

```python
from openai import OpenAI

client = OpenAI(base_url="http://192.168.1.23:8080/v1", api_key="sk-你的密钥")
print(client.chat.completions.create(
    model="deepseek-r1-distill-qwen-1.5b",
    messages=[{"role": "user", "content": "你好"}],
).choices[0].message.content)
```

```bash
curl http://192.168.1.23:8080/v1/chat/completions \
  -H "Content-Type: application/json" \
  -H "Authorization: Bearer sk-你的密钥" \
  -d '{"model":"local","messages":[{"role":"user","content":"你好"}]}'
```

不带或带错 Key 返回 401。App 自己的对话与转写请求会自动带同一个 Bearer 头，不会把自己锁在外面。

### 跨公网

设备通常在大内网，直接映射端口不可行也不安全，建议：

- **Cloudflare Tunnel**：`cloudflared tunnel --url http://127.0.0.1:8080`，拿到 https 域名
- **frp / ngrok**：映射本地端口，同样只暴露 https
- 必须保留 API Key 并定期轮换——本地服务是明文 HTTP，公网必须套 TLS

注意：单实例只有一个模型在算，多人并发会排队，吞吐上限就是设备算力。

---

## 模型

### Android 内置目录（19 个，按体量分组）

| 分类 | 模型 |
| --- | --- |
| 轻量 ≤400M | SmolLM2-135M / 360M、Qwen3-0.6B |
| 主力 0.5–1.5B | Qwen2.5-0.5B、Qwen2.5-1.5B、Llama-3.2-1B |
| 更大 2–3B | Gemma-2-2B、Llama-3.2-3B、Qwen2.5-3B |
| 代码/推理 | Qwen2.5-Coder-1.5B、DeepSeek-R1-Distill-Qwen-1.5B |
| 视觉 | SmolVLM-256M、SmolVLM-500M、SmolVLM2-2.2B |
| 音频 | Voxtral-Mini-3B（约 3 GB，需 ≥4 GB 空闲内存） |

也可以粘贴任意 gguf 地址，或从系统文件选择器导入。

「已下载」列表只显示可作为对话模型的 gguf：视觉模型的 `mmproj-*.gguf` 投影文件会自动下载，
但不会出现在列表里（它们只是附属文件，选中会启动失败）；whisper 的 `.bin` 也只在语音转写区显示。

### 选型建议

- 8 GB 内存手机：Qwen2.5-0.5B / Qwen3-0.6B 的 Q4
- 12 GB 以上：Llama-3.2-3B / Qwen2.5-3B 的 Q4，加载慢但可用
- 视觉问答：SmolVLM-256M 最快，2.2B 效果更好
- 语音：优先 whisper 小模型做转写；要“听懂并回答”才需要 Voxtral

### 语音转写模型

「模型」页下载 `ggml-tiny.bin`(75 MB) / `ggml-base.bin`(142 MB) / `ggml-small.bin`(466 MB)，
来源 `https://hf-mirror.com/ggerganov/whisper.cpp/resolve/main/`。

whisper 模型下载完成后只会刷新语音转写区，**不会**被设为当前对话模型，也不会进入对话模型列表；
当前选中的 gguf 保持不变。下载后语音转写走本地 `whisper-cli`，不需要加载 3B 音频大模型。

---

## 多模态

| 输入 | 实现 |
| --- | --- |
| 图片 | 最多 4 张，896px/JPEG85 转 base64，`image_url` 格式 |
| 视频 | `MediaMetadataRetriever` 抽 4 帧（10%/35%/60%/85%），作为 4 张图发送；不需要 ffmpeg |
| 语音 | 录音 16 kHz 单声道 → WAV；`MediaCodec` 解码本地音频文件；`input_audio` 发送 |
| 转写 | 录音结束自动调 `/v1/audio/transcriptions` 或本地 whisper-cli，结果填进输入框 |

附件可混合（图片 + 视频 + 语音同时发），随消息持久化到会话。

---

## 端上训练

流程：链接 → 抓正文 → 按 600 字切块生成「问/答」语料 → `llama-finetune` 全参微调 → 产出新 gguf → 自动切换。

约束：

- llama.cpp 只对 F32 权重做反向传播，量化基座会先还原成 F32
- 135M ≈ 540 MB 权重；0.5B ≈ 2.5 GB 权重 + 等量梯度
- 8 GB 内存机型建议 135M 级基座；训练前会停掉服务实例释放内存
- Windows 包已内置 `bin\llama-finetune.exe`；Android 用内置 `libllamafinetune.so`

> 注：`llama-finetune` 已被上游移除（llama.cpp #8669），本项目用的是删除前提交 `be6d7c079^` 交叉编译的版本。

---

## 自动更新

两端都从同一份 GitHub Releases 取版本，不再手动对版本号：

- **Android**：「模型 → 版本与更新」会检查 `api.github.com/repos/wanan7379/LocalLM/releases/latest`，
  和 `versionName` 逐段比较；有新版就下载 release 里的 `.apk`，经 `FileProvider` 拉起系统安装器覆盖安装
  （首次需要在系统里允许「安装未知应用」）。
- **Windows**：「服务 → 版本与更新」检查后下载 `.msi`（没有 MSI 时退回 `.zip`）到 `~/Downloads`，
  然后交给系统默认方式打开安装。

检查失败常见原因：网络不通 GitHub API、代理拦截、当前版本已是最新。

---

## 构建

### Android

```bash
# 依赖：JDK 17、Android SDK 35、NDK r27（仅重编原生库时）
gradle :app:assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

原生可执行文件以 `lib*.so` 形式放在 `app/src/main/jniLibs/arm64-v8a/`，
安装后从 `nativeLibraryDir` 以子进程执行（Android 上跑 CLI 的合法路径）。

```bash
ANDROID_NDK=/path/to/ndk ./scripts/build-android.sh arm64-v8a
```

### Windows（MSYS2，推荐）

MSYS2 MINGW64 终端：

```bash
pacman -S --needed mingw-w64-x86_64-gcc mingw-w64-x86_64-cmake \
                  mingw-w64-x86_64-ninja git zip
./scripts/build-windows-msys2.sh
# 产物：dist/win64/{llama-server.exe, llama-quantize.exe, whisper-cli.exe}
```

脚本把源码与构建目录放在 `.vendor/`（已 gitignore），并自动打上 mingw 缺少
`THREAD_POWER_THROTTLING_STATE` 的补丁。

### Windows（Linux 交叉编译）

```bash
apt-get install -y mingw-w64 cmake ninja-build
cmake -B build-win -G Ninja \
  -DCMAKE_SYSTEM_NAME=Windows \
  -DCMAKE_C_COMPILER=x86_64-w64-mingw32-gcc \
  -DCMAKE_CXX_COMPILER=x86_64-w64-mingw32-g++ \
  -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF \
  -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF -DLLAMA_CURL=OFF \
  -DLLAMA_BUILD_TESTS=OFF -DLLAMA_BUILD_EXAMPLES=OFF \
  -DCMAKE_EXE_LINKER_FLAGS="-static -static-libgcc -static-libstdc++"
cmake --build build-win --target llama-server llama-quantize -j
```

`ggml/src/ggml-cpu/ggml-cpu.c` 里的 `#if _WIN32_WINNT >= 0x0602` 需改成
`#if _WIN32_WINNT >= 0x0602 && !defined(__MINGW32__)`（MSYS2 脚本会自动处理）。

### 桌面壳

```bash
gradle :desktop:fatJar -PdesktopTarget=win    # 或 linux
# 产物：desktop/build/libs/LocalLM-win.jar
```

Windows 发行包 = `LocalLM.jar` + 内置 JRE + `bin/` + `models/` + 启动脚本。

### 打包 MSI

```bash
python3 scripts/gen-wxs.py dist/LocalLM-0.8.0-win64.msi   # 递归生成 wxs
wixl -o dist/LocalLM-0.8.0-win64.msi dist/locallm.wxs      # Linux 上直接出 MSI
```

Windows 上也可用 WiX Toolset v3 的 `candle` + `light` 处理同一份 wxs。

### 开启 GPU 加速

| 后端 | CMake 参数 | 备注 |
| --- | --- | --- |
| Vulkan | `-DGGML_VULKAN=ON` | 需 `glslc` 与 Vulkan 头；跨平台通用 |
| CUDA | `-DGGML_CUDA=ON` | 需 CUDA Toolkit，建议本机编译 |
| Metal | `-DGGML_METAL=ON` | macOS / iOS |

编好后替换 `bin\llama-server.exe`（Android 替换 `libllamaserver.so`），App 里的 GPU 开关会自动变可用。

---

## 目录结构

```
app/                          Android 壳（Kotlin + Compose）
  src/main/java/io/locallm/app/
    engine/                   多实例服务管理、HTTP 客户端、模型与 whisper
    chat/                     会话持久化
    crawl/                    链接抓取与清洗
    media/                    录音、音频解码、视频抽帧
    train/                    端上微调流水线
    ui/                       四个页面 + 主题 + Markdown 渲染
  src/main/jniLibs/arm64-v8a/ 预编译原生可执行文件
desktop/                      Compose Desktop 壳（Windows/Linux/macOS）
scripts/                      原生库构建、Windows MSYS2 构建、MSI 生成
```

本地构建环境（都已在 `.gitignore` 中，不进仓库）：

- `.vendor/`：llama.cpp / whisper.cpp 源码与构建目录
- `.toolchain/`：SDK 等下载缓存
- `keystore/`、`keystore.properties`：Android 签名（**务必不要提交**）

---

## 已知限制

- Android 仅 `arm64-v8a`，x86 模拟器无法运行
- 两端发行包为 CPU 后端，GPU 需自行替换二进制
- Windows 端多实例待补齐（当前单实例 + 端口/别名/GPU）
- 统一入口网关目前只在 Android 端（Windows 端单实例，直连端口即可）
- Android 端多实例受内存限制：同时加载多个 3B 模型会 OOM，建议 1 个大模型或 2 个小模型
- 训练只支持全参微调，不支持 LoRA
- 切换模型不会自动迁移正在进行的对话上下文
- MSI 由 wixl 生成，`Platform` 属性被忽略（实际仍装到 `Program Files`）
- Windows 打包件未在真机安装验证，如遇启动失败请看 `logs\`

## License

[MIT](LICENSE)
