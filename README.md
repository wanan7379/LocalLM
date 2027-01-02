# LocalLM · Flutter 分支

[![Flutter CI](https://github.com/wanan7379/LocalLM/actions/workflows/flutter.yml/badge.svg?branch=flutter)](https://github.com/wanan7379/LocalLM/actions/workflows/flutter.yml)

这是 LocalLM 的 **Flutter 分支（`flutter`）**，未来主力分支。一套 Dart 代码覆盖
Android、iOS、Windows、Linux、macOS 与 HarmonyOS NEXT；鸿蒙允许落后新特性。

当前状态：**P0 文档 + skills + 骨架**，不出包、不发版。

## 与 `main` 的关系

| | `main` | `flutter`（本分支） |
| --- | --- | --- |
| 实现 | Kotlin/Compose（Android）、Compose Desktop、SwiftUI、ArkTS 四套 | 一套 Flutter |
| 版本号 | 0.10.1（对照基线） | 1.0.0（独立编号） |
| 历史 | 完整发布历史 | 孤儿分支，从零开始 |
| 关系 | 功能对照表 + 原生二进制来源 | 重写实现，不复用代码 |

`main` 仍是当前可发布的实现；本分支只作为后续开发目标，两者互不合并。
能力基线、鸿蒙分级规则、模块映射都在 [docs/Flutter迁移基线清单.md](docs/Flutter迁移基线清单.md)。

## 目录约定

```
lib/
  main.dart            入口
  app/                 应用装配：主题、路由、外壳、通用组件
  core/                跨功能基础设施：配置、网络、SSE、存储、日志、平台能力
    service/           实例管理与统一网关（P2 填充）
  features/            按功能分包：chat / models / server / settings / train
platforms/             原生壳（提交）：android / ios / linux / macos / windows（鸿蒙待工具链）
docs/                  全部文档（* -<skill名称>.md 为 skill 产物）
skills/                研发流程 Skill 原文与索引
scripts/               原生壳生成、根链接与打包脚本
test/                  单元测试
```

原生壳放在 `platforms/<os>`，随仓库提交。Flutter 工具只认根目录下的 `android/`、`ios/`、
`linux/`、`macos/`、`windows/`、`ohos/`，构建前用脚本「复制」过去：

```bash
bash scripts/sync-platforms.sh          # 复制（默认，构建用）
bash scripts/sync-platforms.sh --link   # 软链（仅浏览时用，构建会失败）
```

不用软链的原因：Gradle / Xcode 会把路径解析成真实路径，软链会让它们以为工程根在
`platforms/`，从而找不到 `.dart_tool` 而构建失败（CI 上已踩过）。根目录复制出来的平台目录
由 `.gitignore` 排除，改原生壳请改 `platforms/<os>` 再重新同步。

不提交：根目录的平台副本、`build/`、`platforms/**/ephemeral|.gradle|local.properties` 等壳内
构建产物、模型权重、录音样本、安装包。

## 文档

| 文档 | 内容 |
| --- | --- |
| [Flutter迁移进度](docs/Flutter迁移进度.md) | **当前做到哪、还差什么、怎么验证** |
| [Flutter迁移基线清单](docs/Flutter迁移基线清单.md) | 对照 0.10.1 的能力盘点、六端矩阵、鸿蒙分级、模块映射、阶段计划 |
| [需求规格-PRD](docs/需求规格-PRD.md) | 用户故事与验收标准 |
| [开发执行计划](docs/开发执行计划.md) | 任务顺序、完成契约、暂停与恢复 |
| [接口设计](docs/接口设计-api-design-principles.md) | `/v1/*` 契约、SSE 状态机、错误码 |
| [UI 规范](docs/UI规范-ui-ux-pro-max.md) | 设计令牌、布局、组件、可访问性 |
| [视觉调性](docs/视觉调性-frontend-design.md) | 设计取舍与「不做什么」 |
| [skills/README](skills/README.md) | 收录的 Skill 及来源 |

## 恢复开发

```bash
# 1. 若 worktree 不在了
git worktree add /workspace/locallm-flutter flutter && cd /workspace/locallm-flutter

# 2. 依赖、链接与检查（原生壳已在仓库，无需重新生成）
bash scripts/sync-platforms.sh
flutter pub get && flutter analyze && flutter test

# 3. 需要重新生成/新增平台时
bash scripts/bootstrap-flutter.sh          # 只补缺失平台
bash scripts/bootstrap-flutter.sh --force  # 覆盖重生成
```

当前校验状态：Flutter 3.24.5 / Dart 3.5.4 下 `flutter analyze` 无问题、`flutter test` 41 项全通过。

## 已经能做什么（P1 只读客户端）

- **设置**：填服务地址与 API Key，保存即生效；「测试连接」显示模型数量或中文错误原因
- **模型**：`/v1/models` 列表、能力标签（视觉 / 思考 / 可训练 / 仅推理 / 后端 / ctx）与详情
- **对话**：流式增量渲染、思考折叠块、Markdown（代码块/表格）、停止生成、失败重试、多会话切换与删除、参数面板落盘
- **链路日志**：本机请求记录 + 服务端 `GET /v1/logs` 双 Tab
- **会话**：`sessions.json` 与 `main` 的 `ChatStore` 字段兼容

未做：图片/语音输入（P3）、本地实例与网关（P2）、打包与鸿蒙壳。

然后从 [开发执行计划](docs/开发执行计划.md) 第 1 节第一个未完成任务继续。

## 提交约定

- 一个可验证改动一个提交，中文 `type(scope): 摘要`。
- 文档先行：先更新 `docs/` 再动代码。
- 平台差异只允许出现在 `lib/core/platform/`，其余代码不分端。

## License

MIT，同 `main` 分支。
