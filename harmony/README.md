# LocalLM for HarmonyOS NEXT

鸿蒙端是**客户端**：不做本地推理，通过 HTTP 调同一局域网里运行 LocalLM 的电脑/手机的统一入口网关
（默认 `http://<IP>:8080/v1`，OpenAI 兼容）。推理、模型下载、训练仍在桌面/Android 端完成。

## 工程结构

```
harmony/
  AppScope/app.json5                 bundleName io.locallm.harmony，版本 0.8.3
  build-profile.json5                产品与签名配置（signingConfigs 预留）
  entry/src/main/ets/
    entryability/EntryAbility.ets    入口 Ability
    pages/Index.ets                  对话界面（设置地址、模型名、API Key）
    common/Config.ets                默认服务地址
    common/ChatApi.ets               /v1/models 与 /v1/chat/completions 封装
```

## 构建

需要 DevEco Studio 5.0（HarmonyOS NEXT SDK API 12+）与 `hvigorw`：

```bash
cd harmony
hvigorw --sync
hvigorw assembleHap --mode module -p product=default
# 产物：entry/build/default/outputs/default/entry-default-signed.hap
```

命令行环境需要先设置 `DEVECO_SDK_HOME` 指向 HarmonyOS SDK，`hvigorw` 在 DevEco 安装目录的
`tools/hvigor/bin` 下。

## 签名

- 调试：DevEco → Project Structure → Signing Configs → 勾选自动签名（登录华为账号）
- 发布：把 AGC 签发的 `p12 / cer / p7b` 放到 `signing/harmony/`，按
  [signing/harmony/README.md](../signing/harmony/README.md) 填 `build-profile.json5`

## 使用

1. 在电脑上启动 LocalLM 服务，打开「允许局域网访问」并把网关地址（如 `192.168.1.23:8080`）填进应用
2. 需要鉴权时把「分享给别人用」里生成的 API Key 一起填上
3. 点「连接」拉取 `/v1/models`，选中模型后即可对话

## 状态

工程与界面代码完整，但**未在真机验证**：本仓库的构建环境没有 HarmonyOS SDK，
`hap` 需要在 DevEco Studio 里构建。已知限制见 [README 的已知限制](../README.md#已知限制)。
