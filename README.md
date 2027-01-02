# LocalLM · Flutter 分支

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
docs/                  全部文档（* -<skill名称>.md 为 skill 产物）
skills/                研发流程 Skill 原文与索引
scripts/               原生壳生成与打包脚本
test/                  单元测试
```

不提交：`android/`、`ios/`、`linux/`、`macos/`、`windows/`、`ohos/`、`build/`、
模型权重、录音样本、安装包。原生壳由脚本生成。

## 文档

| 文档 | 内容 |
| --- | --- |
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

# 2. 生成各端原生壳并检查（需要 Flutter 3.24+）
bash scripts/bootstrap-flutter.sh

# 3. 或手动
flutter pub get && flutter analyze && flutter test
```

然后从 [开发执行计划](docs/开发执行计划.md) 第 1 节第一个未完成任务继续。

## 提交约定

- 一个可验证改动一个提交，中文 `type(scope): 摘要`。
- 文档先行：先更新 `docs/` 再动代码。
- 平台差异只允许出现在 `lib/core/platform/`，其余代码不分端。

## License

MIT，同 `main` 分支。
