#!/usr/bin/env bash
# 生成 macOS 安装包：pkg（flat package）与 dmg（HFS 混合镜像 + UDIF）
# 用法: scripts/package-macos.sh <arm64|x64> [版本]
# 依赖: xar、mkbom（bomutils）、cpio、genisoimage、dmg（libdmg-hfsplus）
set -euo pipefail

ARCH=${1:?用法: package-macos.sh <arm64|x64> [版本]}
VERSION=${2:-0.10.1}
ROOT=/workspace
VENDOR=$ROOT/.vendor
REPO=$ROOT/locallm
DIST=$REPO/dist
STAGE_ROOT=$VENDOR/build-macos/$ARCH
APP=$STAGE_ROOT/LocalLM.app
JAR=$REPO/desktop/build/libs/LocalLM-macos-$ARCH.jar
LLAMA_TGZ=$VENDOR/mac/llama-mac-$ARCH.tar.gz
JRE_TGZ=$VENDOR/mac/jre-mac-$ARCH.tar.gz

XAR=${XAR:-$VENDOR/tools/xar/xar/src/xar}
MKBOM=${MKBOM:-$VENDOR/tools/bomutils/build/bin/mkbom}
DMG=${DMG:-$VENDOR/tools/libdmg-hfsplus/build/dmg/dmg}

case "$ARCH" in
  arm64) MAC_ARCH=arm64 ;;
  x64)   MAC_ARCH=x86_64 ;;
  *) echo "不支持的架构: $ARCH"; exit 1 ;;
esac

[ -f "$JAR" ] || { echo "缺少 $JAR（先 gradle :desktop:fatJar -PdesktopTarget=macos-$ARCH）"; exit 1; }
[ -f "$LLAMA_TGZ" ] || { echo "缺少 $LLAMA_TGZ"; exit 1; }
[ -f "$JRE_TGZ" ] || { echo "缺少 $JRE_TGZ"; exit 1; }
[ -x "$XAR" ] || { echo "缺少 xar: $XAR"; exit 1; }
[ -x "$MKBOM" ] || { echo "缺少 mkbom: $MKBOM"; exit 1; }
[ -x "$DMG" ] || { echo "缺少 dmg: $DMG"; exit 1; }
command -v genisoimage >/dev/null || { echo "缺少 genisoimage"; exit 1; }
command -v cpio >/dev/null || { echo "缺少 cpio"; exit 1; }

echo "== 准备 .app =="
rm -rf "$STAGE_ROOT"
mkdir -p "$APP/Contents/MacOS" "$APP/Contents/Resources/bin"
cp "$JAR" "$APP/Contents/Resources/LocalLM.jar"

echo "== 解包 llama-server（Metal） =="
mkdir -p "$STAGE_ROOT/llama"
tar -xzf "$LLAMA_TGZ" -C "$STAGE_ROOT/llama"
LLAMA_DIR=$(find "$STAGE_ROOT/llama" -maxdepth 1 -mindepth 1 -type d | head -1)
cp "$LLAMA_DIR/llama-server" "$APP/Contents/Resources/bin/"
cp "$LLAMA_DIR"/*.dylib "$APP/Contents/Resources/bin/" 2>/dev/null || true
chmod 755 "$APP/Contents/Resources/bin/llama-server"

echo "== 解包 JRE =="
mkdir -p "$STAGE_ROOT/jre"
tar -xzf "$JRE_TGZ" -C "$STAGE_ROOT/jre"
JRE_HOME=$(find "$STAGE_ROOT/jre" -type d -path "*/Contents/Home" | head -1)
[ -n "$JRE_HOME" ] || { echo "JRE 结构不对，找不到 Contents/Home"; exit 1; }
cp -a "$JRE_HOME" "$APP/Contents/Resources/runtime"
chmod 755 "$APP/Contents/Resources/runtime/bin/java"

