# LocalLM

在**自己设备上**跑的大模型：本地推理、OpenAI 兼容接口、给几个链接就能微调。
Android、Windows、Linux、macOS、HarmonyOS、iOS 六端可用，版本号统一为 **0.9.1**。

推理内核统一用 [llama.cpp](https://github.com/ggml-org/llama.cpp)，语音转写用 [whisper.cpp](https://github.com/ggml-org/whisper.cpp)，
所以各平台模型行为一致，差异只在壳层与加速后端。

---

## 目录

- [功能](#功能)
- [平台支持](#平台支持)
- [下载与安装](#下载与安装)
- [快速开始](#快速开始)
- [GPU 加速](#gpu-加速)
- [本地服务](#本地服务)
  - [多实例与自定义端口](#多实例与自定义端口)
  - [统一入口（多模型聚合）](#统一入口多模型聚合)
  - [模型名](#模型名)
  - [分享给别人用（API Key）](#分享给别人用api-key)
  - [跨公网](#跨公网)
- [模型](#模型)（清单见 [docs/模型列表.md](docs/模型列表.md)）
- [多模态](#多模态)
- [端上训练](#端上训练)
- [自动更新](#自动更新)
- [构建](#构建)
- [一键安装脚本](#一键安装脚本)
- [目录结构](#目录结构)
- [已知限制](#已知限制)
- [更新日志](#更新日志)（见 [docs/更新日志.md](docs/更新日志.md)）
- [License](#license)

---

## 功能

| 能力 | 说明 |
| --- | --- |
| 本地推理 | GGUF 完全跑在设备上，零网络依赖，SSE 流式输出 |
| OpenAI 兼容 | `/v1/chat/completions`、`/completions`、`/models`、`/embeddings`、`/audio/transcriptions` |
| 多实例 | 每个模型一个进程，端口独立、GPU 开关独立，可同时对外提供多个模型 |
| 统一入口 | 网关端口（默认 `8080`）聚合所有实例：`/v1/models` 一次列出全部模型，按 `model` 名自动路由；对话页的下拉直接显示聚合结果 |
| 线程分摊 | 总核数按实例数平分，多个实例同时跑不会互相抢线程 |
| 自定义端口 | 实例从 `8081` 起，冲突或与网关撞端口时自动 +1 |
| 模型名简化 | `--alias` 传给 llama-server，`/v1/models` 不再返回绝对路径 |
| GPU 加速 | 两端发行包内置 **Vulkan** 后端，自动探测设备，启动失败自动回退 CPU |
| 局域网共享 | 只有网关绑 `0.0.0.0` 并校验 API Key，实例始终留在本机回环 |
| 服务保活 | Android：前台服务 + CPU 唤醒锁（服务存续期间持有）；通知栏显示在跑几个模型 |
| 日志 | 每个实例独立日志（可切换查看/复制）+ 应用运行/报错日志（落盘 `logs/app.log`） |
| 自动更新 | 两端都从 GitHub Releases 检查版本、下载并安装 |
| URL 训练 | 链接 → 抓正文 → 生成问答语料 → 全参微调 → 自动切换新模型；训练基座可单独选 |
| 多模态 | 图片（最多 9 张，SmolVLM）、视频（本地抽 4 帧）、语音（Voxtral） |
| 语音转写 | 内置 whisper-cli，配 75–466 MB 小模型即可离线转写；stdout/stderr 分离，不会把 whisper 日志混进正文 |
| 会话管理 | 多会话新建/切换/清空/删除，本地持久化 |
| 推理过程 | R1 类模型思考内容折叠展示，流式中也能展开、可滚动 |
| Markdown | 代码块（语言标签/横滚/复制）、行内代码、粗体/斜体/删除线、有序与无序列表、任务列表、引用、真实列布局表格、分隔线、链接 |

---

## 平台支持

| 平台 | 状态 | 形态 |
| --- | --- | --- |
| Android | ✅ 0.9.1 | `arm64-v8a`，minSdk 26，原生库内置 APK |
| Windows | ✅ 0.9.1 | 免安装 zip / MSI，自带 JRE 17，x64 |
| Linux | ✅ 0.9.1 | `deb` / `rpm` / `pkg.tar.zst`，x64 与 arm64 各一份，自带 JRE 17 |
| macOS | ✅ 0.9.1 | `pkg` / `dmg`，Apple Silicon（arm64）与 Intel（x64）各一份，自带 JRE 17 |
| HarmonyOS NEXT | ⚠️ 0.9.1 | `harmony/` ArkTS 工程，需 DevEco Studio 构建签名；通过 HTTP 调本机/局域网服务 |
| iOS | ✅ 0.9.1 | `ios/` Xcode 工程（SwiftUI），需自签安装；作为局域网/公网客户端 |
| 鸿蒙 4 及以下 | ✅ 兼容 | 可用兼容层直接装 Android APK |

各端能力对齐情况（0.9.1）：

| 能力 | Android | Windows/Linux/macOS | HarmonyOS | iOS |
| --- | --- | --- | --- | --- |
| 端上推理 / 下载模型 | ✅ | ✅ | ➖ 仅客户端 | ➖ 仅客户端 |
| 多实例 + 统一入口网关 | ✅ | ✅ | ➖ | ➖ |
| 思考链路（`reasoning_content`） | ✅ | ✅ | ✅ | ✅ |
| 局域网 / 公网开放 + API Key | ✅ | ✅ | ➖ 连别人 | ➖ 连别人 |
| 语音转写 / 图片 | ✅ | ✅（macOS 用音频模型） | ➖ | ➖ |
| 联网搜索 | ✅ | ✅ | ✅ 走服务端 | ✅ 走服务端 |
| 端上训练 | ✅ | ➖ | ➖ | ➖ |

---

## 下载与安装

到 [Releases](https://github.com/wanan7379/LocalLM/releases) 取对应产物：

| 产物 | 用法 |
| --- | --- |
| `LocalLM-0.9.1-arm64-debug.apk` | `adb install -r`，或手机点击安装（允许未知来源） |
| `LocalLM-0.9.1-win64.zip` | 解压，双击「启动 LocalLM.bat」 |
| `LocalLM-0.9.1-win64.msi` | 安装到 `Program Files\LocalLM`，创建桌面/开始菜单快捷方式 |
| `LocalLM-0.9.1-linux-x64.deb` / `.rpm` / `.pkg.tar.zst` | Debian/Ubuntu、Fedora/RHEL/openSUSE、Arch 系，装在 `/usr/lib/locallm` |
| `LocalLM-0.9.1-linux-arm64.deb` / `.rpm` / `.pkg.tar.zst` | 同上，适配 64 位 ARM 机器（如树莓派 4/5、ARM 服务器） |
| `LocalLM-0.9.1-macos-arm64.dmg` / `.pkg` | Apple Silicon（M1/M2/M3/M4），拖入「应用程序」或双击安装 |
| `LocalLM-0.9.1-macos-x64.dmg` / `.pkg` | Intel Mac |

Android 自 0.3.0 起签名固定，可直接覆盖升级；0.2.0 及更早需先卸载（会清数据）。

Linux 安装：

```bash
sudo dpkg -i LocalLM-0.9.1-linux-x64.deb          # Debian / Ubuntu
sudo rpm -i  LocalLM-0.9.1-linux-x64.rpm          # Fedora / RHEL / openSUSE
sudo pacman -U LocalLM-0.9.1-linux-x64.pkg.tar.zst  # Arch / Manjaro
locallm                                            # 从终端或应用菜单启动
```

程序文件在 `/usr/lib/locallm`（只读），模型、日志与会话写在
`$XDG_DATA_HOME/locallm`（默认 `~/.local/share/locallm`），卸载包不会删数据。

macOS 安装：

```bash
# 方式一：pkg（推荐，自动装到 /Applications 并处理权限）
sudo installer -pkg LocalLM-0.9.1-macos-arm64.pkg -target /
# 方式二：dmg（挂载后把 LocalLM 拖进「应用程序」）
open LocalLM-0.9.1-macos-arm64.dmg
```

首次打开会被 Gatekeeper 拦下（未做 Apple 公证），右键「打开」或在
「系统设置 → 隐私与安全性」里点「仍要打开」。Intel Mac 换成 `macos-x64`。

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

### Linux

1. 用上面的 `dpkg -i` / `rpm -i` / `pacman -U` 装好包，运行 `locallm`
2. 「模型」页粘贴 gguf 地址下载，或放进 `~/.local/share/locallm/models/`
3. 「服务」页填端口 → 启动
4. 「对话」「训练」页开始用

无需单独装 JDK（包里带 JRE 17）。x64 包额外带 Vulkan 版 `llama-server`，
有兼容显卡时 GPU 开关可用；arm64 包只带 CPU 版。

### macOS

1. 双击 `LocalLM-0.9.1-macos-arm64.pkg`（Intel Mac 用 `macos-x64`），或挂载 dmg 拖进「应用程序」
2. 首次打开右键「打开」放行 Gatekeeper
3. 「模型」页粘贴 gguf 地址下载，或放进 `~/Library/Application Support/LocalLM/models/`
4. 「服务」页填端口 → 启动，「对话」「训练」页开始用

### HarmonyOS NEXT

1. 用 DevEco Studio 打开 `harmony/` 工程（Stage 模型，API 12+）
2. 在 `harmony/entry/src/main/ets/common/Config.ets` 里填服务地址（默认 `http://127.0.0.1:8080/v1`）
3. 连接真机运行：鸿蒙端只做界面与 HTTP 客户端，推理仍由本机或局域网里的 LocalLM 服务完成
4. 若要装到手机独立使用，需要先在本机/路由器上跑服务并开放局域网访问 + API Key

### iOS

1. macOS 上用 Xcode 15+ 打开 `ios/LocalLM.xcodeproj`
2. Signing & Capabilities 选自己的 Team（bundle id 默认 `io.locallm.ios`）
3. 真机运行，或 Archive 出 IPA 后用 AltStore / Sideloadly 自签安装
4. 电脑端开启「允许局域网访问」，iOS「设置」里填 `http://<电脑IP>:8080/v1` 与 API Key

iOS 端同样只做客户端，推理由本机或局域网里的 LocalLM 完成。

---

## GPU 加速

Android 与 Windows 包的 `llama-server` 是 **Vulkan 版**（`-DGGML_VULKAN=ON`），Linux x64 包同时带
CPU 版与 Vulkan 版（优先用 Vulkan），arm64 包为 CPU 版；GPU 开关不再是摆设：

- **探测**：启动时执行 `llama-server --list-devices`，认出 `Vulkan0` 才允许打开开关；
  Android「新增服务」、Windows「运行参数」里都会显示「已检测到 GPU 后端 / 仅 CPU」
- **默认开启**：检测到 Vulkan 设备的机器，GPU 开关自动打开（`-ngl 99`，整模上卡）
- **自动回退**：驱动太老、显存不足导致进程起不来时，会以 `-ngl 0` 再启动一次，
  实例状态显示「GPU 初始化失败，回退 CPU 重试」，不会反复重启
- **覆盖范围**：NVIDIA / AMD / Intel 核显独显、Adreno / Mali 手机 GPU 都走 Vulkan，
  不需要装 CUDA Toolkit
- **代价**：Vulkan 版首次加载模型会现场编译 shader（内置 shaderc），比 CPU 版慢几秒到几十秒；
  之后就是正常的 GPU 推理速度

手动确认后端：

```bash
# Windows
bin\llama-server.exe --list-devices
# Linux（deb/rpm/pkg 安装后）
/usr/lib/locallm/bin/llama-server-vulkan --list-devices
# Android（adb shell 里）
/data/data/io.locallm.app/lib/libllamaserver.so --list-devices
```

想要 CUDA / Metal 版本可以自行编译，CMake 参数见[构建](#构建)。

---

## 本地服务

### 多实例与自定义端口

Android「服务」页：

- **新增服务**：选模型 → 填端口 → 可选 GPU → 「添加并启动」
- **实例列表**：每个实例显示「简化名 · 端口 · CPU/GPU · 状态」，可单停、移除
- **全部停止 / 全部启动**：底部按钮随实例状态自动切换——有实例在跑时显示「全部停止」，一键收掉所有进程；
  全部停下后按钮变成「全部启动」，按原来的端口与 GPU 设置把实例逐个拉起；没有任何实例时按钮置灰
- **端口**：实例端口从 `8081` 起，与网关端口（`8080`）冲突或已被占用时自动 +1
- **线程**：每个实例的线程数 = 设备核数 ÷ 实例数（上限 6），避免多实例同时抢满 CPU

端口冲突时会自动往后找可用端口。实例间互不影响：一个模型加载失败不会影响其他实例。

Windows / Linux / macOS 桌面端 0.9.1 起同样支持多实例：在「服务」页选模型 → 填端口（留空自动从 8081 起）
→ 「添加并启动」，实例列表可单独停止/移除，底部「全部停止 / 全部启动」与 Android 一致。
统一入口网关默认 `8080`，聚合所有实例的模型，对话页顶部可以选具体模型。

### 统一入口（多模型聚合）

每个 `llama-server` 只认识自己的模型，所以以前连哪个端口就只能看到一个模型。
0.8.0 起 App 内多了一层轻量网关（默认 `8080`），对外只暴露一个入口：

- 有实例启动时网关自动开启，「服务」页可以改端口、关闭、复制 Base URL
- `GET /v1/models` 合并所有运行中实例的简化名
- `POST /v1/chat/completions` 读取请求体里的 `model`，转发到对应实例；SSE 边收边发，不缓冲
- 只有 `model` 为空或写 `local` / `auto` / `default` 才回落到第一个运行中的实例；
  其它未知模型返回 `404 model_not_found` 并列出可用模型，不再静默用第一个实例回答
- 对话页顶部的模型下拉直接展示 `/v1/models` 的返回（多实例就是多行），选中即为请求里的 `model`
- **`GET /v1/models` 与 `/health` 永远免鉴权**，客户端可以先拉列表再决定带哪个 Key
- 局域网与鉴权只作用在网关上：开启后网关绑 `0.0.0.0` 并校验 `Authorization: Bearer <key>`，
  实例进程始终只监听 `127.0.0.1`（这也是实例的 `/v1/models` 不需要 Key 的原因）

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

#### 思考链路（reasoning）

走聚合入口时，网关会给 `/v1/chat/completions` 自动补两个参数（客户端显式传了就尊重客户端的值）：

```json
{
  "chat_template_kwargs": { "enable_thinking": true },
  "reasoning_format": "deepseek"
}
```

- 前者打开 Qwen3 / DeepSeek 等模型模板里的思考开关，否则默认不产出思考过程
- 后者让思考内容走 `reasoning_content` 字段，而不是混在正文里
- 关掉思考：显式传 `{"chat_template_kwargs":{"enable_thinking":false}}`
- Android 对话与桌面端对话请求里也带同样参数，流式解析兼容 `reasoning_content` / `reasoning` / `thinking`
  以及正文里的 ` thinking…` 标签；iOS / 鸿蒙客户端同样解析并单独展示思考段

### 联网搜索

模型本身不联网，0.9.1 起加了一层可开关的搜索：

- **应用内**：Android 对话页顶部「联网：开/关」、桌面端对话页「联网搜索」开关；开启后每轮先搜一次，
  把结果作为 system 消息注入，再交给本地模型
- **接口**：请求体加 `"web_search": true`（也认 `webSearch` / `locallm_web_search`），网关会执行搜索、
  注入结果，并把该字段从转发体里去掉；不传或 `false` 就是纯本地回答
- 搜索走 DuckDuckGo HTML 版，不需要 API Key，不经过任何第三方大模型；结果只在本机拼接
- 关闭时不发任何网络请求，模型完全离线回答

```bash
curl http://127.0.0.1:8080/v1/chat/completions \
  -H "Content-Type: application/json" \
  -d '{"model":"local","web_search":true,
       "messages":[{"role":"user","content":"今天有什么 AI 新闻"}]}'
```

注入的上下文长这样（最多 5 条、3000 字）：

```
以下是实时联网搜索结果，请结合结果回答，并在末尾标注引用的链接：
1. 标题
   https://…
   摘要
```

搜索失败（断网、被墙）时静默跳过，不影响回答。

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

Android「服务 → 分享给别人用」，Windows / Linux / macOS「服务 → 访问控制」都有同一组开关：

1. 打开「允许局域网访问」（网关/服务改绑 `0.0.0.0`，实例仍然只听 `127.0.0.1`）
2. 0.9.1 起，开启时若 Key 为空会**自动生成**一个，避免一开就裸奔；也可以手动「生成密钥」
3. 页面会显示 `http://<内网IP>:8080/v1`（桌面端显示在「服务地址」卡片里），连同 Key 一起发给对方
4. `/v1/models`、`/health` 不校验 Key，其它接口（对话/补全/嵌入/转写）都要带 `Authorization: Bearer <key>`
5. 改完端口 / 局域网开关后需要重启服务（Android 网关会自动重开监听）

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

对话接口不带或带错 Key 返回 401；模型列表随时可以裸取。App 自己的对话与转写请求会自动带同一个 Bearer 头，不会把自己锁在外面。

### 跨公网

设备通常在大内网，直接映射端口不可行也不安全。0.9.1 起 Android 网关与桌面端服务都支持绑定
`0.0.0.0`，下面三种方式按需选：

1. **端口转发**（有公网 IP 的路由器）：把公网 `8080` 转发到运行 LocalLM 的机器 `8080`；
   桌面端还需在防火墙放行该端口（Windows 会弹「允许访问」）
2. **Cloudflare Tunnel**：`cloudflared tunnel --url http://127.0.0.1:8080`，拿到 https 域名
3. **frp / ngrok / ssh -R**：映射本地端口，同样只暴露 https

必须保留 API Key 并定期轮换——本地服务是明文 HTTP，公网必须套 TLS。
Android 端在「服务 → 分享给别人用」里勾选后会把网关绑到 `0.0.0.0`，未设 Key 时自动生成。

注意：单实例只有一个模型在算，多人并发会排队，吞吐上限就是设备算力。

---

## 模型

「模型」页内置 20 个下载条目（16 个对话模型 + 3 个视觉 + 1 个音频），另有 3 个 whisper 转写模型，
全部走 `hf-mirror.com` 镜像。完整清单、体积、量化与选型建议见
[docs/模型列表.md](docs/模型列表.md)。

| 分类 | 代表模型 |
| --- | --- |
| 轻量 ≤0.6B | SmolLM2-135M / 360M、Qwen3-0.6B |
| 主力 0.5–1.5B | Qwen2.5-0.5B、Qwen2.5-1.5B、Llama-3.2-1B |
| 更大 2–3B | Gemma-2-2B、Llama-3.2-3B、Qwen2.5-3B |
| 代码/推理 | Qwen2.5-Coder-1.5B、DeepSeek-R1-Distill-Qwen-1.5B |
| 视觉 | SmolVLM-256M、SmolVLM-500M、SmolVLM2-2.2B |
| 音频 | Voxtral-Mini-3B（约 2.3 GB，需 ≥4 GB 空闲内存） |

也可以粘贴任意 gguf 地址，或从系统文件选择器导入。

「已下载」列表只显示可作为对话模型的 gguf：视觉模型的 `mmproj-*.gguf` 投影文件会自动下载，
但不会出现在列表里（它们只是附属文件，选中会启动失败）；whisper 的 `.bin` 也只在语音转写区显示。

### 选型建议

- 8 GB 内存手机：Qwen2.5-0.5B / Qwen3-0.6B 的 Q4
- 12 GB 以上：Llama-3.2-3B / Qwen2.5-3B 的 Q4，加载慢但可用
- 有 Vulkan GPU 的机器优先开 GPU 开关：3B 级模型 CPU 只有 3–5 token/s，GPU 常能到 15–30 token/s
- 视觉问答：SmolVLM-256M 最快，2.2B 效果更好
- 语音：优先 whisper 小模型做转写；要“听懂并回答”才需要 Voxtral

### 语音转写模型

下载 `ggml-tiny.bin`(75 MB) / `ggml-base.bin`(142 MB) / `ggml-small.bin`(466 MB)，来源
`https://hf-mirror.com/ggerganov/whisper.cpp/resolve/main/`。

whisper 模型下载完成后只会刷新语音转写区，**不会**被设为当前对话模型，也不会进入对话模型列表；
当前选中的 gguf 保持不变。下载后语音转写走本地 `whisper-cli`，不需要加载 3B 音频大模型。

---

## 多模态

| 输入 | 实现 |
| --- | --- |
| 图片 | 最多 9 张，896px/JPEG85 转 base64，`image_url` 格式 |
| 视频 | 本地用 MediaMetadataRetriever 抽 4 帧，按图片发给视觉模型 |
| 语音 | 优先 whisper 转写（转写完成只保留文本，不再重复上传 wav）；或把 wav 以 `input_audio` 发给 Voxtral |

选中的模型不能看图时，发图片会自动切到正在运行的视觉实例（带 `mmproj` 的模型）；
没有视觉实例会直接提示去「服务」页新建，而不是甩一个 HTTP 400 出来。

附件可混合（图片 + 视频 + 语音同时发），随消息持久化到会话。

---

## 端上训练

流程：链接 → 抓正文 → 按 600 字切块生成「问/答」语料 → `llama-finetune` 全参微调 → 产出新 gguf → 自动切换。

「训练 → 训练参数 → 基座」可以单独挑一个模型当基座（默认是当前对话模型），
不必先把对话模型换成那个小模型；`mmproj-*`、whisper 的 `.bin` 不会出现在基座候选里。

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
apt-get install -y glslc libvulkan-dev          # Vulkan 版需要宿主机 glslc + vulkan.hpp
GPU=vulkan ANDROID_NDK=/path/to/ndk ./scripts/build-android.sh arm64-v8a
```

NDK sysroot 自带 `vulkan.h` 但没有 `vulkan.hpp`，Vulkan 版需要把宿主机的
`/usr/include/vulkan/*.hpp` 放进 `-I` 覆盖目录（本仓库构建时放在 `.toolchain/vk-hpp`）。

### Windows（MSYS2，推荐）

MSYS2 MINGW64 终端：

```bash
pacman -S --needed mingw-w64-x86_64-gcc mingw-w64-x86_64-cmake \
                  mingw-w64-x86_64-ninja git zip \
                  mingw-w64-x86_64-vulkan-headers mingw-w64-x86_64-vulkan-loader
GPU=vulkan ./scripts/build-windows-msys2.sh
# 产物：dist/win64/{llama-server.exe, llama-quantize.exe, whisper-cli.exe}
```

脚本把源码与构建目录放在 `.vendor/`（已 gitignore），并自动打上 mingw 缺少
`THREAD_POWER_THROTTLING_STATE` 的补丁。Vulkan 版请把 `vulkan-1.dll` 一起放进 `bin/`。

### Windows（Linux 交叉编译）

```bash
apt-get install -y mingw-w64 cmake ninja-build glslc
cmake -B build-win -G Ninja \
  -DCMAKE_SYSTEM_NAME=Windows \
  -DCMAKE_C_COMPILER=x86_64-w64-mingw32-gcc \
  -DCMAKE_CXX_COMPILER=x86_64-w64-mingw32-g++ \
  -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF \
  -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF -DLLAMA_CURL=OFF \
  -DLLAMA_BUILD_TESTS=OFF -DLLAMA_BUILD_EXAMPLES=OFF \
  -DGGML_VULKAN=ON \
  -DVulkan_INCLUDE_DIR=/path/to/mingw64/include \
  -DVulkan_LIBRARY=/path/to/mingw64/lib/libvulkan-1.dll.a \
  -DVulkan_GLSLC_EXECUTABLE=/usr/bin/glslc
cmake --build build-win --target llama-server llama-quantize -j
```

`ggml/src/ggml-cpu/ggml-cpu.c` 里的 `#if _WIN32_WINNT >= 0x0602` 需改成
`#if _WIN32_WINNT >= 0x0602 && !defined(__MINGW32__)`（脚本会自动处理）。

### 桌面壳

```bash
gradle :desktop:fatJar -PdesktopTarget=win           # Windows
gradle :desktop:fatJar -PdesktopTarget=linux-x64     # Linux x64
gradle :desktop:fatJar -PdesktopTarget=linux-arm64   # Linux arm64
gradle :desktop:fatJar -PdesktopTarget=macos-arm64   # macOS Apple Silicon
gradle :desktop:fatJar -PdesktopTarget=macos-x64     # macOS Intel
# 产物：desktop/build/libs/LocalLM-<目标>.jar
```

Windows 发行包 = `LocalLM.jar` + 内置 JRE + `bin/` + `models/` + 启动脚本。

### 打包 MSI

```bash
python3 scripts/gen-wxs.py dist/LocalLM-0.9.1-win64.msi   # 递归生成 wxs
wixl -o dist/LocalLM-0.9.1-win64.msi dist/locallm.wxs      # Linux 上直接出 MSI
```

Windows 上也可用 WiX Toolset v3 的 `candle` + `light` 处理同一份 wxs。

### 打包 Linux（deb / rpm / pkg.tar.zst）

```bash
# 依赖：dpkg-deb、rpmbuild（rpm/rpm-build）、zstd、tar
scripts/package-linux.sh x64     # 或 arm64
# 产物：dist/LocalLM-0.9.1-linux-{x64,arm64}.{deb,rpm,pkg.tar.zst}
```

脚本按 FHS 布局打包：程序与原生库装到 `/usr/lib/locallm`，启动器 `/usr/bin/locallm`
以 `-Dlocallm.home=$XDG_DATA_HOME/locallm`、`-Dlocallm.bin=/usr/lib/locallm/bin` 启动 jar，
因此安装目录只读也能正常下载模型、写日志。

### 打包 macOS（pkg / dmg）

```bash
# 依赖：xar、cpio、bomutils（mkbom）、hfsprogs、libdmg-hfsplus
scripts/package-macos.sh arm64   # 或 x64
# 产物：dist/LocalLM-0.9.1-macos-{arm64,x64}.{pkg,dmg}
```

macOS 包是自包含的 `LocalLM.app`：内置对应架构的 JRE 17、`llama-server`（Metal 加速），
`Contents/Resources` 下放 `bin/` 与 jar。pkg 是 flat package（`xar` + `cpio`），
dmg 是 HFS 混合镜像封装的 UDIF，里面是 `LocalLM.app` 和安装说明。
当前不含 `whisper-cli`（上游没有 macOS 预编译）。

### 鸿蒙应用

```bash
# 需要 DevEco Studio（含 OpenHarmony SDK 与 hvigor）
cd harmony
hvigorw assembleHap --mode module -p product=default
# 产物：harmony/entry/build/default/outputs/default/entry-default-signed.hap
```

签名用 `signing/harmony/` 下的配置（见该目录 README）；没有华为开发者证书时可先用
DevEco 的自动签名。

### iOS

```bash
# 需要 macOS + Xcode 15
open ios/LocalLM.xcodeproj
xcodebuild -project ios/LocalLM.xcodeproj -scheme LocalLM \
  -configuration Release -destination 'generic/platform=iOS' archive
# 产物：Xcode Organizer 里导出 IPA（未上架需自签安装）
```

iOS 端不进 App Store：依赖本地/局域网服务，且 App Store 不接受下载模型与端上训练。


### 其它 GPU 后端

| 后端 | CMake 参数 | 备注 |
| --- | --- | --- |
| Vulkan | `-DGGML_VULKAN=ON` | 发行包默认；NVIDIA/AMD/Intel/Adreno/Mali 通用 |
| CUDA | `-DGGML_CUDA=ON` | 需 CUDA Toolkit，建议在目标机上编译 |
| Metal | `-DGGML_METAL=ON` | macOS / iOS |

---

## 一键安装脚本

### Windows

[scripts/install.ps1](scripts/install.ps1)：

```powershell
# 直接装最新版（会弹 UAC）
irm https://raw.githubusercontent.com/wanan7379/LocalLM/main/scripts/install.ps1 | iex

# 指定版本 / 本地包 / 绿色版（解压到 %LOCALAPPDATA%\Programs\LocalLM，不写注册表）
.\install.ps1 -Version 0.9.1
.\install.ps1 -LocalFile .\LocalLM-0.9.1-win64.msi
.\install.ps1 -Zip
```

- 默认走 MSI（`msiexec /i`），完成后可在开始菜单/桌面找到 LocalLM
- `-Zip` 解压即用并创建桌面快捷方式，不需要管理员权限
- 会打印 `Get-AuthenticodeSignature` 结果；自签证书显示 Unknown 属正常

### Linux / macOS

[scripts/install.sh](scripts/install.sh) 自动识别发行版与 CPU 架构，挑对应的发行包并调用系统包管理器：

```bash
# 直接装最新版
curl -fsSL https://raw.githubusercontent.com/wanan7379/LocalLM/main/scripts/install.sh | bash

# 指定版本 / 本地包 / 只看要执行的命令
./scripts/install.sh --version 0.9.1
./scripts/install.sh --from ./dist/LocalLM-0.9.1-macos-arm64.pkg
./scripts/install.sh --dry-run
```

- Linux：Debian/Ubuntu 用 `dpkg -i`（失败自动 `apt-get -f install`），Fedora/RHEL 用 `rpm -Uvh`，
  Arch/Manjaro 用 `pacman -U`
- macOS：默认下载 `pkg` 用 `installer` 装；`--from xxx.dmg` 时挂载后复制到 `/Applications`
- 只装程序，模型仍在应用内下载；卸载包不会删模型与会话

---

## 目录结构

```
app/                          Android 壳（Kotlin + Compose）
  src/main/java/io/locallm/app/
    engine/                   多实例服务管理、统一入口网关、HTTP 客户端、模型与 whisper
    update/                   GitHub Releases 自动更新
    chat/                     会话持久化
    crawl/                    链接抓取与清洗
    media/                    录音、音频解码、视频抽帧
    train/                    端上微调流水线
    ui/                       四个页面 + 主题 + Markdown 渲染
  src/main/jniLibs/arm64-v8a/ 预编译原生可执行文件（Vulkan 版 llama-server）
desktop/                      Compose Desktop 壳（Windows/Linux/macOS）
harmony/                      HarmonyOS NEXT 客户端（ArkTS + Stage）
ios/                          iOS 客户端（SwiftUI + Xcode 工程）
signing/                      各端统一签名材料（Android/Win/Linux/macOS/鸿蒙）
scripts/                      原生库构建、MSI / Linux / macOS 打包、一键安装脚本
```

本地构建环境（都已在 `.gitignore` 中，不进仓库）：

- `.vendor/`：llama.cpp / whisper.cpp 源码与构建目录
- `.toolchain/`：SDK、NDK、Vulkan 头文件等下载缓存
- `keystore/`、`keystore.properties`：旧的 Android 签名位置（构建会优先读 `signing/android/`）

---

## 已知限制

**平台与产物**

- Android 仅 `arm64-v8a`，x86 模拟器无法运行；Windows 包只有 x64
- Linux 包在 Ubuntu 24.04 上构建，要求目标系统 glibc ≥ 2.39（Debian 13+ / Ubuntu 24.04+ / Fedora 40+）
- macOS 包要求 macOS 11+，未做 Apple 公证，首次打开需右键「打开」或在「隐私与安全性」里放行
- Linux / macOS 安装包尚未在真实桌面环境完整验证（构建环境为容器），遇到启动问题看数据目录下的 `logs/`
- macOS 包不含 `whisper-cli`，语音转写改用运行中的音频模型（Voxtral 等）：
  先启动音频模型，再在「语音」入口转写；纯文本模型会提示需要音频模型
- MSI 由 wixl 生成，`Platform` 属性被忽略（实际仍装到 `Program Files`）
- 鸿蒙 / iOS 只提供工程与源码，分别需要 DevEco Studio、Xcode 构建与签名，未在真机验证

**推理与硬件**

- Vulkan 版依赖 Vulkan 1.1+；老设备自动回退 CPU，首次加载要编译 shader，冷启动偏慢
- Linux arm64 包只有 CPU 版；Linux x64 包默认 Vulkan 版，无可用设备时自动回退
- Android 多实例受内存限制：同时加载多个 3B 模型会 OOM，建议 1 个大模型或 2 个小模型
- 桌面端多实例同样受内存限制，实例越多每个实例分到的线程越少（2-6）
- 切模型不会迁移正在进行的对话上下文
- 训练只支持全参微调，不支持 LoRA

**思考链路**

- 思考参数（`chat_template_kwargs.enable_thinking` / `reasoning_format`）只对模板支持思考的模型有效，
  Qwen2.5、Llama 3.2 等非思考模型会直接忽略
- 部分模型不返回 `reasoning_content`，只在正文里输出 ` thinking…`，客户端会拆分展示；
  如果模型两个都不给，界面上就没有思考段可显示

**联网搜索**

- 依赖 DuckDuckGo HTML 版，可能被限流或无法直连；搜索失败会静默跳过，不影响回答
- 只取前 5 条结果注入，时效性与准确性由搜索结果决定，模型仍可能引用错误链接
- 开启后每轮对话会先发一次搜索请求，离线环境请关闭

**开放接口**

- 局域网/公网开放的是明文 HTTP，务必设置 API Key；公网请套 TLS（隧道或反向代理）
- `/v1/models`、`/health` 即使开启鉴权也免 Key，会暴露模型名与数量
- 签名材料统一放在 `signing/`：Android keystore 与 Windows / Linux 自签证书可直接复用；
  macOS 与鸿蒙需要 Apple / 华为开发者账号，仓库内只放占位配置

---

## 更新日志

见 [docs/更新日志.md](docs/更新日志.md)（0.9.1 及更早版本）。

---

## License

[MIT](LICENSE)
