import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking   // Linux 上 URLSession 在这个模块里；iOS 走 Foundation
#endif

/// iOS 客户端网络层（ChatApi）的功能测试：
/// 不是 mock 掉 ChatApi，而是让它真的发请求到一个假网关，
/// 再断言“到底把什么发了出去”（思考开关、多模态 data URL、转写裸 body 等）。

var passed = 0
var failures: [String] = []

func check(_ name: String, _ ok: Bool, _ detail: String = "") {
    if ok {
        passed += 1
        print("  \u{001B}[1;32m✔\u{001B}[0m \(name)")
    } else {
        failures.append(name + (detail.isEmpty ? "" : " | " + detail))
        print("  \u{001B}[1;31m✘\u{001B}[0m \(name)" + (detail.isEmpty ? "" : "\n      \(detail)"))
    }
}

func echo(_ reply: ChatReply) -> [String: Any] {
    guard let data = reply.content.data(using: .utf8),
          let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return [:] }
    return obj
}

let env = ProcessInfo.processInfo.environment
let base = env["BASE"] ?? "http://127.0.0.1:18099/v1"
let key = "test-key"

print("== 模型列表")
do {
    let models = try await ChatApi.models(baseUrl: base, key: key)
    check("解析 /models 并过滤 mmproj / .bin", models == ["alpha", "beta"], "\(models)")
} catch {
    check("解析 /models", false, "\(error)")
}

print("== 链路日志")
do {
    let rows = try await ChatApi.logs(baseUrl: base, key: key, limit: 5)
    check("解析 /v1/logs", rows.count == 2, "\(rows.count)")
    check("日志字段完整",
          rows.first?.source == "127.0.0.1" && rows.first?.model == "alpha"
          && rows.first?.status == 200 && rows.first?.ms == 42,
          "\(String(describing: rows.first))")
    check("日志行文本可展示", rows.first?.line.contains("200") == true, rows.first?.line ?? "nil")
    let failed = rows.last
    check("失败请求也能展示", failed?.status == 404 && failed?.line.hasPrefix("✗") == true,
          failed?.line ?? "nil")
} catch {
    check("链路日志", false, "\(error)")
}

print("== 对话请求形状")
do {
    let turns = [
        ChatMessage(role: .system, content: "你是本地助手"),
        ChatMessage(role: .user, content: "你好"),
    ]
    let reply = try await ChatApi.chat(baseUrl: base, key: key, model: "alpha", messages: turns,
                                       options: ChatOptions(webSearch: true))
    let e = echo(reply)
    check("拿到 reasoning_content", reply.reasoning == "想一想", reply.reasoning)
    check("model 透传", e["model"] as? String == "alpha", "\(e["model"] ?? "nil")")
    check("Authorization 带上", e["auth"] as? String == "Bearer \(key)", "\(e["auth"] ?? "nil")")
    check("思考开关默认打开",
          ((e["thinking"] as? [String: Any])?["enable_thinking"] as? Bool) == true, "\(e["thinking"] ?? "nil")")
    check("reasoning_format=deepseek", e["reasoning_format"] as? String == "deepseek", "\(e["reasoning_format"] ?? "nil")")
    check("web_search 开关透传", e["web_search"] as? Bool == true, "\(e["web_search"] ?? "nil")")
    check("stream=false（客户端侧非流式）", e["stream"] as? Bool == false, "\(e["stream"] ?? "nil")")
    let msgs = e["messages"] as? [[String: Any]] ?? []
    check("消息条数与角色正确",
          msgs.count == 2 && msgs.first?["role"] as? String == "system" && msgs.last?["role"] as? String == "user",
          "\(msgs.map { $0["role"] ?? "" })")
    check("system 内容原样发送", msgs.first?["content"] as? String == "你是本地助手", "\(msgs.first?["content"] ?? "")")
} catch {
    check("对话请求", false, "\(error)")
}

print("== 参数与思考开关")
do {
    let turns = [ChatMessage(role: .user, content: "你好")]
    var opts = ChatOptions()
    opts.thinking = false
    opts.temperature = 0.3
    opts.maxTokens = 256
    opts.topK = 20
    opts.seed = 7
    let off = echo(try await ChatApi.chat(baseUrl: base, key: key, model: "local", messages: turns, options: opts))
    check("关闭思考时 enable_thinking=false",
          ((off["thinking"] as? [String: Any])?["enable_thinking"] as? Bool) == false, "\(off["thinking"] ?? "nil")")
    check("关闭思考时 reasoning_format=none", off["reasoning_format"] as? String == "none",
          "\(off["reasoning_format"] ?? "nil")")
    check("参数透传 temperature", (off["temperature"] as? Double) == 0.3, "\(off["temperature"] ?? "nil")")
    check("参数透传 max_tokens", (off["max_tokens"] as? Int) == 256, "\(off["max_tokens"] ?? "nil")")
    check("参数透传 top_k", (off["top_k"] as? Int) == 20, "\(off["top_k"] ?? "nil")")
    check("参数透传 seed", (off["seed"] as? Int) == 7, "\(off["seed"] ?? "nil")")
    check("model=local 直接透传", off["model"] as? String == "local", "\(off["model"] ?? "nil")")
} catch {
    check("参数与思考开关", false, "\(error)")
}