echo "== 启动器与 Info.plist =="
cat > "$APP/Contents/MacOS/LocalLM" <<'SH'
#!/bin/sh
RES="$(cd "$(dirname "$0")/../Resources" && pwd)"
DATA="$HOME/Library/Application Support/LocalLM"
mkdir -p "$DATA/models" "$DATA/logs"
exec "$RES/runtime/bin/java" -Xmx2g \
  -Dlocallm.home="$DATA" -Dlocallm.bin="$RES/bin" \
  -jar "$RES/LocalLM.jar" "$@"
SH
chmod 755 "$APP/Contents/MacOS/LocalLM"

cat > "$APP/Contents/Info.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>CFBundleName</key><string>LocalLM</string>
  <key>CFBundleDisplayName</key><string>LocalLM</string>
  <key>CFBundleIdentifier</key><string>io.locallm.desktop</string>
  <key>CFBundleVersion</key><string>$VERSION</string>
  <key>CFBundleShortVersionString</key><string>$VERSION</string>
  <key>CFBundlePackageType</key><string>APPL</string>
  <key>CFBundleExecutable</key><string>LocalLM</string>
  <key>CFBundleInfoDictionaryVersion</key><string>6.0</string>
  <key>LSMinimumSystemVersion</key><string>11.0</string>
  <key>LSArchitecturePriority</key><array><string>$MAC_ARCH</string></array>
  <key>NSHighResolutionCapable</key><true/>
  <key>NSRequiresAquaSystemAppearance</key><false/>
  <key>NSSupportsAutomaticGraphicsSwitching</key><true/>
</dict>
</plist>
PLIST
printf 'APPL????' > "$APP/Contents/PkgInfo"

echo "== 打包 pkg =="
PKG_ROOT=$STAGE_ROOT/pkgroot
rm -rf "$PKG_ROOT"
mkdir -p "$PKG_ROOT/Applications"
cp -a "$APP" "$PKG_ROOT/Applications/LocalLM.app"
( cd "$PKG_ROOT" && find . -print | cpio -o -H odc 2>/dev/null | gzip -9n ) > "$STAGE_ROOT/Payload"
"$MKBOM" "$PKG_ROOT" "$STAGE_ROOT/Bom"
cat > "$STAGE_ROOT/PackageInfo" <<EOF
<?xml version="1.0" encoding="utf-8"?>
<pkg-info format-version="2" identifier="io.locallm.desktop" version="$VERSION"
          install-location="/" auth="root" relocatable="false" overwrite="true">
  <payload numberOfFiles="$(find "$PKG_ROOT" -type f | wc -l)" installKBytes="$(du -sk "$PKG_ROOT" | cut -f1)"/>
</pkg-info>
EOF
( cd "$STAGE_ROOT" && "$XAR" --compression none -cf "$DIST/LocalLM-$VERSION-macos-$ARCH.pkg" \
  PackageInfo Bom Payload )

echo "== 打包 dmg =="
TREE=$STAGE_ROOT/dmg
rm -rf "$TREE"
mkdir -p "$TREE"
cp -a "$APP" "$TREE/LocalLM.app"
cat > "$TREE/安装说明.txt" <<'TXT'
把 LocalLM.app 拖进「应用程序」即可。
首次打开若提示“无法验证开发者”，请右键选择“打开”，或到
系统设置 → 隐私与安全性 → 仍要打开。
模型与日志存放在 ~/Library/Application Support/LocalLM
TXT
genisoimage -quiet -V "LocalLM $VERSION" -hfs -hfs-type APPL -hfs-creator LocL \
  -D -R -o "$STAGE_ROOT/LocalLM.iso" "$TREE"
"$DMG" "$STAGE_ROOT/LocalLM.iso" "$DIST/LocalLM-$VERSION-macos-$ARCH.dmg"

ls -lh "$DIST"/LocalLM-"$VERSION"-macos-"$ARCH".*
