import Foundation

struct ChatMessage: Identifiable {
    enum Role: String {
        case user, assistant, system, reasoning
    }

    var id = UUID()
    var role: Role
    var content: String
    /// 随消息一起发出去的图片（JPEG/PNG 原始字节），按 OpenAI 多模态格式转成 data URL
    var image: Data? = nil
}

private struct ModelList: Decodable {
    struct Item: Decodable { let id: String }
    let data: [Item]
}

private struct TranscribeResponse: Decodable {
    let text: String?
}

struct ChatReply {
    let content: String
    let reasoning: String
}

/// 聚合接口模型的采样/思考参数（设置页可调，跟桌面端 ChatParams 对齐）
struct ChatOptions {
    var temperature: Double = 0.7
    var maxTokens: Int = 768
    var topP: Double = 0.95
    var topK: Int = 40
    var minP: Double = 0.05
    var repeatPenalty: Double = 1.1
    /// -1 = 每次随机
    var seed: Int = -1
    var thinking: Bool = true
    /// 思考时联网补充：由服务端网关先搜资料再注入上下文
    var webSearch: Bool = false
    /// 检索方式：pre=先搜一次，think=边想边搜（多轮）
    var searchMode: String = "pre"
    /// think 模式最多几轮检索
    var searchRounds: Int = 2
    /// 每次检索取几条结果
    var searchResults: Int = 3
}

/// 网关链路日志的一行：谁、什么时候、用什么模型、状态码与耗时
struct GatewayLogRow: Decodable, Identifiable {
    let time: Int
    let source: String
    let method: String
    let path: String
    let model: String
    let status: Int
    let ms: Int

    var id: String { "\(time)-\(method)-\(path)-\(ms)" }

    /// 界面一行的展示文本
    var line: String {
        let ok = (200...299).contains(status)
        let m = model.isEmpty ? "" : " · \(model)"
        return "\(ok ? "✓" : "✗") \(method) \(path)\(m) · \(status) · \(ms)ms · \(source)"
    }
}

private struct LogList: Decodable {
    let data: [GatewayLogRow]
}

