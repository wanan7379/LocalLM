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
        return try JSONDecoder().decode(ModelList.self, from: data).data.map(\.id)
    }

    static func chat(baseUrl: String, key: String, model: String, messages: [ChatMessage], webSearch: Bool = false) async throws -> ChatReply {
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
            "temperature": 0.7,
            "max_tokens": 768,
            "chat_template_kwargs": ["enable_thinking": true],
            "reasoning_format": "deepseek",
            "web_search": webSearch,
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
