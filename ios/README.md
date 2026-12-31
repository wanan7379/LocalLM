# LocalLM for iOS

iOS 端和鸿蒙端一样是**客户端**：推理由同一局域网里运行 LocalLM 的电脑/手机完成，
App 通过 OpenAI 兼容接口（默认 `http://127.0.0.1:8080/v1`）访问。

## 工程

```
ios/
  LocalLM.xcodeproj          可直接用 Xcode 打开
  LocalLM/
    LocalLMApp.swift         入口
    ContentView.swift        对话界面 + 设置
    ChatApi.swift            /v1/models、/v1/chat/completions
    Config.swift             地址 / Key / 模型（UserDefaults）
    Info.plist               允许本地网络与明文 HTTP
```

## 构建

1. macOS 上用 Xcode 15+ 打开 `LocalLM.xcodeproj`
2. Signing & Capabilities 里选自己的 Team（bundle id 默认 `io.locallm.ios`，可改）
3. 连真机运行，或 Product → Archive 导出 IPA

未签名 IPA 需要自签工具（AltStore / Sideloadly）才能装到非越狱设备。

## 使用

1. 电脑端 LocalLM「服务」页启动模型，需要跨设备时打开「允许局域网访问」
2. iOS「设置」里填 `http://<电脑IP>:8080/v1`，有 API Key 就一并填
3. 点保存会自动拉 `/v1/models`，选中模型后即可对话

## 公网调试

用 cloudflared / frp / ssh -R 把本机 8080 映射到公网，iOS 里填映射后的地址即可。
务必开启 API Key，HTTP 明文不要长期暴露。

## 状态

工程与代码完整，但**未在真机 / 模拟器验证**：本仓库的构建环境是 Linux，没有 Xcode。
