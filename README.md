# LocalLM

在自己设备上跑的本地大模型，兼容 OpenAI 接口，支持「给几个链接就自动训练」。当前提供 **Android** 与 **Windows** 两个可用版本，版本号统一为 **0.7.0**。

内核统一使用 [llama.cpp](https://github.com/ggml-org/llama.cpp)，语音转写使用 [whisper.cpp](https://github.com/ggml-org/whisper.cpp)，所以各平台推理质量一致，差别只在壳与加速后端。

---

## 功能

| 能力 | 说明 |
| --- | --- |
| 本地推理 | GGUF 模型完全跑在设备上，零网络依赖，流式输出 |
| OpenAI 兼容 | `http://127.0.0.1:8080/v1`：`/chat/completions`、`/completions`、`/models`、`/embeddings`、`/audio/transcriptions` |
| 局域网共享 | 绑定 `0.0.0.0` + `--api-key` 鉴权，同网段设备可直接调用 |
| 多实例服务 | 每个模型一个进程、各自端口与 GPU 开关，可同时对外提供多个模型 |
| 服务保活 | Android 前台服务 + CPU 唤醒锁；桌面端关闭窗口前进程常驻 |
| GPU 开关 | 实例级 `-ngl 99`；需要 Vulkan/CUDA 版内核，CPU 版会自动提示不可用 |
| URL 训练 | 粘贴链接 → 抓取清洗 → 生成问答语料 → 端上微调 → 自动切换新模型 |
| 多模态 | 图片（SmolVLM 系列）、视频（本地抽 4 帧，不依赖 ffmpeg）、语音（Voxtral-Mini-3B） |
| 语音转写 | 内置 whisper-cli，配 `ggml-tiny/base/small`（75–466 MB）即可离线转写 |
| 会话管理 | 多会话、新建/切换/清空/删除，本地持久化 |
| 推理过程 | R1 类模型思考内容单独折叠展示，可展开、可滚动 |
| Markdown | 代码块（语言标签/横向滚动/一键复制）、行内代码、粗斜体、列表、引用、表格 |

## 平台状态

| 平台 | 状态 | 说明 |
| --- | --- | --- |
| Android | ✅ 0.6.0 | arm64-v8a，minSdk 26，原生库内置在 APK |
| Windows | ✅ 0.6.0 | x64 免安装包，自带 JRE，CPU（AVX2）后端 |
| Linux / macOS | ⚠️ 部分 | 桌面端代码同源，替换 `bin/` 下的可执行文件即可跑 |
| iOS | ⏳ 未做 | 需 Xcode 壳 + 自签；App Store 不接受下载模型/端上训练 |
| 鸿蒙 NEXT | ⏳ 未做 | 纯血鸿蒙装不了 APK，需 ArkTS 重写壳；鸿蒙 4 及以下可用兼容层 |

GPU 加速：llama.cpp 支持 CUDA / Vulkan / Metal，本项目当前发行包均为 CPU 版；后端接入方式见下方「构建」一节。

---

## 下载

到 [Releases](https://github.com/wanan7379/LocalLM/releases) 下载对应产物：

- **Android**：`LocalLM-0.7.0-arm64-debug.apk`，`adb install -r` 或直接点击安装（允许未知来源）
- **Windows**：`LocalLM-0.7.0-win64.zip`（免安装）或 `LocalLM-0.7.0-win64.msi`（安装到 Program Files 并创建快捷方式），均自带 JRE

签名自 0.3.0 起固定，之后的版本可直接覆盖安装；0.2.0 及更早需先卸载。

---

## 快速开始

### Android

1. 「模型」页下载一个 gguf（8 GB 内存推荐 Qwen2.5-0.5B 的 Q4_K_M，约 469 MB）
2. 点「使用」切换为当前模型
3. 「服务」页「启动服务」
4. 「对话」页提问；顶部下拉可随时换模型

### Windows

1. 解压后运行「启动 LocalLM.bat」
2. 左侧「模型」页粘贴 gguf 地址下载，或把已有 gguf 放进 `models\` 目录
3. 「服务」页启动服务，回「对话」页使用
4. 「训练」页填链接即可在本机微调

---

## 把服务分享给别人

### 1. 局域网（最简单）

「服务」页：

1. 打开「允许局域网访问」（服务改为绑定 `0.0.0.0`）
2. 点「生成密钥」，得到 `sk-` 开头的随机 Key
3. 重启服务，页面会显示 `http://<内网IP>:8080/v1`

对方设备（同一 Wi-Fi）这样调用：

```python
from openai import OpenAI

client = OpenAI(base_url="http://192.168.1.23:8080/v1", api_key="sk-你的密钥")
resp = client.chat.completions.create(
    model="local",
    messages=[{"role": "user", "content": "你好"}],
)
print(resp.choices[0].message.content)
```

```bash
curl http://192.168.1.23:8080/v1/chat/completions \
  -H "Content-Type: application/json" \
  -H "Authorization: Bearer sk-你的密钥" \
  -d '{"model":"local","messages":[{"role":"user","content":"你好"}]}'
```

密钥校验由 llama-server 的 `--api-key` 负责：不带或不匹配返回 401。App 自身的对话/转写请求会自动带上同一个 Key，不会把自己挡在外面。

### 2. 跨公网

手机/PC 通常在 NAT 后面，直接暴露端口不可行，也不安全。建议：

- **Cloudflare Tunnel**：`cloudflared tunnel --url http://127.0.0.1:8080`，拿到 https 域名，自动 TLS
- **frp / ngrok**：把本地 8080 映射到公网，同样建议只暴露 https
- 务必保留 API Key，并定期更换；这是明文 HTTP 服务，公网务必套 TLS

### 3. 注意事项

- 单模型单实例，多人同时请求会排队，吞吐就是这台手机的算力
- Key 改动需重启服务生效
- 不要把端口直接映射到公网裸奔，密钥会明文传输

---

## 模型

### Android 内置目录（19 个，按体量分类）

| 类别 | 模型 |
| --- | --- |
| 轻量 ≤400M | SmolLM2-135M / 360M、Qwen3-0.6B |
| 主力 0.5–1.5B | Qwen2.5-0.5B、Qwen2.5-1.5B、Llama-3.2-1B |
| 更大 2–3B | Gemma-2-2B、Llama-3.2-3B、Qwen2.5-3B |
| 代码/推理 | Qwen2.5-Coder-1.5B、DeepSeek-R1-Distill-Qwen-1.5B |
| 视觉 | SmolVLM-256M、SmolVLM-500M、SmolVLM2-2.2B |
| 音频 | Voxtral-Mini-3B（约 3 GB，需 ≥4 GB 空闲内存） |

也可粘贴任意 gguf 地址，或从本地导入。

### 语音转写模型

「模型」页下载 `ggml-tiny.bin`（75 MB）/ `ggml-base.bin`（142 MB）/ `ggml-small.bin`（466 MB），
来源 `https://hf-mirror.com/ggerganov/whisper.cpp/resolve/main/`。

有了它，语音转写走本地 whisper-cli，不再需要 3B 音频模型。

---

## 端上训练

流程：链接 → 抓正文 → 按 600 字切块生成「问/答」语料 → `llama-finetune` 全参微调 → 产出新 gguf → 自动切换。

约束：

- llama.cpp 只对 F32 权重做反向传播，量化基座会先被还原成 F32
- 135M ≈ 540 MB 权重；0.5B ≈ 2.5 GB 权重 + 等量梯度
- 8 GB 内存机型建议 135M 级基座，App 内会显示参数量与内存占用
- Windows 端需要 `bin\llama-finetune.exe`（当前发行包未附带，可自行编译后放入）

---

## 构建

### Android

```bash
# 依赖：JDK 17、Android SDK 35、NDK r27（仅重编原生库时需要）
gradle :app:assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

原生可执行文件以 `lib*.so` 形式放在 `app/src/main/jniLibs/arm64-v8a/`，安装后从
`nativeLibraryDir` 以子进程方式执行（这是 Android 上跑 CLI 的合法路径）。

重编原生库：

```bash
ANDROID_NDK=/path/to/ndk ./scripts/build-android.sh arm64-v8a
```

### Windows（MSYS2 编译，推荐）

在 MSYS2 MINGW64 终端：

```bash
pacman -S --needed mingw-w64-x86_64-gcc mingw-w64-x86_64-cmake \
                  mingw-w64-x86_64-ninja git zip
./scripts/build-windows-msys2.sh
# 产物：dist/win64/{llama-server.exe, llama-quantize.exe, whisper-cli.exe}
```

脚本会把源码与构建目录放在仓库下的 `.vendor/`，不会污染仓库。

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

注意：mingw 的 `winnt.h` 没有 `THREAD_POWER_THROTTLING_STATE`，需把
`ggml/src/ggml-cpu/ggml-cpu.c` 里的 `#if _WIN32_WINNT >= 0x0602` 改成
`#if _WIN32_WINNT >= 0x0602 && !defined(__MINGW32__)`（MSYS2 脚本会自动处理）。

### 桌面壳（Compose Desktop）

```bash
gradle :desktop:fatJar -PdesktopTarget=win    # 或 linux
# 产物：desktop/build/libs/LocalLM-win.jar
```

Windows 发行包 = jar + 内置 JRE + `bin/` + `models/` + 启动脚本，压缩即用。

### 开启 GPU 加速

- **Vulkan**（Android / Windows / Linux 通用）：CMake 追加 `-DGGML_VULKAN=ON`，需要 `glslc` 与 Vulkan 头文件；运行加 `-ngl 99`
- **CUDA**（NVIDIA）：`-DGGML_CUDA=ON`，需 CUDA Toolkit，交叉编译困难，建议在 Windows 本机用 MSYS2 + CUDA 编
- **Metal**（macOS/iOS）：`-DGGML_METAL=ON`

当前发行包为 CPU 版；把编好的 `llama-server.exe`（或 Android 的 `libllamaserver.so`）替换到对应位置即可启用。

---

## 目录结构

```
app/                     Android 壳（Kotlin + Compose）
  src/main/java/io/locallm/app/
    engine/              服务进程、HTTP 客户端、模型与 whisper 管理
    chat/                会话持久化
    crawl/               链接抓取与清洗
    media/               录音、音频解码、视频抽帧
    train/               端上微调流水线
    ui/                  四个页面 + 主题 + Markdown 渲染
  src/main/jniLibs/      预编译原生可执行文件
desktop/                 Compose Desktop 壳（Windows/Linux/macOS）
scripts/                 原生库与 Windows 构建脚本
```

---

## 打包 MSI

```bash
python3 scripts/gen-wxs.py dist/LocalLM-0.7.0-win64.msi   # 生成 wxs
wixl -o dist/LocalLM-0.7.0-win64.msi dist/locallm.wxs      # Linux 上直接出 MSI
```

Windows 上也可以改用 WiX Toolset v3 的 `candle` + `light`，wxs 由同一脚本生成。

## 已知限制

- Android 仅 arm64-v8a；x86 模拟器无法运行
- 桌面端当前只有 CPU 后端，GPU 需自行替换二进制（开关已就位，编好 Vulkan/CUDA 版后即生效）
- 多实例目前 Android 端已支持；Windows 端已支持自定义端口、简化模型名与 GPU 开关，多实例待补齐
- MSI 由 wixl 生成，`Platform` 属性被忽略，实际按 x64 目录安装
- 训练只支持全参微调（llama-finetune），不支持 LoRA
- 服务是单进程单模型，切换模型需重启服务
- 语音大模型（Voxtral）在 8 GB 手机上大概率内存不足，建议用 whisper 小模型做转写

## License

[MIT](LICENSE)
