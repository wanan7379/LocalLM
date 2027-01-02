# Flutter 迁移基线清单

Flutter 分支（`flutter`）是从零重写的未来主力分支，目标是一套 Dart/Flutter 代码同时覆盖
Android、iOS、Windows、Linux、macOS 与 HarmonyOS NEXT，允许重新设计架构、UI 与代码逻辑。

本文是这条分支的**唯一迁移基线**：写明对照的是哪份代码、每个模块要迁什么、做到什么算完成、
哪些能力鸿蒙可以先不做。后续所有开发都以此为准，改动基线需同步更新本文件。

## 0. 对照基线与版本号说明

| 项目 | 值 |
| --- | --- |
| 对照分支 | `main`（Kotlin/Compose 实现的现有产品分支） |
| 对照提交 | `658970c`（`docs: 服务与接口目录补端上训练一节`） |
| 对照版本号 | **0.10.1** |
| Flutter 分支 | `flutter`（孤儿分支，无共同祖先，从零开始） |
| Flutter 分支版本号 | 独立编号，从 `1.0.0+1` 起步，不继承 `main` 的 0.x |

> 需求确认对照分支为 **0.10.1**，与仓库 `main` 的最新版本一致（tag `v0.10.1`）。
> 后续 `main` 若继续演进，以本节替换「对照提交 / 对照版本号」即可，其余章节结构不变。

为什么用孤儿分支：`main` 的 Android 壳是 Kotlin + Compose、桌面是 Compose Desktop、
iOS 是 SwiftUI、鸿蒙是 ArkTS，四套代码没有可复用的部分；Flutter 版把这些全部换掉，
保留的只有「协议行为」和「产品能力」，所以不需要从 `main` 继承任何文件与历史，
只把 `main` 当功能对照表。

## 1. 基线能力盘点（按 main 的实现模块）

下表是 `main` 已经跑通、Flutter 版需要对齐的能力，按所属模块归类。
「验收依据」列给出在 `main` 里以什么形态存在，方便逐项比对。

### 1.1 推理与服务（`app/.../engine`, `desktop/.../engine`）

| 能力 | 内容 | 验收依据 |
| --- | --- | --- |
| 模型管理 | 下载 GGUF（含 mmproj 投影、whisper `ggml-*.bin`）、断点/进度、删除、磁盘占用 | 模型页 |
| 多实例 | 每个模型一个 `llama-server` 进程，端口从 8081 起自动避让，单停/单起/全停/全起 | 服务页 |
| 线程分配 | 每实例线程 = 核数 ÷ 实例数，上限 6 | `Engine` |
| GPU 开关 | Vulkan / CUDA / Metal，按平台可用性显示 | 服务页 |
| 统一入口网关 | `8080` 聚合所有实例，`GET/POST /v1/*` 按 `model` 路由 | `docs/服务与接口.md` |
| 模型别名 | 文件名 → 简化名（去量化后缀与扩展名），`--alias` 注入 | `/v1/models` |
| 能力元数据 | `locallm.{vision,gpu,backend,ctx,quant,params,size_bytes,size,trainable,reasoning,web_search,web_search_modes}` | `/v1/models` |
| 链路日志 | 最近 200 条：时间/来源 IP/方法+路径/model/状态码/耗时，`GET /v1/logs` | 服务页「链路日志」 |
| 后台常驻 | Android 前台服务；桌面托盘 | 服务页 |
| 自动更新 | GitHub Releases 为主，Gitee 镜像回落 | 设置页 |

### 1.2 OpenAI 兼容层（网关，四端共用同一套行为）

