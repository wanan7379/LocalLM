# LocalLM

在手机和电脑上跑本地大模型：Android、Windows、Linux、macOS、HarmonyOS、iOS 六端可用，
聚合服务还能直接跑在 Docker / Kubernetes 里，版本号统一为 **0.10.1**。模型权重、会话、训练数据都在本机，不经过云端。

- 推理内核：`llama.cpp`（CUDA / Vulkan / Metal / CPU）
- 语音转写：`whisper.cpp`（macOS 改用 Voxtral 音频模型）
- 多实例 + 统一入口网关：一个端口拿到所有模型，OpenAI 兼容
- 标准 OpenAI 接口：`/v1/chat/completions` 与 `/v1/models` 按规范收口，
  流式 SSE 有首包 `role`、增量 `delta`、`finish_reason: stop` 与 `[DONE]`；
  `messages` 里多模态数组、多层嵌套 `content` 都能自动解析
- 可直接接入 NextChat、OneAPI / New API、LobeChat、Codex CLI 等 OpenAI 兼容客户端
- 桌面端 N 卡加速：可选 CUDA 加速包，没装包时自动用 Vulkan
- 容器部署：Docker / Kubernetes，CPU、Vulkan、NVIDIA CUDA 三套脚本
- 国内镜像：GitHub 不通时自动回落到 Gitee Releases（代码、安装包、自动更新）
- 思考链路、联网搜索（可边想边搜）、图片/语音输入、端上微调（`/v1/train` 也能远程驱动）、自动更新
- 聚合接口链路日志：来源 IP、模型、状态码、耗时，各端界面直接看（`GET /v1/logs`）
- 公网访问可选 cloudflared 临时隧道与 EasyTier 虚拟内网，客户端按地址选择连
- 对话参数设置页：采样参数、思考开关、思考时联网补充，改完立刻生效

## 文档导航

| 文档 | 内容 |
| --- | --- |
| [安装与快速开始](docs/安装.md) | 下载、一键安装脚本、首次使用、GPU、语音、数据目录 |
| [服务与接口](docs/服务与接口.md) | 多实例、统一入口网关、请求参数、思考链路、联网搜索、API Key、公网 |
| [容器部署](docs/容器部署.md) | Docker / Compose / Kubernetes 部署聚合服务，CPU 与 GPU 脚本、环境变量 |
| [模型列表](docs/模型列表.md) | 内置可下载模型（对话 / 视觉 / 音频 / whisper）与选型建议 |
| [构建与打包](docs/构建.md) | Android / 桌面 / MSI / Linux / macOS / 鸿蒙 / iOS 构建，签名材料 |
| [常见问题与已知限制](docs/常见问题.md) | 已知限制、排障、FAQ |
| [更新日志](docs/更新日志.md) | 从最新版本到 0.1.0 的全部变更 |

## 平台支持

| 平台 | 状态 | 形态 |
| --- | --- | --- |
| Android | ✅ 0.10.1 | `arm64-v8a`，minSdk 26，原生库内置 APK |
| Windows | ✅ 0.10.1 | 免安装 zip / MSI，自带 JRE 17，x64，可选 CUDA 加速包 |
| Linux | ✅ 0.10.1 | `deb` / `rpm` / `pkg.tar.zst`，x64 与 arm64，自带 JRE 17，x64 可选 CUDA 加速包 |
| macOS | ✅ 0.10.1 | `pkg` / `dmg`，Apple Silicon 与 Intel，自带 JRE 17，Metal |
| Docker / Kubernetes | ✅ 0.10.1 | 聚合服务镜像：CPU / Vulkan / NVIDIA CUDA，清单与脚本随 Release 发布 |
| HarmonyOS NEXT | ⚠️ 0.10.1 | `harmony/` ArkTS 工程，需 DevEco Studio 构建签名；HTTP 客户端 |
| iOS | ✅ 0.10.1 | `ios/` Xcode 工程（SwiftUI），需自签；局域网/公网客户端 |
| 鸿蒙 4 及以下 | ✅ 兼容 | 可用兼容层直接装 Android APK |

各端能力（main 分支最新状态，客户端新特性随下个版本发布）：

