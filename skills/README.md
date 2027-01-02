# Skills 索引

本目录保存 Flutter 分支使用的 Skill 原文，来源是
[软件研发全生命周期：精选 Skills 推荐指南](https://www.cnblogs.com/chenyanbin/p/19678817)
列出的 skills.sh 条目，以及 [skills.yangsir.net](https://skills.yangsir.net/) 的补充检索。

约定：

- 每个 Skill 一个目录：`skills/<name>/SKILL.md`，内容与上游仓库一致，不改写。
- 只收录与本项目相关的条目；纯 Web/React/Java/Python 专用的未收录，取舍见下表「用途」。
- 上游 `references/`、`assets/` 未随附（体积与授权），需要时按「来源」回上游仓库取。
- 用 Skill 产出的文档统一写到 `docs/*-<skill名称>.md`。

## 收录清单

| Skill | 来源 | 用途 | 本项目产出 |
| --- | --- | --- | --- |
| `prd-generator` | https://github.com/jamesrochabrun/skills/tree/main/skills/prd-generator | 把模糊想法变成带验收标准的需求文档 | [docs/需求规格-PRD.md](../docs/需求规格-PRD.md) |
| `executing-plans` | https://github.com/obra/superpowers/tree/main/skills/executing-plans | 先计划后执行、按步骤推进并校验 | [docs/开发执行计划.md](../docs/开发执行计划.md) |
| `api-design-principles` | https://github.com/wshobson/agents/tree/main/plugins/backend-development/skills/api-design-principles | REST 设计、错误码、版本与安全规范 | [docs/接口设计-api-design-principles.md](../docs/接口设计-api-design-principles.md) |
| `ui-ux-pro-max` | https://github.com/nextlevelbuilder/ui-ux-pro-max-skill/tree/main/.claude/skills/ui-ux-pro-max | 设计体系、配色、排版、可访问性、跨框架 UI 规范 | [docs/UI规范-ui-ux-pro-max.md](../docs/UI规范-ui-ux-pro-max.md) |
| `frontend-design` | https://github.com/anthropics/skills/tree/main/skills/frontend-design | 视觉调性，避免「模板感」 | [docs/视觉调性-frontend-design.md](../docs/视觉调性-frontend-design.md) |
| `expo-native-ui` | https://github.com/expo/skills/tree/main/plugins/expo/skills/expo-native-ui | 原生质感：HIG 风格、语义色、控件、视觉特效（文章里的 `building-native-ui`，上游现名 `expo-native-ui`） | 并入 UI 规范文档 |
| `canvas-design` | https://github.com/anthropics/skills/tree/main/skills/canvas-design | 静态视觉产出（图标/插画/启动图方向） | 骨架期未产出 |
| `web-design-guidelines` | https://github.com/vercel-labs/agent-skills/tree/main/skills/web-design-guidelines | UI 审查清单（可访问性、响应式、交互细节） | 并入 UI 规范文档「自检清单」 |
| `code-reviewer` | https://github.com/google-gemini/gemini-cli/tree/main/.gemini/skills/code-reviewer | 提 PR 前的代码审查 | 评审分支改动时使用 |
| `code-review-excellence` | https://github.com/wshobson/agents/tree/main/plugins/developer-essentials/skills/code-review-excellence | 审查标准与反馈方法 | 评审分支改动时使用 |
| `pr-creator` | https://github.com/google-gemini/gemini-cli/tree/main/.gemini/skills/pr-creator | 规范化 PR 描述 | 合并回主干时使用 |
| `webapp-testing` | https://github.com/anthropics/skills/tree/main/skills/webapp-testing | Playwright 端到端测试（Web 场景） | Flutter 侧改用 `flutter_test` / `integration_test` |
| `doc-coauthoring` | https://github.com/anthropics/skills/tree/main/skills/doc-coauthoring | 文档共写流程（替代指南里已下架的 `update-docs`） | 本目录与 `docs/` 的文档结构 |

## 未收录说明

指南中的 `vercel-react-best-practices`、`vercel-composition-patterns`、
`vercel-react-native-skills`、`fullstack-developer`、`java-spring-boot`、
`python-design-patterns`、`agent-browser`、`audit-website` 与本项目的 Flutter/Dart 技术栈
不匹配（`main` 分支的 Kotlin/Swift/ArkTS 代码也不再改动），故只留索引不落盘。

## 使用方式

这些文件是给接手开发的人（或 AI 代理）读的流程约束，不是可执行脚本：

1. 动手前读对应 Skill 的 `SKILL.md`；
2. 按 Skill 的步骤产出 `docs/*-<skill名称>.md`；
3. 文档先提交，再动代码。
