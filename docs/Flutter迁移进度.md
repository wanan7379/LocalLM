# Flutter 迁移进度

本文件记录 `flutter` 分支的实际进度：做到哪、还差什么、怎么验证。
能力定义与验收标准仍以 [Flutter迁移基线清单](Flutter迁移基线清单.md) 和
[需求规格-PRD](需求规格-PRD.md) 为准；本文只记「当前状态」。

## 1. 快照

| 项 | 值 |
| --- | --- |
| 分支 | `flutter`（孤儿分支，从零开始） |
| 最近提交 | `80abbed docs: README 补 P1 能力与校验状态` |
| 对照基线 | `main` 的 v0.10.1（提交 `658970c`） |
| 版本号 | `1.0.0+1`（独立编号，不继承 0.x） |
| 工具链 | Flutter 3.24.5 / Dart 3.5.4（本地 `.toolchain`，不进仓库） |
| 代码量 | `lib/` 4323 行、`test/` 522 行 |
| CI | `.github/workflows/flutter.yml` 全绿：格式 + analyze + test，Linux 与 Android 调试构建 |
| 静态检查 | `flutter analyze` → No issues found |
| 单元测试 | `flutter test` → 41 项全通过 |
| 出包 | 未出包（按计划 P4 才做） |

## 2. 阶段进度

| 阶段 | 状态 | 说明 |
| --- | --- | --- |
| **P0 文档 + skills + 骨架** | ✅ 完成 | 6 份文档、13 个 skill、主题/路由/core/features 骨架、五端原生壳、脚本 |
| **P1 只读客户端** | ✅ 代码完成 | 设置、模型列表、流式对话、参数面板、会话持久化、链路日志；**尚未与真实网关联调** |
| **P2 服务与网关** | ⬜ 未开始 | 本机实例管理、Dart 侧 `/v1/*` 网关、语音转写 |
| **P3 训练与输入增强** | ⬜ 未开始 | 模型下载、端上训练、图片/录音、链接抓取 |
| **P4 发布** | ⬜ 未开始 | 打包脚本、签名、自动更新、Gitee 镜像 |

## 3. 六端当前形态

| 端 | 现在能做什么 | 说明 |
| --- | --- | --- |
| Android | 连本机/远端网关聊天、看模型与日志 | 壳已提交，未在真机跑过 |
| Windows / Linux / macOS | 同上 | `platforms/` 已提交；Linux 构建本环境缺 GTK 未验证 |
| iOS | 同上（纯客户端） | 壳已提交，需 Xcode 自签，未跑过 |
| HarmonyOS NEXT | 暂无 | `platforms/ohos` 待 `flutter_ohos` 工具链生成 |

即：**六端目前都是「客户端形态」**，还没有「服务端形态」——本机起不了 `llama-server`，
也还没有统一入口网关。

## 4. 已完成（可对照代码）

| 模块 | 产物 | 状态 |
| --- | --- | --- |
| 协议层 | [api_client.dart](lib/core/net/api_client.dart)、[api_error.dart](lib/core/net/api_error.dart)、[api_types.dart](lib/core/net/api_types.dart) | 地址归一化、鉴权、错误体映射、`/v1/models`、`/v1/logs`、流式 `streamChat` |
| SSE | [sse.dart](lib/core/net/sse.dart)、[chat_chunk.dart](lib/features/chat/domain/chat_chunk.dart) | 分片切断、CRLF、注释行、多行 data、`[DONE]`、`finish_reason`、reasoning 三别名 |
| content 兼容 | [content_flatten.dart](lib/core/net/content_flatten.dart) | 多层数组/多模态拍平（移植对照分支 `PromptContent`） |
| 思考链路 | [think_splitter.dart](lib/features/chat/domain/think_splitter.dart) | 正文标签拆到思考通道，跨分片安全 |
| 设置 | [settings_page.dart](lib/features/settings/presentation/settings_page.dart)、[settings_store.dart](lib/core/storage/settings_store.dart) | BaseURL/API Key 落盘、测试连接、本机信息、日志入口 |
| 模型 | [models_page.dart](lib/features/models/presentation/models_page.dart) | 四态、下拉刷新、能力标签、详情 |
| 对话 | [chat_page.dart](lib/features/chat/presentation/chat_page.dart) 及 widgets | 流式渲染、Markdown、思考折叠、停止/重试、模型选择、参数面板 |
| 会话 | [session_store.dart](lib/features/chat/data/session_store.dart) | `sessions.json`，字段与对照分支兼容；新建/切换/删除 |
| 参数 | [chat_params_store.dart](lib/core/storage/chat_params_store.dart) | 采样、思考、联网检索参数落盘 |
| 日志 | [logs_page.dart](lib/features/logs/presentation/logs_page.dart) | 本机环形 200 条 + 服务端 `/v1/logs` 双 Tab |
| 主题/外壳 | `lib/app/theme/`、`lib/app/router.dart`、`lib/app/widgets/` | 设计令牌、响应式导航、占位组件 |
| 工程 | [bootstrap-flutter.sh](scripts/bootstrap-flutter.sh)、[sync-platforms.sh](scripts/sync-platforms.sh)、`platforms/` | 五端壳提交、根目录复制（软链会让 Gradle 找不到工程根）、脚本可重复执行 |