| 能力 | 关键约定 |
| --- | --- |
| 流式 SSE | 首包 `delta.role = assistant`；正文只走增量 `delta.content`；每片带 `finish_reason`（未完成为 `null`）；结束必补 `finish_reason: "stop"` + `data: [DONE]`；`stream_options.include_usage` 时补 `usage` 片 |
| 非流式 | `object: chat.completion`、`message.role`、`finish_reason` 必存在；`content` 数组拍平为字符串 |
| 多模态 content | 字符串 / `[{type:text},{type:image_url}]` / 多层嵌套数组都能解析，拍平成 llama-server 认的形状 |
| 缺失字段容错 | 缺 `role` 按 `user`；缺 `id`/`created` 补；`tool_calls`/`name`/`tool_call_id` 透传 |
| 采样参数 | `temperature` `max_tokens` `top_p` `top_k` `min_p` `repeat_penalty` `presence/frequency_penalty` `seed` `stop` `stream` `chat_template_kwargs` `reasoning_format` |
| 思考链路 | 自动补 `chat_template_kwargs.enable_thinking` 与 `reasoning_format: deepseek`，思考走 `reasoning_content`；客户端再拆正文 ` thinking…` |
| 联网搜索 | `web_search` + `web_search_mode`(`pre`/`think`) + `web_search_rounds`(1–5) + `web_search_results`(1–8)；`think` 多轮检索后回 `X-LocalLM-Search` 头 |
| 语音转写 | `POST /v1/audio/transcriptions`，`multipart/form-data`，`wav/mp3/flac`，`response_format=text\|json` |
| 端上训练 | `GET/POST /v1/train`、`POST /v1/train/stop`，状态字段 `stage/progress/message/loss/pages/chars/log` |
| 错误体 | 空 `messages` `400`；未知模型 `404 model_not_found`；无实例 `503`；Key 错 `401` |
| 鉴权 | `Authorization: Bearer sk-...`；`/v1/models` 与 `/health` 免鉴权 |

### 1.3 对话与输入（`app/.../chat`, `crawl`, `media`, `ui`）

| 能力 | 内容 |
| --- | --- |
| 会话持久化 | 多会话、重命名、删除、历史消息（含思考段、图片引用） |
| 流式渲染 | Markdown、代码块、增量正文 + 折叠的思考块 |
| 视觉输入 | 相册选图 / 拍照 → base64 `image_url` |
| 语音输入 | 录音 → 转写 → 填入输入框（平台差异见 1.5） |
| 链接抓取 | 网页链接清洗成纯文本作为附加上下文 |
| 参数面板 | 采样参数、思考开关、「思考时联网补充」、检索轮数/结果数 |

### 1.4 端上训练

| 端 | 形态 |
| --- | --- |
| Android / 桌面 | 本地文件（文件选择器导入私有目录）/ 链接 / 粘贴正文；参数落盘；`llama-quantize` 转 F32 → `llama-finetune` → `trained-*.gguf` 进模型列表 |
| iOS / 鸿蒙 | 只做客户端：参数下给服务端 `/v1/train`，轮询进度、看日志尾巴、可停止 |

### 1.5 平台差异（main 已有的已知限制，Flutter 版继承或改进）

| 项 | main 现状 | Flutter 版策略 |
| --- | --- | --- |
| 鸿蒙录音格式 | m4a/aac，`whisper-cli` 解不了，故不提供语音转写 | 先对齐「不提供」；后续用 FFmpeg/纯 Dart 转 16k wav 再解禁 |
| iOS / 鸿蒙 推理 | 只做客户端，无本地推理 | 保持只做客户端（系统不允许拉起外部进程） |
| iOS / 鸿蒙 隧道 | 系统不允许拉起外部进程，只保留「连接方式」选择 | 保持 |
| macOS 语音 | 无 `whisper-cli`，回落 Voxtral 音频模型 | 保持服务端/音频模型路线 |
| 桌面训练器 | Windows 包内置 `llama-finetune`/`llama-quantize`；Linux/macOS 按体积默认不带，可填绝对路径 | 保持，UI 提供「训练器路径」配置 |
| Android 后台 | 前台服务（常驻通知），不是无通知保活 | 保持前台服务语义 |
| 4.x 及以下鸿蒙 | 走 Android 兼容层装 APK | Flutter 的 Android 包可直接复用，无需单独处理 |

## 2. 目标平台矩阵

「本期」= Flutter 分支计划内要做；「后续」= 骨架先留位；「不做」= 明确非目标。

| 平台 | 本期目标 | 定位 | 备注 |
| --- | --- | --- | --- |
| Android | 全功能：推理 + 服务 + 网关 + 训练 + 语音 | 主力端 | `arm64-v8a`，minSdk 26 |
| iOS | 客户端：对话 / 图片 / 语音上传 / 远程训练 / 日志 | 主力端 | 自签，无本地推理 |
| Windows | 全功能：推理 + 服务 + 网关 + 训练 + 托盘 | 主力端 | x64，可选 CUDA |
| Linux | 全功能（同 Windows） | 主力端 | x64 / arm64，deb/rpm/pkg |
| macOS | 全功能（Metal），语音走音频模型 | 主力端 | arm64 / x64 |
| HarmonyOS NEXT | 客户端：对话 / 图片 / 语音（受限）/ 远程训练 / 日志 | 允许落后 | 见第 3 节分级规则 |
| Docker / K8s | 不做 | 非目标 | 容器里跑聚合服务仍由 `main` 提供 |

