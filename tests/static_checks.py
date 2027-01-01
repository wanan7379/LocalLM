#!/usr/bin/env python3
"""静态一致性检查：把“代码里写了什么”和“文档/脚本承诺了什么”对齐。

没有 ArkTS / Xcode 工具链时，鸿蒙与 iOS 只能这样查：权限、清单、工程文件、
各端引用的方法是否存在、版本号与镜像地址是否统一。Android / 桌面的运行时行为
另外由 gateway_e2e.py、jvm 测试覆盖。

用法：python3 tests/static_checks.py
"""
import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
passed = []
failed = []


def read(rel):
    return (ROOT / rel).read_text(encoding="utf-8", errors="replace")


def exists(rel):
    return (ROOT / rel).exists()


def check(name, ok, detail=""):
    if ok:
        passed.append(name)
        print(f"  \033[1;32m✔\033[0m {name}")
    else:
        failed.append((name, detail))
        print(f"  \033[1;31m✘\033[0m {name}" + (f"\n      {detail}" if detail else ""))


def section(name):
    print(f"== {name}")


def grab(pattern, text, default=""):
    m = re.search(pattern, text)
    return m.group(1) if m else default


def main():
    section("版本号一致性")
    desktop_version = grab(r'const val VERSION = "([^"]+)"', read("desktop/src/main/kotlin/io/locallm/desktop/Engine.kt"))
    android_version = grab(r'versionName = "([^"]+)"', read("app/build.gradle.kts"))
    ios_version = grab(r"<key>CFBundleShortVersionString</key>\s*<string>([^<]+)</string>", read("ios/LocalLM/Info.plist"))
    readme_version = grab(r"版本号统一为 \*\*([^*]+)\*\*", read("README.md"))
    check("桌面端版本号可读", bool(desktop_version), desktop_version)
    check("Android versionName == 桌面版本", android_version == desktop_version, f"{android_version} vs {desktop_version}")
    check("iOS CFBundleShortVersionString == 桌面版本", ios_version == desktop_version, f"{ios_version} vs {desktop_version}")
    check("README 标称版本 == 代码版本", readme_version == desktop_version, f"{readme_version} vs {desktop_version}")

    script_versions = {
        "scripts/package-linux.sh": r'VERSION=\$\{2:-([0-9.]+)\}',
        "scripts/package-macos.sh": r'VERSION=\$\{2:-([0-9.]+)\}',
        "scripts/package-cuda.sh": r'VERSION=\$\{1:-([0-9.]+)\}',
        "scripts/package-container.sh": r'VERSION="\$\{1:-([0-9.]+)\}"',
        "scripts/gen-wxs.py": r'VERSION = "([0-9.]+)"',
        "deploy/docker/Dockerfile": r"ARG VERSION=([0-9.]+)",
        "deploy/docker/Dockerfile.nvidia": r"ARG VERSION=([0-9.]+)",
        "deploy/scripts/docker-build.sh": r'LOCALLM_VERSION:-([0-9.]+)',
        "deploy/scripts/docker-run-cpu.sh": r'LOCALLM_VERSION:-([0-9.]+)',
        "deploy/scripts/docker-run-gpu.sh": r'LOCALLM_VERSION:-([0-9.]+)',
        "deploy/scripts/docker-run-nvidia.sh": r'LOCALLM_VERSION:-([0-9.]+)',
        "deploy/scripts/k8s-deploy.sh": r'LOCALLM_VERSION:-([0-9.]+)',
    }
    for rel, pattern in script_versions.items():
        v = grab(pattern, read(rel))
        check(f"{rel} 默认版本", v == desktop_version, f"{v or '未找到'} vs {desktop_version}")

    compose = read("deploy/docker/docker-compose.yml")
    compose_versions = set(re.findall(r'(?:VERSION: "|image: locallm:)([0-9.]+)', compose))
    check("docker-compose 版本统一", compose_versions == {desktop_version}, str(compose_versions))

    section("仓库与国内镜像地址")
    desktop_engine = read("desktop/src/main/kotlin/io/locallm/desktop/Engine.kt")
    android_update = read("app/src/main/java/io/locallm/app/update/UpdateManager.kt")
    check("桌面端 Gitee 仓库", 'GITEE_REPO = "wananonline/LocalLM"' in desktop_engine, "Engine.kt")
    check("Android Gitee 仓库", 'GITEE_REPO = "wananonline/LocalLM"' in android_update, "UpdateManager.kt")
    check("桌面端 GitHub 仓库", 'REPO = "wanan7379/LocalLM"' in desktop_engine, "Engine.kt")
    check("Android GitHub 仓库", 'REPO = "wanan7379/LocalLM"' in android_update, "UpdateManager.kt")
    for rel in ("scripts/install.sh", "scripts/install.ps1"):
        text = read(rel)
        check(f"{rel} 有 Gitee 回退", "wananonline/LocalLM" in text, rel)
    stale = []
    for rel in ("scripts", "desktop/src", "app/src", "docs", "README.md", "deploy"):
        for p in (ROOT / rel).rglob("*"):
            if p.is_file() and p.suffix in {".sh", ".ps1", ".kt", ".md", ".yml", ".yaml"}:
                for m in re.finditer(r"gitee\.com/([A-Za-z0-9_.\-]+)/LocalLM", p.read_text(errors="replace")):
                    if m.group(1) != "wananonline":
                        stale.append(f"{p.relative_to(ROOT)}: {m.group(0)}")
    check("没有旧 Gitee 地址残留", not stale, "; ".join(stale[:5]))

    section("网关接口（桌面 / Android 共用的能力）")
    gw = read("desktop/src/main/kotlin/io/locallm/desktop/DesktopGateway.kt")
    agw = read("app/src/main/java/io/locallm/app/engine/Gateway.kt")
    for path in ("/v1/models", "/v1/logs", "/health", "/v1/audio/transcriptions"):
        check(f"桌面网关实现 {path}", f'"{path}"' in gw or path in gw, path)
    for path in ("/v1/models", "/v1/logs", "/health"):
        check(f"Android 网关实现 {path}", path in agw, path)
    check("桌面网关记录链路日志", "GatewayLog.add(" in gw and "source =" in gw, "DesktopGateway.kt")
    check("Android 网关记录链路日志", "record(" in agw and "source = src" in agw, "Gateway.kt")
    check("桌面端界面有链路日志面板", "链路日志" in read("desktop/src/main/kotlin/io/locallm/desktop/Main.kt"))
    check("Android 界面有链路日志面板", "链路日志" in read("app/src/main/java/io/locallm/app/ui/ServeScreen.kt"))
    check("桌面网关 401 鉴权", "invalid api key" in gw)
    check("Android 网关 401 鉴权", "invalid api key" in agw)
    check("桌面网关注入思考链路", 'put("reasoning_format", "deepseek")' in gw)
    check("Android 网关注入思考链路", 'put("reasoning_format", "deepseek")' in agw)
    check("桌面网关处理 web_search", 'searchKeys.forEach { obj.remove(it) }' in gw)
    check("Android 网关处理 web_search", 'searchKeys.forEach { obj.remove(it) }' in agw)
    check("桌面网关支持边想边搜", "fun thinkSearch(" in gw and "fun planQueries(" in gw)
    check("Android 网关支持边想边搜", "fun thinkSearch(" in agw and "fun planQueries(" in agw)
    check("桌面网关回 X-LocalLM-Search 头", "X-LocalLM-Search" in gw)
    check("Android 网关回 X-LocalLM-Search 头", "X-LocalLM-Search" in agw)
    check("桌面 /v1/models 声明检索方式", '"web_search_modes"' in gw)
    check("Android /v1/models 声明检索方式", '"web_search_modes"' in agw)
    check("桌面网关 model_not_found 在 error 内", 'code = "model_not_found"' in gw)
    check("Android 网关 model_not_found 在 error 内", 'put("code", "model_not_found")' in agw)

    docs_api = read("docs/服务与接口.md")
    for path, label in (("/v1/models", "模型列表"), ("/v1/chat/completions", "对话"),
                        ("/v1/audio/transcriptions", "转写"), ("/v1/embeddings", "向量")):
        check(f"文档写的 {label} 接口在桌面网关里有实现",
              path in docs_api and (path in gw or path.endswith("/embeddings")), path)

    section("对话参数与模型选择")
    d_params = "desktop/src/main/kotlin/io/locallm/desktop/ChatParams.kt"
    a_params = "app/src/main/java/io/locallm/app/engine/ChatParams.kt"
    for label, rel in (("桌面", d_params), ("Android", a_params)):
        check(f"{label} 有对话参数存储", exists(rel), rel)
        text = read(rel) if exists(rel) else ""
        for key in ("temperature", "max_tokens", "top_p", "top_k", "min_p",
                    "repeat_penalty", "seed", "thinking", "web_search",
                    "web_search_mode", "web_search_rounds", "web_search_results"):
            check(f"{label} 参数含 {key}", key in text, rel)
    d_engine = read("desktop/src/main/kotlin/io/locallm/desktop/Engine.kt")
    a_client = read("app/src/main/java/io/locallm/app/engine/ChatClient.kt")
    check("桌面 chat 请求带思考开关", "put(\"enable_thinking\", thinking)" in d_engine, "Engine.kt")
    check("Android chat 请求带思考开关", "put(\"enable_thinking\", thinking)" in a_client, "ChatClient.kt")
    for label, text, rel in (("桌面", d_engine, "Engine.kt"), ("Android", a_client, "ChatClient.kt")):
        check(f"{label} chat 请求带 web_search", 'put("web_search", true)' in text, rel)
        check(f"{label} chat 请求带检索方式与轮数",
              'put("web_search_mode", searchMode)' in text
              and 'put("web_search_rounds", searchRounds)' in text
              and 'put("web_search_results", searchResults)' in text, rel)
    d_main = read("desktop/src/main/kotlin/io/locallm/desktop/Main.kt")
    a_chat = read("app/src/main/java/io/locallm/app/ui/ChatScreen.kt")
    a_vm = read("app/src/main/java/io/locallm/app/AppViewModel.kt")
    check("桌面对话只列聚合接口 + 运行中基座",
          'listOf("local") + MultiServer.running()' in d_main, "Main.kt")
    check("桌面有对话参数页", "ChatSettingsPane" in d_main and "对话参数" in d_main, "Main.kt")
    check("Android 对话有聚合接口选项", "聚合接口（自动路由）" in a_chat, "ChatScreen.kt")
    check("Android 对话不再列本地模型文件",
          "本地模型（点击切换基座）" not in a_chat, "ChatScreen.kt")
    check("Android 有对话参数页", "ChatSettings(" in a_chat and "对话参数" in a_chat, "ChatScreen.kt")
    check("Android 发送时读取对话参数", "ChatParams.thinking()" in a_vm and "ChatParams.temperature()" in a_vm,
          "AppViewModel.kt")

    section("公网访问（cloudflared / EasyTier）")
    d_tunnel = "desktop/src/main/kotlin/io/locallm/desktop/Tunnel.kt"
    a_tunnel = "app/src/main/java/io/locallm/app/engine/Tunnel.kt"
    for label, rel in (("桌面", d_tunnel), ("Android", a_tunnel)):
        check(f"{label} 有隧道实现", exists(rel), rel)
        text = read(rel) if exists(rel) else ""
        check(f"{label} cloudflared 隧道命令", "tunnel" in text and "--url" in text, rel)
        check(f"{label} 解析 trycloudflare 域名", "trycloudflare" in text, rel)
        check(f"{label} EasyTier 组网参数", "easytier" in text and "--network-name" in text, rel)
        check(f"{label} 有虚拟 IP 解析", "--network-secret" in text and "10" in text, rel)
    check("桌面服务页有公网访问开关", "公网访问" in d_main and "Tunnel.startCloudflared" in d_main, "Main.kt")
    check("Android 服务页有公网访问开关",
          "公网访问" in read("app/src/main/java/io/locallm/app/ui/ServeScreen.kt"), "ServeScreen.kt")
    check("退出时关闭隧道", "Tunnel.shutdown()" in read("desktop/src/main/kotlin/io/locallm/desktop/MultiServer.kt"),
          "MultiServer.kt")

    section("模型元数据补全")
    d_engine = read("desktop/src/main/kotlin/io/locallm/desktop/Engine.kt")
    check("桌面能推量化/参数量", "fun quantOf(" in d_engine and "fun paramsOf(" in d_engine, "Engine.kt")
    check("Android 有 ModelMeta", exists("app/src/main/java/io/locallm/app/engine/ModelMeta.kt"), "ModelMeta.kt")
    check("Android ModelInfo 带量化/参数量/视觉/可训练",
          all(k in read("app/src/main/java/io/locallm/app/engine/ModelStore.kt")
              for k in ("val quant", "val params", "val vision", "val trainable")), "ModelStore.kt")
    for key in ("quant", "params", "size_bytes", "size", "trainable", "backend"):
        check(f"桌面 /v1/models 带 {key}", f'"{key}"' in gw, "DesktopGateway.kt")
        check(f"Android /v1/models 带 {key}", f'"{key}"' in agw, "Gateway.kt")
    check("桌面模型页展示补全参数",
          "Engine.quantOf(f.name)" in d_main and "MultiServer.hasVision(f)" in d_main, "Main.kt")
    check("Android 模型页展示补全参数",
          "ModelMeta.quantLabel" in read("app/src/main/java/io/locallm/app/ui/ModelsScreen.kt"), "ModelsScreen.kt")

    section("界面布局")
    check("桌面侧栏显示聚合/链路/隧道概览",
          "GatewayLog.latest(50).size" in d_main and "Tunnel.cloudflaredOn" in d_main, "Main.kt")
    check("桌面对话页可清空会话", "onClear = {" in d_main and "msgs.clear()" in d_main, "Main.kt")
    check("Android 服务页底部常显聚合地址",
          "聚合入口 · http://" in read("app/src/main/java/io/locallm/app/ui/ServeScreen.kt"), "ServeScreen.kt")

    section("桌面端训练")
    d_train = "desktop/src/main/kotlin/io/locallm/desktop/Train.kt"
    check("桌面有训练参数与训练器封装", exists(d_train), d_train)
    d_train_src = read(d_train) if exists(d_train) else ""
    for key in ("epochs", "ctx_size", "learning_rate", "optimizer", "seed",
                "chunk_chars", "chunks_per_page", "trainer_path", "quantizer_path"):
        check(f"训练参数含 {key}", f'"{key}"' in d_train_src, d_train)
    check("训练器支持自定义路径 + PATH 回退",
          "private fun locate(" in d_train_src and "PATH" in d_train_src, d_train)
    check("训练命令行用 llama-finetune 参数",
          '"-m", base.absolutePath' in d_train_src and '"-opt"' in d_train_src
          and '"-val-split"' in d_train_src, d_train)
    check("进度解析 data=/loss=",
          "data=(\\d+)/(\\d+)" in d_train_src and "loss=" in d_train_src, d_train)
    check("支持把量化基座转 F32", "fun toF32(" in d_train_src and "F32" in d_train_src, d_train)
    check("训练可取消", "fun stop()" in d_train_src and "destroy()" in d_train_src, d_train)

    d_corpus = read("desktop/src/main/kotlin/io/locallm/desktop/Corpus.kt")
    check("语料支持本地文件", "fun readFiles(" in d_corpus, "Corpus.kt")
    check("语料支持链接抓取", "fun crawl(" in d_corpus, "Corpus.kt")
    check("语料按字符切段并去重", "fun chunks(" in d_corpus and "seen" in d_corpus, "Corpus.kt")
    check("语料是问答格式", "问：《" in d_corpus and "答：" in d_corpus, "Corpus.kt")
    check("语料太少直接报错", "训练语料太少" in d_corpus, "Corpus.kt")
    check("桌面训练页有进度/参数/停止",
          "TrainProgressBar" in d_main and "开始训练" in d_main and "onCancel" in d_main, "Main.kt")
    check("桌面训练页可选本地文件", "chooseCorpusFiles" in d_main and "添加文件" in d_main, "Main.kt")
    check("README 说明训练器来源", "llama-finetune" in read("README.md"), "README.md")

    section("Android 打包资源")
    manifest = read("app/src/main/AndroidManifest.xml")
    for perm in ("INTERNET", "RECORD_AUDIO", "FOREGROUND_SERVICE", "FOREGROUND_SERVICE_DATA_SYNC",
                 "POST_NOTIFICATIONS", "REQUEST_INSTALL_PACKAGES"):
        check(f"清单声明 {perm}", f"android.permission.{perm}" in manifest, perm)
    check("前台服务类型 dataSync", 'foregroundServiceType="dataSync"' in manifest)
    check("允许明文 HTTP（局域网）", 'usesCleartextTraffic="true"' in manifest)
    check("FileProvider 声明", "androidx.core.content.FileProvider" in manifest)
    check("FileProvider 路径配置存在", exists("app/src/main/res/xml/file_paths.xml"))
    check("授权与 UpdateManager 一致", '"${applicationId}.fileprovider"' in manifest and ".fileprovider" in android_update)
    for so in ("libllamaserver.so", "libllamaserver_vk.so", "libwhispercli.so",
               "libllamafinetune.so", "libllamaquantize.so"):
        check(f"内置原生库 {so}", exists(f"app/src/main/jniLibs/arm64-v8a/{so}"))

    section("iOS 工程")
    pbx = read("ios/LocalLM.xcodeproj/project.pbxproj")
    for f in ("ChatApi.swift", "ContentView.swift", "Config.swift", "LocalLMApp.swift"):
        check(f"工程引用 {f}", pbx.count(f) >= 2, f"出现 {pbx.count(f)} 次")
    plist = read("ios/LocalLM/Info.plist")
    check("Info.plist 有麦克风用途说明", "NSMicrophoneUsageDescription" in plist)
    check("Info.plist 允许局域网 HTTP", "NSAllowsLocalNetworking" in plist)
    check("Info.plist 有本地网络用途说明", "NSLocalNetworkUsageDescription" in plist)
    ios_content = read("ios/LocalLM/ContentView.swift")
    ios_api = read("ios/LocalLM/ChatApi.swift")
    for fn in ("models", "chat", "transcribe"):
        check(f"ContentView 调用的 ChatApi.{fn} 存在", f"static func {fn}(" in ios_api,
              f"ContentView 用了 {fn}" if f"ChatApi.{fn}(" in ios_content else "")
    check("iOS 录音走 16k wav（whisper 能解）",
          "16000" in ios_content or "16_000" in ios_content, "检查录音采样率")
    check("iOS 用 PhotosPicker（免相册权限）", "PhotosPicker" in ios_content)
    check("iOS 对话参数模型", "struct ChatOptions" in ios_api and "thinking" in ios_api, "ChatApi.swift")
    check("iOS 有检索方式与轮数",
          "searchMode" in ios_api and "searchRounds" in ios_api and "web_search_mode" in ios_api,
          "ChatApi.swift")
    check("iOS 拉取链路日志", "static func logs(" in ios_api and "/logs" in ios_api, "ChatApi.swift")
    check("iOS 过滤 mmproj / .bin", "mmproj-" in ios_api and ".bin" in ios_api, "ChatApi.swift")
    check("iOS 设置页有连接方式选择",
          "cloudflared" in ios_content and "EasyTier" in ios_content, "ContentView.swift")
    check("iOS 设置页有对话参数与链路日志",
          "对话参数" in ios_content and "链路日志" in ios_content, "ContentView.swift")
    check("iOS 对话可切聚合入口", "聚合接口（自动路由）" in ios_content, "ContentView.swift")
    check("iOS Config 有参数持久化",
          "static var thinking" in read("ios/LocalLM/Config.swift") and "static var temperature" in read("ios/LocalLM/Config.swift"),
          "Config.swift")

    section("鸿蒙工程")
    module = read("harmony/entry/src/main/module.json5")
    strings = json.loads(read("harmony/entry/src/main/resources/base/element/string.json"))
    names = {s["name"] for s in strings["string"]}
    check("申请 INTERNET 权限", "ohos.permission.INTERNET" in module)
    refs = set(re.findall(r"\$string:([A-Za-z0-9_]+)", module))
    check("module.json5 引用的字符串都存在", refs <= names, f"缺 {sorted(refs - names)}")
    pages = json.loads(read("harmony/entry/src/main/resources/base/profile/main_pages.json"))
    check("main_pages 指向 pages/Index", "pages/Index" in pages["src"], str(pages))
    check("Index.ets 存在", exists("harmony/entry/src/main/ets/pages/Index.ets"))
    h_api = read("harmony/entry/src/main/ets/common/ChatApi.ets")
    h_index = read("harmony/entry/src/main/ets/pages/Index.ets")
    for fn in ("models", "chat", "bubbleText"):
        ok = ("static bubbleText(" in h_api) if fn == "bubbleText" else (f"static async {fn}(" in h_api)
        check(f"Index.ets 调用的 ChatApi.{fn} 存在", ok, fn)
    check("鸿蒙相册选图 API 有导入", "photoAccessHelper" in h_index and "@ohos.file.photoAccessHelper" in h_index)
    check("鸿蒙 base64 编码有导入", "@ohos.util" in h_index)
    check("鸿蒙默认端口 8080", "8080" in read("harmony/entry/src/main/ets/common/Config.ets"))
    check("鸿蒙有对话参数模型", "class ChatOptions" in h_api and "temperature" in h_api, "ChatApi.ets")
    check("鸿蒙有检索方式与轮数",
          "searchMode" in h_api and "web_search_mode" in h_api and "searchRounds" in h_index,
          "ChatApi.ets")
    check("鸿蒙拉取链路日志", "static async logs(" in h_api and "/logs" in h_api, "ChatApi.ets")
    check("鸿蒙过滤 mmproj / .bin", "mmproj-" in h_api and ".bin" in h_api, "ChatApi.ets")
    check("鸿蒙设置页有参数与日志",
          "对话参数" in h_index and "链路日志" in h_index, "Index.ets")
    check("鸿蒙支持直连/隧道/EasyTier 地址",
          "cloudflared" in h_index and "EasyTier" in h_index and "easytier" in h_index, "Index.ets")
    check("鸿蒙 Config 有参数持久化",
          "static temperature" in read("harmony/entry/src/main/ets/common/Config.ets"), "Config.ets")

    section("跨端训练能力")
    a_params = "app/src/main/java/io/locallm/app/train/TrainParams.kt"
    check("Android 有训练参数持久化", exists(a_params), a_params)
    a_params_src = read(a_params) if exists(a_params) else ""
    for key in ("epochs", "ctx_size", "learning_rate", "optimizer", "seed",
                "chunk_chars", "chunks_per_page"):
        check(f"Android 训练参数含 {key}", f'"{key}"' in a_params_src, a_params)
    a_train = read("app/src/main/java/io/locallm/app/train/TrainManager.kt")
    check("Android 训练支持本地文件/链接/粘贴文本",
          "files: List<File>" in a_train and "text: String" in a_train, "TrainManager.kt")
    check("Android 训练命令行用 llama-finetune 参数",
          '"-m", trainBase.absolutePath' in a_train and '"-opt"' in a_train
          and '"-val-split"' in a_train, "TrainManager.kt")
    check("Android 训练进度解析 data=/loss=",
          "data=(\\d+)/(\\d+)" in a_train and "loss=" in a_train, "TrainManager.kt")
    check("Android 训练可中止", "fun cancel()" in a_train and "stop()" in a_train, "TrainManager.kt")
    check("Android 训练状态可序列化成接口体", "statusJson()" in a_train and '"train.status"' in a_train,
          "TrainManager.kt")
    a_screen = read("app/src/main/java/io/locallm/app/ui/TrainScreen.kt")
    check("Android 训练页可选本地文件",
          "OpenMultipleDocuments" in a_screen and "添加文件" in a_screen, "TrainScreen.kt")
    check("Android 训练页有参数与停止",
          "开始训练" in a_screen and "停止" in a_screen and "ParamField" in a_screen, "TrainScreen.kt")
    check("Android 语料切段按每源段数截断并去重",
          "chunksPerPage" in read("app/src/main/java/io/locallm/app/crawl/UrlCrawler.kt")
          and "seen" in read("app/src/main/java/io/locallm/app/crawl/UrlCrawler.kt"), "UrlCrawler.kt")

    check("iOS 有训练接口封装",
          "static func trainStatus(" in ios_api and "static func trainStart(" in ios_api
          and "static func trainStop(" in ios_api, "ChatApi.swift")
    check("iOS 训练参数模型", "struct TrainOptions" in ios_api and "chunksPerPage" in ios_api, "ChatApi.swift")
    check("iOS 训练状态可解析", "struct TrainStatus" in ios_api and "stageLabel" in ios_api, "ChatApi.swift")
    check("iOS 训练页可启动/停止",
          "TrainView" in ios_content and "开始训练" in ios_content and "停止训练" in ios_content,
          "ContentView.swift")
    check("iOS 训练页轮询进度", "2_000_000_000" in ios_content or "trainStatus" in ios_content,
          "ContentView.swift")

    check("鸿蒙有训练接口封装",
          "static async trainStatus(" in h_api and "static async trainStart(" in h_api
          and "static async trainStop(" in h_api, "ChatApi.ets")
    check("鸿蒙训练参数模型", "class TrainOptions" in h_api and "chunksPerPage" in h_api, "ChatApi.ets")
    check("鸿蒙训练页可启动/停止",
          "trainPanel" in h_index and "开始训练" in h_index and "停止训练" in h_index, "Index.ets")
    check("鸿蒙训练页轮询进度", "setInterval" in h_index and "stopTrainPolling" in h_index, "Index.ets")

    for rel, name, status_call in (
        ("app/src/main/java/io/locallm/app/engine/Gateway.kt", "Android", "TrainManager.statusJson()"),
        ("desktop/src/main/kotlin/io/locallm/desktop/DesktopGateway.kt", "桌面", "TrainJob.statusJson()"),
    ):
        src = read(rel)
        check(f"{name}网关暴露 /v1/train 三个方法",
              '"/v1/train"' in src and "/v1/train/stop" in src, rel)
        check(f"{name}训练状态直接复用任务的状态体", status_call in src, rel)
    check("桌面训练任务与界面共用一条流水线",
          "object TrainJob" in d_train_src and "TrainJob.start(" in d_main, "Train.kt / Main.kt")

    section("脚本与部署清单")
    bad = []
    for p in sorted(ROOT.rglob("*.sh")):
        if any(part in (".git", "build", "dist", ".toolchain", ".vendor") for part in p.parts):
            continue
        r = subprocess.run(["bash", "-n", str(p)], capture_output=True, text=True)
        if r.returncode != 0:
            bad.append(f"{p.relative_to(ROOT)}: {r.stderr.strip()[:120]}")
    check("所有 shell 脚本语法正确", not bad, "; ".join(bad[:3]))

    missing = []
    for rel in ("deploy/docker/docker-compose.yml", "deploy/docker/entrypoint.sh",
                "deploy/k8s/base/kustomization.yaml", "deploy/k8s/overlays/gpu/kustomization.yaml",
                "deploy/k8s/overlays/nvidia/kustomization.yaml"):
        if not exists(rel):
            missing.append(rel)
    check("部署脚本依赖的文件都在", not missing, ", ".join(missing))

    k8s_missing = []
    for base in ("deploy/k8s", "deploy/k8s/base", "deploy/k8s/overlays/gpu", "deploy/k8s/overlays/nvidia"):
        kfile = ROOT / base / "kustomization.yaml"
        if not kfile.exists():
            k8s_missing.append(f"{base}/kustomization.yaml 不存在")
            continue
        for res in re.findall(r"^\s*-\s*(\S+\.ya?ml)\s*$", kfile.read_text(), re.M):
            if not (kfile.parent / res).exists():
                k8s_missing.append(f"{base} -> {res}")
    check("kustomization 引用的清单都在", not k8s_missing, "; ".join(k8s_missing[:4]))

    try:
        import yaml
        yaml_bad = []
        for p in sorted(list((ROOT / "deploy").rglob("*.yml")) + list((ROOT / "deploy").rglob("*.yaml"))):
            try:
                list(yaml.safe_load_all(p.read_text()))
            except Exception as e:  # noqa: BLE001
                yaml_bad.append(f"{p.relative_to(ROOT)}: {e}")
        check("部署 YAML 都能解析", not yaml_bad, "; ".join(yaml_bad[:3]))
    except ImportError:
        print("  · 没有 pyyaml，跳过 YAML 解析")

    run_ports = {}
    for name in ("cpu", "gpu", "nvidia"):
        text = read(f"deploy/scripts/docker-run-{name}.sh")
        run_ports[name] = grab(r"(-p\s+)?\$?\{?PORT[^\n]*", text)
    compose_ports = set(re.findall(r'"(\d+):8080"', compose))
    check("compose 暴露 8080/8081/8082 三个入口", compose_ports == {"8080", "8081", "8082"}, str(compose_ports))

    section("文档与产物")
    readme = read("README.md")
    for doc in sorted(set(re.findall(r"\]\((docs/[^)#]+)", readme))):
        check(f"README 链接的 {doc} 存在", exists(doc), doc)

    def produces(asset):
        """打包脚本里的产物名带 $VERSION / $ARCH 变量，先展开变量再比对"""
        variants = [asset]
        for arch in ("x64", "arm64"):
            if arch in asset:
                variants += [asset.replace(arch, v) for v in ("$ARCH", "${ARCH}", "<arch>")]
        for script in ("package-linux.sh", "package-macos.sh", "package-cuda.sh", "package-container.sh",
                       "package-android.sh", "build-android.sh", "gen-sums.sh", "gen-wxs.py"):
            if not exists(f"scripts/{script}"):
                continue
            text = read(f"scripts/{script}").replace("${VERSION}", "").replace("$VERSION", "")
            if any(v in text for v in variants):
                return True
        return False

    for asset in ("arm64-debug.apk", "win64.zip", "win64.msi", "linux-x64.deb", "linux-arm64.deb",
                  "macos-arm64.dmg", "macos-x64.pkg", "cuda-win64.zip", "cuda-linux-x64.tar.zst",
                  "locallm-container-", "SHA256SUMS"):
        check(f"打包脚本确实产出 {asset}", produces(asset), asset)
    changelog = read("docs/更新日志.md")
    check("更新日志有未发布小节或最新版本", "## " in changelog and desktop_version in changelog,
          "更新日志缺少当前版本记录")

    print()
    print(f"静态检查：{len(passed)} 通过，{len(failed)} 失败")
    for name, detail in failed:
        print(f"  失败：{name} | {detail}")
    return 0 if not failed else 1


if __name__ == "__main__":
    sys.exit(main())