## 5. 未完成

### 5.1 P2 服务与网关（下一步）

| 缺口 | 要做的事 | 验收 |
| --- | --- | --- |
| 实例管理 | `lib/core/service/`：起停 `llama-server`、端口从 8081 避让、线程分配、单停/全停 | 桌面与 Android 能起两个实例并各自响应 |
| 统一网关 | Dart 实现 `/v1/models`、`/v1/chat/completions`（含 SSE 转发与补丁）、`/v1/logs`、错误体、鉴权 | NextChat / OneAPI 直连可用 |
| 模型路由 | `local/auto/default` 回落第一个实例，未知模型 404 并列出可用 | 与基线 1.2 节一致 |
| 后台形态 | 桌面托盘常驻、Android 前台服务 | 关窗后服务仍可访问 |
| 语音转写 | `/v1/audio/transcriptions`（multipart，wav/mp3/flac） | 容器或桌面跑通一次转写 |
| 服务页 | 实例卡片、网关开关、端口、链路日志 | 替换当前占位页 |

### 5.2 P3 训练与输入增强

- 模型下载/删除/磁盘占用、下载队列与进度（GGUF、mmproj、whisper）
- 端上训练流水线（`llama-quantize` → `llama-finetune` → `trained-*.gguf`）+ 训练页
- 远程训练客户端（`GET/POST /v1/train`、`/v1/train/stop` 轮询）
- 图片输入（相册/拍照 → base64 `image_url`）、录音转写、链接抓取清洗
- 训练页目前仍是占位（`/train` 路由已留）

### 5.3 P4 发布

- 打包脚本：APK / Windows zip+MSI / Linux deb+rpm / macOS pkg+dmg
- 应用图标与启动图（对照分支只有矢量 `ic_launcher.xml`，需要导出 PNG 并接入各端）
- 签名材料、自动更新（GitHub + Gitee 回落）、版本号与 CHANGELOG
- 安装脚本与 Gitee Release 镜像

### 5.4 工程配套

| 缺口 | 影响 |
| --- | --- |
| ~~无 CI~~ | ✅ 已补：`flutter` 分支 push/PR 触发，跑格式、analyze、41 项测试，并构建 Linux 与 Android 调试产物；Gitee 侧未配流水线 |
| 无 `integration_test/` | 流式对话只能手测 |
| 无 `.metadata` | `flutter create` 迁移标记缺失（不影响构建） |
| 依赖版本偏旧 | 42 个包有新版；`pubspec.yaml` 区间按 3.24 锁定 |
| 无本地化 ARB | 只有 `zh_CN`，未建结构 |
| 无桌面窗口最小尺寸/标题配置 | 需要时改 `platforms/*/runner` |

### 5.5 验证缺口（最重要）

| 项 | 现状 |
| --- | --- |
| 真实网关联调 | **没做过**。流式解析、错误体、思考块都只有单测覆盖 |
| 桌面运行 | Linux 构建已在 CI 通过并产出 bundle；本机缺 `libgtk-3-dev`，未做 GUI 运行 |
| Android 真机 | CI 已产出 debug APK；尚未在真机安装运行 |
| iOS / macOS | 未在 Xcode 打开过 |
| 字体缩放 / 无障碍 | 规范写了，未实测 |
| 长会话性能 | 未压测（当前每条消息整表重建） |

## 6. 已知差异与决策

| 项 | 决策 |
| --- | --- |
| ThinkSplitter | 对照分支只剥 `thinking` 字面量、结束标签为空串，实际不分离；Flutter 版改为标签集合 + 跨分片保留 |
| Markdown | `flutter_markdown` 已停维护，改用 API 兼容的 `flutter_markdown_plus` |
| 会话文件 | 与 `main` 的 `ChatStore` 字段一致，可直读旧数据 |
| 参数面板 | `seed` 暂不做输入框（保持随机）；图片/语音顺延到 P3 |
| 原生壳 | 提交在 `platforms/`，根目录用**复制**同步（`--link` 仅供浏览；Gradle/Xcode 会解析真实路径，软链导致构建失败） |
| 版本号 | Flutter 分支独立从 `1.0.0` 起，不跟随 `main` 的 0.x |

## 7. 校验方法

```bash
export PATH=/workspace/.toolchain/flutter/bin:$PATH   # 本地 SDK
bash scripts/sync-platforms.sh                        # 建根目录链接
flutter pub get
flutter analyze     # 期望：No issues found
flutter test        # 期望：41 项通过
```

联调（需要一台已启动模型的机器）：

```bash
flutter run -d linux     # 或 windows / macos / 真机
# 设置页填 http://<机器IP>:8080/v1 → 测试连接 → 对话
```

## 8. 建议的下一步

1. **真机联调**：用 `main` 起的网关跑一轮对话，确认流式、思考块、停止、错误提示；
   这一步能暴露单测覆盖不到的时序问题。
2. **P2 实例管理 + 网关**：让六端具备服务端形态，才能验证「第三方客户端接入」。
3. **补 CI**：`analyze` + `test` + 桌面构建 smoke，防止后续提交回退。

恢复开发时先看本文第 5 节，再从第 8 节第一条往下推；任务拆解见
[开发执行计划](开发执行计划.md)。