## 3. 鸿蒙「允许落后新特性」的落地规则

为了避免「鸿蒙落后」变成含糊的免责声明，把能力分三级，写清每级的判定与推进条件：

| 级别 | 定义 | 本期要求 | 典型能力 |
| --- | --- | --- | --- |
| **A（必须同步）** | 协议一致性与基础可用性 | 与其它端同版本同日可用 | 对话流式、思考块、模型列表、链路日志、远程训练、设置项落盘 |
| **B（可延后一版）** | 依赖平台能力或第三方插件 | 允许晚一个迭代，需在 `docs/Flutter迁移基线清单.md` 本节登记 | 相册选图（image_picker 鸿蒙适配）、语音输入（录音格式 + 转码）、推送、分享 |
| **C（可长期缺失）** | 系统限制或生态空白 | 只在 UI 上给出「当前端不支持」并引导到服务端 | 本地推理、本地训练、cloudflared/EasyTier 拉起、后台常驻 |

规则：

1. 任何 B/C 级能力缺失都必须在对应页面有可见提示，不允许静默失败。
2. B 级项超过两个迭代未补齐，视为需要重新评估技术路线并更新本文。
3. C 级项若平台后来放开（如鸿蒙允许长时任务），先在本表改级再实现。
4. 鸿蒙构建由 `flutter build ohos`（ohos 插件）完成，本仓库只提交 Dart 侧代码与脚本，
   `ohos/` 目录由脚本生成，不进版本库。

## 4. 模块映射（main → Flutter）

| main 模块 | Flutter 目标位置 | 说明 |
| --- | --- | --- |
| `app/.../engine/ServerManager` | `lib/core/service/instance_manager.dart` | 进程/端口/生命周期抽象，桌面与 Android 用条件实现 |
| `app/.../engine/Gateway` | `lib/core/service/gateway.dart` | 纯 Dart 实现的本地 HTTP 网关，与 UI 完全解耦 |
| `app/.../engine/HttpClient`、`SearchClient` | `lib/core/net/` | OpenAI 客户端 + DuckDuckGo 检索 |
| `app/.../chat` | `lib/features/chat/` | 会话模型、仓库、控制器 |
| `app/.../crawl` | `lib/core/crawl/` | 链接抓取清洗 |
| `app/.../media` | `lib/core/media/` | 录音、解码、抽帧 |
| `app/.../train` | `lib/features/train/` | 训练流水线与远程训练客户端 |
| `app/.../update` | `lib/core/update/` | 自动更新（桌面/Android） |
| `app/.../ui` + `desktop/.../ui` | `lib/features/*/presentation` + `lib/app/` | 统一 Material 3 设计语言，见 UI 规范文档 |
| `harmony/`、`ios/` | 同一份 Dart 代码的构建目标 | 不再维护四套 UI |
| `tests/` | `test/`（Dart）+ `integration_test/` | 网关行为用 Dart 单测覆盖 |

## 5. 技术选型

| 维度 | 选择 | 理由 |
| --- | --- | --- |
| UI 框架 | Flutter（Material 3，`ColorScheme.fromSeed`） | 一套代码覆盖六端；`flutter_ohos` 分支可产出 HAP |
| 状态管理 | Riverpod（`flutter_riverpod` + `Notifier`/`AsyncNotifier`） | 编译期安全、易测、跨页面共享，不依赖 `BuildContext` |
| 路由 | `go_router`（声明式，支持深链与桌面返回键） | 统一移动/桌面导航语义 |
| 数据模型 | 手写 `fromJson/toJson`（不引 codegen） | 骨架期减少构建链依赖，后续可切 `freezed` |
| 存储 | `shared_preferences`（设置）+ 文件 JSON（会话、参数）+ `path_provider` | 与 main 的落盘语义一致，便于对拍 |
| HTTP | `dio` + 原生 `HttpClient` 流 | 统一拦截器（鉴权/日志/错误码），SSE 手写解析保证首包行为可控 |
| 日志 | `logging` + 自建环形缓冲（200 条） | 对齐 `/v1/logs` 语义 |
| 本地化 | 仅中文起步，预留 `intl` ARB 结构 | 当前产品只有中文 |
| 测试 | `flutter_test` + `dio` 的 `MockAdapter` + 网关端到端脚本 | 关键协议行为必须有测试 |
| 进程管理 | Android 用前台服务插件、桌面用 `Process.start` | 平台差异收敛在 `instance_manager` 一个文件 |
| 鸿蒙 | `flutter_ohos` 工具链 | 允许落后，见第 3 节 |

