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
    check("解析 /models", models == ["alpha", "beta"], "\(models)")
} catch {
    check("解析 /models", false, "\(error)")
}

print("== 对话请求形状")
do {
    let turns = [
        ChatMessage(role: .system, content: "你是本地助手"),
        ChatMessage(role: .user, content: "你好"),
    ]
    let reply = try await ChatApi.chat(baseUrl: base, key: key, model: "alpha", messages: turns, webSearch: true)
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

print("== 语音转写")
do {
    let audio = Data("RIFFxxxxWAVEfmt ".utf8)
    let text = try await ChatApi.transcribe(baseUrl: base, key: key, audio: audio, language: "zh")
    check("转写返回文本", text == "这是转写文本", text)
} catch {
    check("转写返回文本", false, "\(error)")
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