| 能力 | Android | Windows/Linux/macOS | Docker / K8s | HarmonyOS | iOS |
| --- | --- | --- | --- | --- | --- |
| 端上推理 / 下载模型 | ✅ | ✅ | ✅ 只推理 | ➖ 仅客户端 | ➖ 仅客户端 |
| 多实例 + 统一入口网关 | ✅ | ✅ | ✅ | ➖ 连服务端 | ➖ 连服务端 |
| 服务后台运行 | ✅ 前台服务常驻 | ✅ 托盘常驻 | ✅ 容器常驻 | ➖ | ➖ |
| 思考链路（`reasoning_content`） | ✅ | ✅ | ✅ | ✅ | ✅ |
| 局域网 / 公网开放 + API Key | ✅ | ✅ | ✅ | ➖ 连别人 | ➖ 连别人 |
| 联网搜索 | ✅ 先搜一次 / 边想边搜 | ✅ 先搜一次 / 边想边搜 | ✅ 服务端 `web_search_mode` | ✅ 走服务端 | ✅ 走服务端 |
| 语音转写 | ✅ whisper | ✅（macOS 用 Voxtral） | ✅ `/v1/audio/transcriptions` | ➖ 录音格式受限 | ✅ 录音上传 |
| 图片输入（视觉模型） | ✅ | ✅ | ✅ 多模态接口 | ✅ 相册选图 | ✅ 相册选图 |
| 端上训练 | ✅ 本地文件/链接/粘贴，参数可调、看进度、可中止 | ✅ 本地文件/链接/粘贴 + 训练器路径 | ➖ 无界面 | ✅ 走服务端 `/v1/train` | ✅ 走服务端 `/v1/train` |
| 聚合接口链路日志（来源/模型/状态/耗时） | ✅ | ✅ | ✅ `GET /v1/logs` | ✅ 看服务端 | ✅ 看服务端 |
| 对话参数设置页（采样/思考/联网补充/检索轮数） | ✅ | ✅ | ➖ 走请求体 | ✅ | ✅ |
| cloudflared 隧道 / EasyTier 组网 | ✅ | ✅ | ➖ 用容器外网络 | ➖ 连服务端 | ➖ 连服务端 |
| 模型参数展示（量化/体积/参数量/视觉/可训练） | ✅ | ✅ | ✅ `/v1/models` | ➖ | ➖ |

说明：

- 鸿蒙 / iOS 只做客户端，推理、训练、网关都在被连的机器上；「训练」页把参数下给服务端的
  `/v1/train`，「图片」「语音」是把数据发给服务端处理
- 桌面训练的流程：本地文件/链接/粘贴文本 → 清洗切段 → 语料太少直接报错 → 需要时先用 `llama-quantize`
  把基座转 F32 → `llama-finetune` 全参微调 → 产出 `trained-*.gguf` 进模型列表；
  训练器缺失时可以在训练页填绝对路径（Windows 包内置 `llama-finetune` / `llama-quantize`，
  Linux 与 macOS 包按体积默认不带）
- Android 训练参数与桌面一致（轮数/上下文/学习率/优化器/seed/线程/分块/每源段数），参数会落盘；
  本地语料用系统文件选择器导入，复制到应用私有目录后再切段