## 6. 阶段计划

| 阶段 | 内容 | 完成判据 |
| --- | --- | --- |
| **P0 文档与骨架**（本轮） | 基线清单、skills、PRD/接口/UI 文档、可编译骨架、脚本 | 仓库有 `lib/` 骨架、`docs/` 全套文档、`flutter analyze` 待 SDK 环境补齐即可通过 |
| P1 只读客户端 | 设置（服务地址/API Key）、模型列表、对话（流式、思考块、Markdown）、链路日志 | 能用真实网关正常聊天，SSE 行为对齐 `main` |
| P2 服务与网关 | 本地实例管理、统一入口网关（`/v1/*` 全套 + 错误体 + 日志）、语音转写 | 第三方客户端（NextChat/OneAPI）能直接接入 |
| P3 训练与输入增强 | 模型下载、端上训练（本地 + 远程）、图片/录音输入、链接抓取 | 六端功能矩阵对齐第 2 节 |
| P4 发布 | 各端打包脚本、签名、自动更新、Gitee 镜像 | 首次出包，打 tag |

本轮只做 P0，不打包、不发版。

## 7. 非目标（明确不做）

- 不在本分支修 `main` 的既有缺陷（缺陷记入本文第 1.5 节，逐项在 Flutter 版解决）。
- 不提供 Docker/K8s 镜像；容器化仍由 `main` 负责。
- 不重写 `llama.cpp` / `whisper.cpp`；Flutter 版只做调用与协议层。
- 不做多语言与主题自定义（预留结构，不实现）。
- 不提交编译环境、编译产物、模型权重、测试样本。

## 8. 仓库与提交约定

- 目录：`lib/`（Dart 源码）、`platforms/<os>/`（原生壳，提交）、`docs/*.md`（文档）、
  `skills/<name>/SKILL.md`（技能）、`scripts/`（构建与生成脚本）、`test/`（单测）。
- 原生壳纳入版本管理：`platforms/android`、`platforms/ios`、`platforms/linux`、`platforms/macos`、
  `platforms/windows`（鸿蒙壳待 `flutter_ohos` 工具链生成后补 `platforms/ohos`）。
- 根目录的 `android/`、`ios/`、`linux/`、`macos/`、`windows/`、`ohos/` 是
  `scripts/sync-platforms.sh` 建的链接（Windows 用目录联接），**不提交**。
- 不提交：根目录平台链接、`build/`、`.dart_tool/`、`platforms/**/ephemeral|.gradle|local.properties|
  xcuserdata|Pods|GeneratedPluginRegistrant.*` 等壳内构建产物、模型文件、录音样本、截图、安装包。
- 提交粒度：一个可验证的改动一个提交，中文 `type(scope): 摘要`。
- 文档先行：每完成一项先更新对应文档再提交。

## 9. 校验状态

| 项 | 状态 |
| --- | --- |
| 静态检查 `flutter analyze` | ✅ Flutter 3.24.5 / Dart 3.5.4：No issues found |
| 单元测试 `flutter test` | ✅ 41 项通过（SSE、content 拍平、思考拆分、会话格式、错误映射、参数、气泡渲染） |
| 原生壳生成 | ✅ `platforms/` 下已提交五端壳；重新生成用 `scripts/bootstrap-flutter.sh [--force]` |
| 桌面/Android 实机构建 | ⏳ 未验证：本环境缺 `gtk+-3.0` 开发包，`flutter build linux` 停在 CMake；本轮不打包 |
| 鸿蒙构建 | ⏳ 需 `flutter_ohos` + DevEco Studio，壳生成后写入 `platforms/ohos` |

恢复开发时先跑 `scripts/sync-platforms.sh` 建链接，再 `flutter pub get && flutter analyze && flutter test`。

