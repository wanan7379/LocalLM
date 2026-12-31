# HarmonyOS 签名

鸿蒙的签名材料由华为签发，无法像 Android keystore 那样离线生成：

- `*.p12`：密钥库（本地生成后上传到 AGC）
- `*.cer`：AppGallery Connect 签发的发布证书
- `*.p7b`：Profile 文件（绑定包名与证书）

## 方式一：DevEco 自动签名（推荐，本机调试）

1. DevEco Studio → File → Project Structure → Signing Configs
2. 勾选 **Automatically generate signature**，登录华为账号
3. 连接真机运行，IDE 会自动写入 `build-profile.json5` 的 `signingConfigs`

自动签名只适合调试，不能上架。

## 方式二：手动签名（复用同一套证书）

1. 在 AGC 创建应用（包名 `io.locallm.harmony`），申请发布证书与 Profile
2. 把 `locallm.p12`、`locallm.cer`、`locallm.p7b` 放进本目录
3. 在 `harmony/build-profile.json5` 的 `app.signingConfigs` 里填：

```json5
{
  "name": "release",
  "type": "HarmonyOS",
  "material": {
    "certpath": "../signing/harmony/locallm.cer",
    "storePassword": "<加密后的口令>",
    "keyAlias": "locallm",
    "keyPassword": "<加密后的口令>",
    "profile": "../signing/harmony/locallm.p7b",
    "signAlg": "SHA256withECDSA",
    "storeFile": "../signing/harmony/locallm.p12"
  }
}
```

4. 构建：`hvigorw assembleHap --mode module -p product=default`

证书与 Profile 一次申请可长期复用（有效期通常 1 年，到期在 AGC 续期即可）。
