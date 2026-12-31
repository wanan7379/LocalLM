import Foundation

struct ChatMessage: Identifiable, Codable {
    enum Role: String, Codable {
        case user, assistant, system, reasoning
    }

    var id = UUID()
    var role: Role
    var content: String
}

private struct ModelList: Decodable {
    struct Item: Decodable { let id: String }
    let data: [Item]
}

private struct ChatRequest: Encodable {
    let model: String
    let messages: [Message]
    let stream: Bool
    let temperature: Double
    let max_tokens: Int
    let chat_template_kwargs: Template
    let reasoning_format: String
    let web_search: Bool

    struct Template: Encodable { let enable_thinking: Bool }

    struct Message: Encodable {
        let role: String
        let content: String
    }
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

struct ChatReply {
    let content: String
    let reasoning: String
}

/// 最小 OpenAI 兼容客户端：/v1/models 与 /v1/chat/completions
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

        let body = ChatRequest(
            model: model,
            messages: messages.map { .init(role: $0.role.rawValue, content: $0.content) },
            stream: false,
            temperature: 0.7,
            max_tokens: 768,
            chat_template_kwargs: .init(enable_thinking: true),
            reasoning_format: "deepseek",
            web_search: webSearch
        )
        req.httpBody = try JSONEncoder().encode(body)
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
}