/// 最小 OpenAI 兼容客户端：/v1/models、/v1/chat/completions、/v1/audio/transcriptions
struct ChatApi {
    static func models(baseUrl: String, key: String) async throws -> [String] {
        guard let url = URL(string: baseUrl + "/models") else { throw URLError(.badURL) }
        var req = URLRequest(url: url)
        req.timeoutInterval = 15
        if !key.isEmpty { req.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization") }
        let (data, resp) = try await URLSession.shared.data(for: req)
        guard let http = resp as? HTTPURLResponse, http.statusCode == 200 else {
            throw URLError(.badServerResponse)
        }
        // 只留可以对话的基座：mmproj 视觉投影与 whisper 的 .bin 不能当对话模型
        return try JSONDecoder().decode(ModelList.self, from: data).data.map(\.id)
            .filter { !$0.lowercased().hasPrefix("mmproj-") && !$0.lowercased().hasSuffix(".bin") }
    }

    /// 聚合接口链路日志：GET /v1/logs（需要 API Key）
    static func logs(baseUrl: String, key: String, limit: Int = 30) async throws -> [GatewayLogRow] {
        guard var comp = URLComponents(string: baseUrl + "/logs") else { throw URLError(.badURL) }
        comp.queryItems = [URLQueryItem(name: "limit", value: "\(limit)")]
        guard let url = comp.url else { throw URLError(.badURL) }
        var req = URLRequest(url: url)
        req.timeoutInterval = 15
        if !key.isEmpty { req.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization") }
        let (data, resp) = try await URLSession.shared.data(for: req)
        guard let http = resp as? HTTPURLResponse, http.statusCode == 200 else {
            let text = String(data: data, encoding: .utf8) ?? ""
            throw NSError(domain: "LocalLM", code: (resp as? HTTPURLResponse)?.statusCode ?? -1,
                          userInfo: [NSLocalizedDescriptionKey: text])
        }
        return try JSONDecoder().decode(LogList.self, from: data).data
    }

    static func chat(baseUrl: String, key: String, model: String, messages: [ChatMessage],
                     options: ChatOptions = ChatOptions()) async throws -> ChatReply {
        let req = try request(baseUrl: baseUrl, key: key, model: model, messages: messages,
                              options: options, stream: false)
        let (data, resp) = try await URLSession.shared.data(for: req)
        let http = resp as? HTTPURLResponse
        guard http?.statusCode == 200 else {
            let text = String(data: data, encoding: .utf8) ?? ""
            throw NSError(domain: "LocalLM", code: http?.statusCode ?? -1,
                          userInfo: [NSLocalizedDescriptionKey: text])
        }
        return try parseReply(data)
    }

    /// 流式对话：SSE 增量回调，首包 role 分片会被自动跳过；
    /// 服务端没按 stream 回（直接给完整 JSON）时也能拿到结果
    static func chatStream(baseUrl: String, key: String, model: String, messages: [ChatMessage],
                           options: ChatOptions = ChatOptions(),
                           onReasoning: @escaping (String) -> Void,
                           onDelta: @escaping (String) -> Void) async throws -> ChatReply {
        let req = try request(baseUrl: baseUrl, key: key, model: model, messages: messages,
                              options: options, stream: true)
        var content = ""
        var reasoning = ""
        #if canImport(FoundationNetworking)
        // Linux 上的 Foundation 没有 bytes(for:)：先整段读完，再用同一套规则解析 SSE
        let (data, resp) = try await URLSession.shared.data(for: req)
        let http = resp as? HTTPURLResponse
        let ctype = http?.value(forHTTPHeaderField: "Content-Type") ?? ""
        if http?.statusCode != 200 || !ctype.contains("text/event-stream") {
            guard http?.statusCode == 200 else {
                throw NSError(domain: "LocalLM", code: http?.statusCode ?? -1,
                              userInfo: [NSLocalizedDescriptionKey: String(data: data, encoding: .utf8) ?? ""])
            }
            let reply = try parseReply(data)
            if !reply.reasoning.isEmpty { onReasoning(reply.reasoning) }
            if !reply.content.isEmpty { onDelta(reply.content) }
            return reply
        }
        for line in (String(data: data, encoding: .utf8) ?? "").components(separatedBy: "\n") {
            if absorb(line, content: &content, reasoning: &reasoning,
                      onReasoning: onReasoning, onDelta: onDelta) { break }
        }
        #else
        let (bytes, resp) = try await URLSession.shared.bytes(for: req)
        let http = resp as? HTTPURLResponse
        let ctype = http?.value(forHTTPHeaderField: "Content-Type") ?? ""
        if http?.statusCode != 200 || !ctype.contains("text/event-stream") {
            var data = Data()
            for try await b in bytes { data.append(b) }
            guard http?.statusCode == 200 else {
                throw NSError(domain: "LocalLM", code: http?.statusCode ?? -1,
                              userInfo: [NSLocalizedDescriptionKey: String(data: data, encoding: .utf8) ?? ""])
            }
            let reply = try parseReply(data)
            if !reply.reasoning.isEmpty { onReasoning(reply.reasoning) }
            if !reply.content.isEmpty { onDelta(reply.content) }
            return reply
        }
        for try await line in bytes.lines {
            if absorb(line, content: &content, reasoning: &reasoning,
                      onReasoning: onReasoning, onDelta: onDelta) { break }
        }
        #endif
        return ChatReply(content: content, reasoning: reasoning)
    }

    /// 解析一行 SSE 并累加；返回 true 表示这一轮结束（finish_reason / [DONE]）
    private static func absorb(_ line: String, content: inout String, reasoning: inout String,
                               onReasoning: (String) -> Void, onDelta: (String) -> Void) -> Bool {
        guard line.hasPrefix("data:") else { return false }
        let payload = String(line.dropFirst(5)).trimmingCharacters(in: .whitespaces)
        if payload.isEmpty { return false }
        if payload == "[DONE]" { return true }
        guard let data = payload.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let choice = (obj["choices"] as? [[String: Any]])?.first else { return false }
        // 首包只有 role，没有内容
        let delta = (choice["delta"] as? [String: Any]) ?? (choice["message"] as? [String: Any]) ?? [:]
        let r = text(delta["reasoning_content"])
        if !r.isEmpty {
            reasoning += r
            onReasoning(r)
        }
        let c = text(delta["content"])
        if !c.isEmpty {
            content += c
            onDelta(c)
        }
        if let finish = choice["finish_reason"], !(finish is NSNull) { return true }
        return false
    }

    /// 统一的请求体：两侧（流式 / 非流式）只差一个 stream 字段
    private static func request(baseUrl: String, key: String, model: String,
                                messages: [ChatMessage], options: ChatOptions,
                                stream: Bool) throws -> URLRequest {
        guard let url = URL(string: baseUrl + "/chat/completions") else { throw URLError(.badURL) }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.timeoutInterval = 300
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        if stream { req.setValue("text/event-stream", forHTTPHeaderField: "Accept") }
        if !key.isEmpty { req.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization") }
        let payload: [String: Any] = [
            "model": model,
            "messages": messages.map { encode($0) },
            "stream": stream,
            "temperature": options.temperature,
            "max_tokens": options.maxTokens,
            "top_p": options.topP,
            "top_k": options.topK,
            "min_p": options.minP,
            "repeat_penalty": options.repeatPenalty,
            "seed": options.seed,
            "chat_template_kwargs": ["enable_thinking": options.thinking],
            "reasoning_format": options.thinking ? "deepseek" : "none",
            "web_search": options.webSearch,
            "web_search_mode": options.searchMode,
            "web_search_rounds": options.searchRounds,
            "web_search_results": options.searchResults,
        ]
        req.httpBody = try JSONSerialization.data(withJSONObject: payload)
        return req
    }

    /// 解析非流式响应；content 是数组（多模态/多层数组）时拍平成文本
    private static func parseReply(_ data: Data) throws -> ChatReply {
        let obj = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] ?? [:]
        if let err = (obj["error"] as? [String: Any])?["message"] as? String {
            throw NSError(domain: "LocalLM", code: -2, userInfo: [NSLocalizedDescriptionKey: err])
        }
        let message = ((obj["choices"] as? [[String: Any]])?.first)?["message"] as? [String: Any]
        return ChatReply(content: text(message?["content"]), reasoning: text(message?["reasoning_content"]))
    }

    /// 把任意 content 值（字符串 / 多模态数组 / 多层数组）拍平成文本
    static func text(_ value: Any?) -> String {
        guard let value, !(value is NSNull) else { return "" }
        if let s = value as? String { return s }
        if let n = value as? NSNumber { return n.stringValue }
        if let arr = value as? [Any] { return arr.map { text($0) }.filter { !$0.isEmpty }.joined(separator: "\n") }
        if let obj = value as? [String: Any] {
            switch (obj["type"] as? String ?? "").lowercased() {
            case "text", "input_text", "output_text": return obj["text"] as? String ?? ""
            case "image_url", "image", "input_image": return "[图片]"
            case "input_audio", "audio": return "[音频]"
            case "file", "input_file": return "[文件]"
            default:
                if let t = obj["text"] { return text(t) }
                if let c = obj["content"] { return text(c) }
                return ""
            }
        }
        return ""
    }

    /// 语音转写：音频字节直接 POST 给网关的 /v1/audio/transcriptions（裸 body，wav/mp3/flac）
    static func transcribe(baseUrl: String, key: String, audio: Data, language: String = "auto") async throws -> String {
        guard var comp = URLComponents(string: baseUrl + "/audio/transcriptions") else { throw URLError(.badURL) }
        comp.queryItems = [
            URLQueryItem(name: "response_format", value: "json"),
            URLQueryItem(name: "language", value: language),
        ]
        guard let url = comp.url else { throw URLError(.badURL) }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.timeoutInterval = 300
        req.setValue("application/octet-stream", forHTTPHeaderField: "Content-Type")
        if !key.isEmpty { req.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization") }
        req.httpBody = audio
        let (data, resp) = try await URLSession.shared.data(for: req)
        guard let http = resp as? HTTPURLResponse, http.statusCode == 200 else {
            let text = String(data: data, encoding: .utf8) ?? ""
            throw NSError(domain: "LocalLM", code: (resp as? HTTPURLResponse)?.statusCode ?? -1,
                          userInfo: [NSLocalizedDescriptionKey: text])
        }
        return try JSONDecoder().decode(TranscribeResponse.self, from: data).text ?? ""
    }

    /// 有图片时用多模态 content 数组，没有就发纯文本
    private static func encode(_ m: ChatMessage) -> [String: Any] {
        guard m.role == .user, let image = m.image else {
            return ["role": m.role.rawValue, "content": m.content]
        }
        let url = "data:image/jpeg;base64," + image.base64EncodedString()
        let parts: [[String: Any]] = [
            ["type": "image_url", "image_url": ["url": url]],
            ["type": "text", "text": m.content.isEmpty ? "这张图里有什么？" : m.content],
        ]
        return ["role": m.role.rawValue, "content": parts]
    }
}

/// 训练参数：与桌面 TrainOptions / Android TrainOptions 同义，越界值由服务端再收一次
struct TrainOptions {
    var epochs: Int = 1
    var ctx: Int = 512
    var lr: String = "1e-4"
    var optimizer: String = "sgd"
    var seed: Int = 42
    /// 0 = 服务端按 CPU 核数
    var threads: Int = 0
    var chunkChars: Int = 600
    var chunksPerPage: Int = 20

    var summary: String {
        "\(epochs) 轮 · ctx \(ctx) · \(optimizer) · lr \(lr) · seed \(seed)"
    }

    var json: [String: Any] {
        [
            "epochs": epochs, "ctx": ctx, "lr": lr, "optimizer": optimizer, "seed": seed,
            "threads": threads, "chunk_chars": chunkChars, "chunks_per_page": chunksPerPage,
        ]
    }
}

/// `/v1/train` 的训练状态：字段与 Android / 桌面网关一致
struct TrainStatus: Decodable {
    var stage: String = "idle"
    var busy: Bool = false
    var progress: Int = 0
    var message: String = ""
    var pages: Int = 0
    var chars: Int = 0
    var loss: Double? = nil
    var output: String? = nil
    var error: String? = nil
    var log: String = ""

    /// 界面上的一句话状态
    var stageLabel: String {
        switch stage {
        case "prepare": return "准备中"
        case "dataset": return "整理语料"
        case "training": return "训练中"
        case "done": return "已完成"
        case "error": return "失败"
        case "cancelled": return "已停止"
        default: return "空闲"
        }
    }
}

/// 端上训练的控制面：iOS 不本地训练，直接驱动被连机器的 `/v1/train`
extension ChatApi {

    /// GET /v1/train：查训练状态（进度、loss、日志尾巴）
    static func trainStatus(baseUrl: String, key: String) async throws -> TrainStatus {
        try await train(baseUrl: baseUrl, key: key, path: "/train", method: "GET", body: nil)
    }

    /// POST /v1/train：在服务端启动一次训练；urls / files / text 至少一种语料
    static func trainStart(baseUrl: String, key: String, model: String, urls: [String],
                           files: [String] = [], text: String = "",
                           options: TrainOptions = TrainOptions()) async throws -> TrainStatus {
        var payload: [String: Any] = options.json
        payload["model"] = model
        payload["urls"] = urls
        if !files.isEmpty { payload["files"] = files }
        if !text.isEmpty { payload["text"] = text }
        return try await train(baseUrl: baseUrl, key: key, path: "/train", method: "POST", body: payload)
    }

    /// POST /v1/train/stop：中止训练，基座文件不受影响
    static func trainStop(baseUrl: String, key: String) async throws -> TrainStatus {
        try await train(baseUrl: baseUrl, key: key, path: "/train/stop", method: "POST", body: [:])
    }

    private static func train(baseUrl: String, key: String, path: String, method: String,
                              body: [String: Any]?) async throws -> TrainStatus {
        guard let url = URL(string: baseUrl + path) else { throw URLError(.badURL) }
        var req = URLRequest(url: url)
        req.httpMethod = method
        req.timeoutInterval = 30
        if !key.isEmpty { req.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization") }
        if let body {
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
            req.httpBody = try JSONSerialization.data(withJSONObject: body)
        }
        let (data, resp) = try await URLSession.shared.data(for: req)
        let http = resp as? HTTPURLResponse
        // 400 / 409 / 503 也带状态体，把里面的说明直接给界面
        if let decoded = try? JSONDecoder().decode(TrainStatus.self, from: data) {
            if let code = http?.statusCode, code >= 400 {
                let reason: String
                if let detail = decoded.error, !detail.isEmpty {
                    reason = detail
                } else if !decoded.message.isEmpty {
                    reason = decoded.message
                } else {
                    reason = "训练接口返回 \(code)"
                }
                throw NSError(domain: "LocalLM", code: code, userInfo: [
                    NSLocalizedDescriptionKey: reason,
                ])
            }
            return decoded
        }
        throw NSError(domain: "LocalLM", code: http?.statusCode ?? -1, userInfo: [
            NSLocalizedDescriptionKey: String(data: data, encoding: .utf8) ?? "训练接口不可用",
        ])
    }
}

