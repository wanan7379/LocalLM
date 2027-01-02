#!/usr/bin/env bash
# 生成各端原生壳（提交到 platforms/），建好根目录链接，然后做一次静态检查。
#
# 用法：
#   bash scripts/bootstrap-flutter.sh            # 只补缺失的平台
#   bash scripts/bootstrap-flutter.sh --force    # 重新生成已有平台（会覆盖）
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

ORG="io.locallm"
PROJECT="locallm"
TMP_DIR=".flutter-shells"
DESKTOP_ANDROID=(android ios linux macos windows)
FORCE=0
if [ "${1:-}" = "--force" ]; then
  FORCE=1
fi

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

echo "== Flutter 版本 =="
flutter --version

echo "== 在 $TMP_DIR 里生成原生壳 =="
rm -rf "$TMP_DIR"
mkdir -p "$TMP_DIR"
flutter create \
  --org "$ORG" \
  --project-name "$PROJECT" \
  --platforms=android,ios,linux,macos,windows \
  "$TMP_DIR"

mkdir -p platforms
for platform in "${DESKTOP_ANDROID[@]}"; do
  if [ -d "platforms/$platform" ] && [ "$FORCE" -ne 1 ]; then
    echo "跳过已有 platforms/$platform（--force 可覆盖）"
    continue
  fi
  rm -rf "platforms/$platform"
  mv "$TMP_DIR/$platform" "platforms/$platform"
  echo "已生成 platforms/$platform"
done

echo "== 鸿蒙壳 =="
if flutter create --help 2>/dev/null | grep -q 'ohos'; then
  rm -rf "$TMP_DIR/ohos"
  flutter create --org "$ORG" --project-name "$PROJECT" --platforms ohos "$TMP_DIR"
  if [ -d "platforms/ohos" ] && [ "$FORCE" -ne 1 ]; then
    echo "跳过已有 platforms/ohos（--force 可覆盖）"
  else
    rm -rf "platforms/ohos"
    mv "$TMP_DIR/ohos" "platforms/ohos"
    echo "已生成 platforms/ohos（需 DevEco Studio 签名后构建）"
  fi
else
  cat <<'MSG'
当前 Flutter 工具链不含 ohos 平台，跳过鸿蒙壳。启用方式：
  1. 使用 flutter_ohos 工具链（Flutter 的鸿蒙分支）；
  2. export PATH="<flutter_ohos>/bin:$PATH"；
  3. 重跑本脚本，然后 flutter build ohos --debug。
鸿蒙端允许落后新特性，缺口见 docs/Flutter迁移基线清单.md 第 3 节。
MSG
fi

rm -rf "$TMP_DIR"

echo "== 建根目录链接 =="
bash scripts/sync-platforms.sh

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

原生壳在 platforms/ 下，已纳入版本管理；根目录的 android/ ios/ ... 是脚本建的链接，不提交。
MSG
