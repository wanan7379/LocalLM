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

private struct ChatResponse: Decodable {
    struct Choice: Decodable {
        struct Message: Decodable {
            let content: String?
            let reasoning_content: String?
        }
        let message: Message?
    }
    struct ApiError: Decodable { let message: String? }
    let choices: [Choice]?
    let error: ApiError?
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
        guard let url = URL(string: baseUrl + "/chat/completions") else { throw URLError(.badURL) }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.timeoutInterval = 300
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        if !key.isEmpty { req.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization") }

        let payload: [String: Any] = [
            "model": model,
            "messages": messages.map { encode($0) },
            "stream": false,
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
        let (data, resp) = try await URLSession.shared.data(for: req)
        guard let http = resp as? HTTPURLResponse, http.statusCode == 200 else {
            let text = String(data: data, encoding: .utf8) ?? ""
            throw NSError(domain: "LocalLM", code: (resp as? HTTPURLResponse)?.statusCode ?? -1,
                          userInfo: [NSLocalizedDescriptionKey: text])
        }
        let decoded = try JSONDecoder().decode(ChatResponse.self, from: data)
        if let err = decoded.error?.message { throw NSError(domain: "LocalLM", code: -2,
            userInfo: [NSLocalizedDescriptionKey: err]) }
        let msg = decoded.choices?.first?.message
        return ChatReply(content: msg?.content ?? "", reasoning: msg?.reasoning_content ?? "")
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