- 远程训练：`POST /v1/train` 启动、`GET /v1/train` 看进度、`POST /v1/train/stop` 停止，
  四端字段一致，见 [服务与接口](docs/服务与接口.md#端上训练接口v1train)
- 鸿蒙录音容器是 m4a/aac，`whisper-cli` 解不了，所以鸿蒙暂不提供语音转写；iOS 录 16 kHz wav 直接上传
- Docker / K8s 没有界面，`/v1/audio/transcriptions` 与 `image_url` 都是给客户端调的接口
- Android 的「后台运行」是前台服务（常驻通知），不是无通知的保活

## 接入主流客户端

聚合接口就是标准 OpenAI 接口，把地址填成 `http://<机器IP>:8080/v1`、密钥填成「服务」页生成的
`sk-...` 就能直接用：

| 客户端 / 框架 | 怎么填 |
| --- | --- |
| NextChat | 设置 → 自定义接口：接口地址 `http://192.168.1.23:8080`，模型填 `local` 或 `/v1/models` 里的别名 |
| OneAPI / New API | 新建 OpenAI 渠道，BaseURL `http://192.168.1.23:8080/v1`，密钥填 API Key |
| LobeChat | 自定义 OpenAI 服务商，代理地址 `http://192.168.1.23:8080/v1` |
| Codex CLI | `wire_api = "chat"`，`base_url = "http://192.168.1.23:8080/v1"`（走 `chat/completions`） |
| OpenAI SDK | `OpenAI(base_url="http://192.168.1.23:8080/v1", api_key="sk-...")` |

规范差异都在网关里抹平了，客户端不用管 llama.cpp 的细节：

- **流式**：首包 `delta.role = assistant`，正文只走增量 `delta.content`；每片都带
  `finish_reason`（未结束为 `null`），结束时一定有 `finish_reason: stop` 与 `data: [DONE]`
- **非流式**：`object: chat.completion`、`message.role`、`finish_reason` 齐全；
  `stream_options.include_usage` 打开时，流式最后会多一片只带 `usage` 的分片
- **多模态**：`content` 可以是字符串、`[{type:text},{type:image_url}]`，甚至多层数组，
  网关会拍平成 llama-server 认的形状；缺 `role` 的消息按 `user` 处理
- **联网搜索**：`web_search: true` 时即使是流式也先检索（`think` 可多轮）再把资料注入上下文，
  然后才开始流式输出思考与答案
- **错误**：空 `messages` → `400`（带 `param`、`code`），未知模型 → `404 model_not_found`，
  没实例在跑 → `503`，Key 不对 → `401`

## 公网访问（可选）

局域网能用就够了的话不用管这一节。需要外网时，服务端在「服务 → 公网访问」里二选一：

| 端 | 能不能自己开隧道 | 怎么做 |
| --- | --- | --- |
| Windows / Linux / macOS | ✅ | 打开开关即可，但要**自备二进制**：`cloudflared` 放到程序目录的 `bin/`（或加入 PATH），EasyTier 放 `easytier-core` |
| Android | ✅ | 同样打开开关；二进制放进 APK 的 `jniLibs`（命名 `libcloudflared.so` / `libeasytier.so`）或 `/data/user/0/io.locallm.app/files/bin/`，官方没有 Android 版，可用 Termux 的 arm64 构建 |
| iOS / HarmonyOS | ➖ | 系统不允许拉起外部进程，只保留「连接方式」选择：把服务端给出的 `https://xxx.trycloudflare.com/v1` 或 EasyTier 虚拟 IP `http://10.x.x.x:8080/v1` 填进地址栏 |
| Docker / K8s | ➖ | 容器里不跑隧道，在宿主机用 cloudflared 或反向代理转发到映射端口 |

- cloudflared 快速隧道免登录，域名每次重启都会变；EasyTier 同一个网络名 + 密码即可组网，虚拟 IP 稳定
- 走公网（尤其隧道域名）务必设 API Key：`/v1/models`、`/health` 之外都要鉴权
- 二进制不随安装包分发（体积与授权原因），各端界面里的「未安装」提示会写出期望路径

## 下载

到 [Releases](https://github.com/wanan7379/LocalLM/releases) 取 `LocalLM-0.10.1-*`：

- Android：`arm64-debug.apk`
- Windows：`win64.zip` / `win64.msi`
- Linux：`linux-{x64,arm64}.{deb,rpm,pkg.tar.zst}`
- macOS：`macos-{arm64,x64}.{pkg,dmg}`
- 桌面 N 卡加速（可选）：`cuda-win64.zip` / `cuda-linux-x64.tar.zst`
- 容器部署材料：`locallm-container-0.10.1.tar.gz`（Dockerfile、compose、k8s 清单与脚本）
- 校验：`SHA256SUMS` 与 `SHA256SUMS.asc`

一键安装：

```powershell
# Windows
irm https://raw.githubusercontent.com/wanan7379/LocalLM/main/scripts/install.ps1 | iex
```

```bash
# Linux / macOS
curl -fsSL https://raw.githubusercontent.com/wanan7379/LocalLM/main/scripts/install.sh | bash
```

N 卡加速（Windows / Linux x64，装完在「服务」页打开 GPU 开关）：

```powershell
# Windows
irm https://raw.githubusercontent.com/wanan7379/LocalLM/main/scripts/install-cuda.ps1 | iex
```

```bash
# Linux x64
curl -fsSL https://raw.githubusercontent.com/wanan7379/LocalLM/main/scripts/install-cuda.sh | bash
```

国内网络：GitHub 不通时安装脚本与各端自动更新会自动改用
[Gitee 镜像](https://gitee.com/wananonline/LocalLM/releases)，也可以显式指定
`LOCALLM_MIRROR=gitee`。镜像与 GitHub Releases 用 `scripts/sync-gitee-releases.sh` 同步：
全部版本的说明都会镜像，附件受 Gitee 限制（单文件 100 MB、仓库总量 1 GB），
所以只同步最新版的小附件（APK、Linux arm64 deb、容器材料、校验和）；桌面 / macOS 大安装包仍从 GitHub 下载。
详见 [安装与快速开始](docs/安装.md)。

服务端也可以直接跑在容器里：

```bash
# 本地构建镜像（基于 Releases 的 deb），再起容器
./deploy/scripts/docker-build.sh -v 0.10.1
./deploy/scripts/docker-run-cpu.sh        # 8080
./deploy/scripts/docker-run-gpu.sh        # 8081，需要 /dev/dri（Intel / AMD）
./deploy/scripts/docker-build.sh --backend cuda -v 0.10.1
./deploy/scripts/docker-run-nvidia.sh     # 8082，需要 NVIDIA 驱动与 nvidia-container-toolkit
```

Kubernetes 用 `./deploy/scripts/k8s-deploy.sh`（`--gpu` / `--nvidia`），详见 [容器部署](docs/容器部署.md)。

## 快速开始

1. 「模型」页下载一个 GGUF（推荐 `Qwen2.5-0.5B-Instruct` 或 `Llama-3.2-1B-Instruct` 的 `Q4_K_M`）
2. 「服务」页添加实例并启动（端口自动从 8081 分配）
3. 「对话」页直接提问；多实例时顶部切换模型，或统一走 `http://127.0.0.1:8080/v1`

```bash
curl http://127.0.0.1:8080/v1/models
curl http://127.0.0.1:8080/v1/chat/completions \
  -H "Content-Type: application/json" \
  -d '{"model":"local","messages":[{"role":"user","content":"你好"}]}'
```

需要分享给别人：开启「允许局域网访问」，会自动生成 API Key，详见
[服务与接口](docs/服务与接口.md#分享给别人用api-key)。

## 目录结构

```
app/                          Android 壳（Kotlin + Compose）
  src/main/java/io/locallm/app/
    engine/                   多实例服务管理、统一入口网关、HTTP/搜索客户端、模型与 whisper
    update/                   GitHub Releases 自动更新
    chat/                     会话持久化
    crawl/                    链接抓取与清洗
    media/                    录音、音频解码、视频抽帧
    train/                    端上微调流水线
    ui/                       四个页面 + 主题 + Markdown 渲染
  src/main/jniLibs/arm64-v8a/ 预编译原生可执行文件（Vulkan 版 llama-server）
desktop/                      Compose Desktop 壳（Windows/Linux/macOS，多实例 + 网关 + 托盘）
  .../ServerMain.kt           无界面入口（容器里跑聚合服务）
deploy/
  docker/                     Dockerfile（CPU + Vulkan）、Dockerfile.nvidia（CUDA）、compose
  k8s/                        base/ 与 overlays/{gpu,nvidia} 覆盖层
  scripts/                    docker-build、docker-run-{cpu,gpu,nvidia}、k8s-deploy
harmony/                      HarmonyOS NEXT 客户端（ArkTS + Stage）
ios/                          iOS 客户端（SwiftUI + Xcode 工程）
signing/                      各端统一签名材料
tests/                        分层测试（静态一致性 / 网关端到端 / 各端逻辑 / 发布检查），
                              跑法见「构建与打包」的测试小节
docs/                         安装、服务、容器、模型、构建、FAQ、更新日志
scripts/                      原生库构建、MSI / Linux / macOS / 容器 / CUDA 加速包打包、安装脚本、Gitee 镜像
```

本地构建产物（`.vendor/`、`.toolchain/`）不进仓库。

## License

MIT