print("== 图片消息（多模态）")
do {
    let jpeg = Data([0xFF, 0xD8, 0xFF, 0xE0, 0x01, 0x02, 0x03])
    var msg = ChatMessage(role: .user, content: "")
    msg.image = jpeg
    let reply = try await ChatApi.chat(baseUrl: base, key: key, model: "alpha", messages: [msg])
    let msgs = echo(reply)["messages"] as? [[String: Any]] ?? []
    let parts = msgs.first?["content"] as? [[String: Any]] ?? []
    check("有图片时 content 变成数组", parts.count == 2, "\(parts)")
    let img = (parts.first?["image_url"] as? [String: Any])?["url"] as? String ?? ""
    check("图片转成 data URL", parts.first?["type"] as? String == "image_url"
          && img.hasPrefix("data:image/jpeg;base64,"), img.prefix(60).description)
    check("base64 内容正确",
          img.hasPrefix("data:image/jpeg;base64,") &&
          Data(base64Encoded: String(img.split(separator: ",").last ?? "")) == jpeg, "base64 mismatch")
    check("空文字补默认提问", (parts.last?["text"] as? String)?.isEmpty == false,
          "\(parts.last?["text"] ?? "nil")")
} catch {
    check("图片消息", false, "\(error)")
}

print("== 流式（SSE）")
do {
    let turns = [ChatMessage(role: .user, content: "你好")]
    var pieces: [String] = []
    var thinks: [String] = []
    let reply = try await ChatApi.chatStream(
        baseUrl: base, key: key, model: "alpha", messages: turns,
        onReasoning: { thinks.append($0) },
        onDelta: { pieces.append($0) })
    check("流式拿到 reasoning_content", thinks.joined() == "想一想", thinks.joined())
    check("流式增量能拼成完整正文",
          !reply.content.isEmpty && pieces.joined() == reply.content, pieces.joined().prefix(80).description)
    check("首包 role 分片不当作正文",
          !reply.content.hasPrefix("assistant") && !reply.content.hasPrefix("{\"role\""),
          reply.content.prefix(40).description)
    check("流式内容可解析为回显", echo(reply)["model"] as? String == "alpha",
          "\(echo(reply)["model"] ?? "nil")")
} catch {
    check("流式对话", false, "\(error)")
}

print("== content 拍平（多模态 / 多层数组）")
do {
    check("纯文本原样", ChatApi.text("你好") == "你好", ChatApi.text("你好"))
    let parts: [Any] = [
        ["type": "text", "text": "一段文字"],
        ["type": "image_url", "image_url": ["url": "data:image/jpeg;base64,AAA"]],
    ]
    check("多模态数组拍平", ChatApi.text(parts) == "一段文字\n[图片]", ChatApi.text(parts))
    let nested: Any = [[["type": "text", "text": "嵌套"]]]
    check("多层数组递归拍平", ChatApi.text(nested) == "嵌套", ChatApi.text(nested))
    check("null 判空", ChatApi.text(nil).isEmpty && ChatApi.text(NSNull()).isEmpty, ChatApi.text(nil))
} catch {
    check("content 拍平", false, "\(error)")
}

print("== 语音转写")
do {
    let audio = Data("RIFFxxxxWAVEfmt ".utf8)
    let text = try await ChatApi.transcribe(baseUrl: base, key: key, audio: audio, language: "zh")
    check("转写返回文本", text == "这是转写文本", text)
} catch {
    check("转写返回文本", false, "\(error)")
}

print("== 端上训练（远程 /v1/train）")
do {
    let st = try await ChatApi.trainStatus(baseUrl: base, key: key)
    check("解析训练状态", st.stage == "training" && st.busy && st.progress == 42,
          "\(st.stage)/\(st.busy)/\(st.progress)")
    check("状态带语料规模与 loss", st.chars == 1234 && st.pages == 2 && st.loss != nil, "\(st.chars)")
    check("日志尾巴可展示", st.log.contains("loss="), st.log)
    check("阶段中文标签", st.stageLabel == "训练中", st.stageLabel)
    var opts = TrainOptions()
    opts.epochs = 2
    opts.optimizer = "adamw"
    opts.lr = "2e-4"
    let started = try await ChatApi.trainStart(
        baseUrl: base, key: key, model: "alpha", urls: ["https://example.com/doc"],
        text: String(repeating: "本地语料", count: 20), options: opts)
    check("启动训练返回运行中状态", started.busy, "\(started.stage)")
    let stopped = try await ChatApi.trainStop(baseUrl: base, key: key)
    check("停止训练回到空闲", !stopped.busy && stopped.stage == "cancelled", "\(stopped.stage)")
} catch {
    check("端上训练", false, "\(error)")
}

print("== 异常路径")
do {
    _ = try await ChatApi.chat(baseUrl: "http://127.0.0.1:1/v1", key: key, model: "a", messages: [])
    check("连不上时抛错", false, "居然没抛错")
} catch {
    check("连不上时抛错", true)
}

print("")
print("iOS 客户端：\(passed) 通过，\(failures.count) 失败")
for f in failures { print("  失败：\(f)") }
exit(failures.isEmpty ? 0 : 1)
