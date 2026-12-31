# 统一签名文件

从 0.8.3 起，各端共用下面这套签名材料，**发版时不要重新生成**。

> ⚠️ 这些文件随仓库公开分发，等同于公开密钥。它们只用于「同一份安装包在不同机器上可复现、
> 覆盖升级不换签名」，不能当作可信身份证明。正式上架应用商店时请换成自己的开发者证书。

## Android

| 文件 | 说明 |
| --- | --- |
| `android/locallm-release.jks` | 0.3.0 起沿用的签名密钥（别名 `locallm`） |
| `android/keystore.properties` | 路径与口令，`app/build.gradle.kts` 会自动读取 |

- 包名 `io.locallm.app`，签名一致才能覆盖升级；换密钥会导致必须卸载重装（丢数据）
- 构建：`gradle :app:assembleDebug` 或 `assembleRelease`，两者都用这把 key
- 校验：`apksigner verify --print-certs dist/LocalLM-0.8.3-arm64-debug.apk`

## Windows

| 文件 | 说明 |
| --- | --- |
| `windows/locallm-codesign.pfx` | 自签代码签名证书（RSA 3072，10 年，口令 `locallm2026`） |
| `windows/locallm-codesign.crt` / `.cer` | 公钥证书，可导入「受信任的根证书颁发机构」 |
| `windows/locallm-codesign.key` | 私钥（PEM，仅用于重新导出 pfx） |

签名命令（Linux 上用 `osslsigncode`）：

```bash
osslsigncode sign -pkcs12 signing/windows/locallm-codesign.pfx \
  -pass locallm2026 -n "LocalLM" -i https://github.com/wanan7379/LocalLM \
  -in LocalLM-0.8.3-win64.msi -out LocalLM-0.8.3-win64-signed.msi
```

自签证书默认不被 Windows 信任，首次安装会提示「未知发布者」；把 `.cer` 导入
「受信任的根证书颁发机构」后不再提示。

## Linux

| 文件 | 说明 |
| --- | --- |
| `linux/locallm-signing.asc` | GPG 公钥 |
| `linux/locallm-signing-secret.asc` | GPG 私钥（无口令，方便 CI） |

```bash
export GNUPGHOME=$(mktemp -d)
gpg --import signing/linux/locallm-signing-secret.asc
dpkg-sig --sign builder dist/LocalLM-0.8.3-linux-x64.deb
rpm --addsign --define "_gpg_name LocalLM Release" dist/LocalLM-0.8.3-linux-x64.rpm
```

## macOS

| 文件 | 说明 |
| --- | --- |
| `macos/entitlements.plist` | 允许 JIT / 未签名可执行内存，Compose + JVM 需要 |
| `macos/README.md` | Developer ID 与公证步骤 |

没有 Apple Developer ID 时用 ad-hoc 签名（`codesign -s -`），包能跑但未公证，
首次打开需右键「打开」。仓库里不放 Apple 证书（无法凭空生成）。

## HarmonyOS

| 文件 | 说明 |
| --- | --- |
| `harmony/README.md` | DevEco 自动签名 / 手动 p12+cer+p7b 流程 |

鸿蒙签名材料必须由华为 AppGallery Connect 签发，无法在仓库里离线生成；
`harmony/build-profile.json5` 已预留 `signingConfigs` 段，填好证书路径即可复用。
