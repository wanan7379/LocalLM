#!/usr/bin/env bash
# 生成 Linux 发行包：deb / rpm / Arch pkg.tar.zst（x64 或 arm64）
# 用法: scripts/package-linux.sh <x64|arm64> [版本]
set -euo pipefail

ARCH=${1:?用法: package-linux.sh <x64|arm64> [版本]}
VERSION=${2:-0.10.0}
ROOT=/workspace
VENDOR=$ROOT/.vendor
REPO=$ROOT/locallm
DIST=$REPO/dist
STAGE_ROOT=$VENDOR/build-linux/$ARCH
STAGE=$STAGE_ROOT/stage
JRE_TGZ=$VENDOR/jre-linux/jre-$([ "$ARCH" = "arm64" ] && echo aarch64 || echo x64).tar.gz
BIN_SRC=$VENDOR/pkg/LocalLM-linux-$ARCH/bin
JAR=$REPO/desktop/build/libs/LocalLM-linux-$ARCH.jar

case "$ARCH" in
  x64)   DEB_ARCH=amd64; RPM_ARCH=x86_64;  PKG_ARCH=x86_64;  JRE_XZ=x64 ;;
  arm64) DEB_ARCH=arm64; RPM_ARCH=aarch64; PKG_ARCH=aarch64; JRE_XZ=aarch64 ;;
  *) echo "不支持的架构: $ARCH"; exit 1 ;;
esac

[ -f "$JAR" ] || { echo "缺少 $JAR（先 gradle :desktop:fatJar -PdesktopTarget=linux-$ARCH）"; exit 1; }
[ -d "$BIN_SRC" ] || { echo "缺少 $BIN_SRC（先跑 build-linux-native.sh）"; exit 1; }
[ -f "$JRE_TGZ" ] || { echo "缺少 JRE: $JRE_TGZ"; exit 1; }

echo "== 准备目录 =="
rm -rf "$STAGE_ROOT"
mkdir -p "$STAGE/usr/lib/locallm/bin" "$STAGE/usr/bin" "$STAGE/usr/share/applications" "$STAGE/usr/share/doc/locallm"

echo "== 复制程序 =="
cp "$JAR" "$STAGE/usr/lib/locallm/LocalLM.jar"
cp -a "$BIN_SRC/." "$STAGE/usr/lib/locallm/bin/"
chmod 755 "$STAGE/usr/lib/locallm/bin/"*

echo "== 解包 JRE =="
mkdir -p "$STAGE_ROOT/jre"
tar -xzf "$JRE_TGZ" -C "$STAGE_ROOT/jre"
JRE_DIR=$(find "$STAGE_ROOT/jre" -maxdepth 1 -mindepth 1 -type d | head -1)
mv "$JRE_DIR" "$STAGE/usr/lib/locallm/runtime"

echo "== 启动脚本与桌面项 =="
cat > "$STAGE/usr/bin/locallm" <<'SH'
#!/bin/sh
BASE=/usr/lib/locallm
DATA="${XDG_DATA_HOME:-$HOME/.local/share}/locallm"
mkdir -p "$DATA/models" "$DATA/logs"
exec "$BASE/runtime/bin/java" -Dlocallm.home="$DATA" -Dlocallm.bin="$BASE/bin" -jar "$BASE/LocalLM.jar" "$@"
SH
chmod 755 "$STAGE/usr/bin/locallm"

cat > "$STAGE/usr/share/applications/locallm.desktop" <<'DESK'
[Desktop Entry]
Type=Application
Name=LocalLM
Comment=本地大模型推理、OpenAI 兼容接口与端上微调
Exec=locallm
Terminal=false
Categories=Utility;Development;
DESK

cp "$REPO/README.md" "$STAGE/usr/share/doc/locallm/README.md"

