#!/usr/bin/env bash
# 生成各端原生壳并做一次静态检查。
#
# 原生壳目录（android/ ios/ linux/ macos/ windows/ ohos/）由本脚本生成，
# 按仓库约定不提交；Dart 代码与本文脚本提交。
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

ORG="io.locallm"
PROJECT="locallm"

if ! command -v flutter >/dev/null 2>&1; then
  cat <<'MSG'
未找到 flutter 命令。

安装 Flutter 3.24+ 后重试：
  https://docs.flutter.dev/get-started/install
国内可设置镜像：
  export PUB_HOSTED_URL=https://pub.flutter-io.cn
  export FLUTTER_STORAGE_BASE_URL=https://storage.flutter-io.cn
MSG
  exit 1
fi

if ! command -v dart >/dev/null 2>&1; then
  echo "警告：未找到 dart 命令，flutter 自带的 dart 应随 SDK 安装" >&2
fi

echo "== Flutter 版本 =="
flutter --version

echo "== 生成桌面与移动端原生壳（跳过已有目录，不覆盖 lib/） =="
flutter create \
  --org "$ORG" \
  --project-name "$PROJECT" \
  --platforms=android,ios,linux,macos,windows \
  .

echo "== 鸿蒙壳 =="
if flutter create --help 2>/dev/null | grep -q 'ohos'; then
  flutter create --org "$ORG" --project-name "$PROJECT" --platforms ohos .
  echo "已生成 ohos/（需 DevEco Studio 签名后构建）"
else
  cat <<'MSG'
当前 Flutter 工具链不含 ohos 平台，跳过鸿蒙壳。启用方式：
  1. 使用 flutter_ohos 工具链（Flutter 的鸿蒙分支）；
  2. export PATH="<flutter_ohos>/bin:$PATH"；
  3. 重跑本脚本，然后 flutter build ohos --debug。
鸿蒙端允许落后新特性，缺口见 docs/Flutter迁移基线清单.md 第 3 节。
MSG
fi

echo "== 依赖与静态检查 =="
flutter pub get
flutter analyze
flutter test

cat <<'MSG'

完成。下一步：
  flutter run -d linux|macos|windows        # 桌面
  flutter run -d <android-device-id>        # Android
  flutter build apk --debug                 # Android 调试包
  flutter build ohos --debug                # 鸿蒙（需 flutter_ohos）

注意：本脚本生成的平台目录不要提交（见 .gitignore）。
MSG
