# macOS 签名与公证

仓库里没有 Apple Developer ID 证书（必须由 Apple 签发，无法离线生成），所以 0.8.3 的
`pkg` / `dmg` 采用 **ad-hoc 签名**：

```bash
codesign --force --deep --options runtime \
  --entitlements signing/macos/entitlements.plist \
  -s - /Applications/LocalLM.app
```

ad-hoc 包的特征：

- 能在任意 macOS 上运行，但未通过 Gatekeeper 公证，首次打开需要右键「打开」
  或在「系统设置 → 隐私与安全性」里放行
- 不能用 `spctl --assess` 通过校验

## 换成正式证书

1. 从 Apple Developer 下载 `Developer ID Application` 证书，导出 `.p12`
2. 替换签名命令：

```bash
codesign --force --deep --options runtime \
  --entitlements signing/macos/entitlements.plist \
  -s "Developer ID Application: Your Name (TEAMID)" /Applications/LocalLM.app
```

3. 公证：

```bash
xcrun notarytool submit LocalLM-0.8.3-macos-arm64.dmg \
  --apple-id <你的 Apple ID> --team-id <TEAMID> --password <App 专用密码> --wait
xcrun stapler staple dist/LocalLM-0.8.3-macos-arm64.dmg
```

证书放进 `signing/macos/` 后（`.p12` + 口令写在 `signing/macos/README.md` 里），
后续发版直接复用，不需要重新申请。