echo "== 打包 deb =="
DEB_ROOT=$STAGE_ROOT/deb
rm -rf "$DEB_ROOT"
mkdir -p "$DEB_ROOT/DEBIAN"
SIZE=$(du -sk "$STAGE" | cut -f1)
cat > "$DEB_ROOT/DEBIAN/control" <<EOF
Package: locallm
Version: $VERSION
Section: utils
Priority: optional
Architecture: $DEB_ARCH
Installed-Size: $SIZE
Maintainer: wanan7379 <wanan7379@users.noreply.github.com>
Recommends: libvulkan1
Depends: libc6, libstdc++6, libgcc-s1
Description: LocalLM - 本地大模型推理与微调
 自带 llama.cpp / whisper.cpp 与 JRE 17 的桌面端，支持 OpenAI 兼容接口，
 端上微调、语音转写，x64 版本内置 Vulkan GPU 后端。
EOF
cp -a "$STAGE/." "$DEB_ROOT/"
dpkg-deb --root-owner-group -Zxz --build "$DEB_ROOT" "$DIST/LocalLM-$VERSION-linux-$ARCH.deb" >/dev/null
echo "  -> $DIST/LocalLM-$VERSION-linux-$ARCH.deb"

echo "== 打包 rpm =="
RPMTOP=$STAGE_ROOT/rpmbuild
rm -rf "$RPMTOP"
mkdir -p "$RPMTOP"/{SPECS,BUILD,RPMS,SOURCES,BUILDROOT}
cat > "$RPMTOP/SPECS/locallm.spec" <<EOF
# 交叉打包（arm64）时宿主 strip 认不出目标 ELF，关掉拆包阶段的 strip
%global __strip /bin/true
%global __objdump /bin/true
%global debug_package %{nil}
%global _build_id_links none
Name:           locallm
Version:        $VERSION
Release:        1
Summary:        LocalLM - 本地大模型推理与微调
License:        MIT
URL:            https://github.com/wanan7379/LocalLM
AutoReqProv:    no
Requires:       glibc, libstdc++
Recommends:     vulkan-loader
%description
自带 llama.cpp / whisper.cpp 与 JRE 17 的桌面端，支持 OpenAI 兼容接口、
端上微调、语音转写，x64 版本内置 Vulkan GPU 后端。
%install
cp -a $STAGE/. %{buildroot}/
%files
/usr/lib/locallm
/usr/bin/locallm
/usr/share/applications/locallm.desktop
/usr/share/doc/locallm
%changelog
EOF
rpmbuild --define "_topdir $RPMTOP" --define "_build_id_links none" \
  --target "$RPM_ARCH" -bb "$RPMTOP/SPECS/locallm.spec" >/dev/null 2>&1 \
  || rpmbuild --define "_topdir $RPMTOP" --target "$RPM_ARCH" -bb "$RPMTOP/SPECS/locallm.spec"
RPM_FILE=$(find "$RPMTOP/RPMS" -name '*.rpm' | head -1)
cp "$RPM_FILE" "$DIST/LocalLM-$VERSION-linux-$ARCH.rpm"
echo "  -> $DIST/LocalLM-$VERSION-linux-$ARCH.rpm"

echo "== 打包 Arch pkg.tar.zst =="
PKG_ROOT=$STAGE_ROOT/pkg
rm -rf "$PKG_ROOT"
mkdir -p "$PKG_ROOT"
cp -a "$STAGE/." "$PKG_ROOT/"
PKG_SIZE=$(du -sb "$PKG_ROOT/usr" | cut -f1)
cat > "$PKG_ROOT/.PKGINFO" <<EOF
pkgname = locallm
pkgbase = locallm
pkgver = $VERSION-1
pkgdesc = LocalLM - 本地大模型推理与微调
url = https://github.com/wanan7379/LocalLM
builddate = $(date +%s)
packager = wanan7379
size = $PKG_SIZE
arch = $PKG_ARCH
license = MIT
depend = glibc
depend = gcc-libs
optdepend = vulkan-icd-loader
EOF
tar -C "$PKG_ROOT" --zstd -cf "$DIST/LocalLM-$VERSION-linux-$ARCH.pkg.tar.zst" .PKGINFO usr
echo "  -> $DIST/LocalLM-$VERSION-linux-$ARCH.pkg.tar.zst"

ls -lh "$DIST"/LocalLM-"$VERSION"-linux-"$ARCH".*
