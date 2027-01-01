import Foundation

/// 服务地址与默认参数（与桌面 / Android 端共用同一套 OpenAI 兼容接口）
enum Config {
    private static let kBase = "locallm.baseUrl"
    private static let kKey = "locallm.apiKey"
    private static let kModel = "locallm.model"

    static var baseUrl: String {
        get { UserDefaults.standard.string(forKey: kBase) ?? "http://127.0.0.1:8080/v1" }
        set { UserDefaults.standard.set(newValue, forKey: kBase) }
    }

    static var apiKey: String {
        get { UserDefaults.standard.string(forKey: kKey) ?? "" }
        set { UserDefaults.standard.set(newValue, forKey: kKey) }
    }

    /// 默认走聚合接口：服务端网关会把请求路由到合适的基座实例
    static var model: String {
        get { UserDefaults.standard.string(forKey: kModel) ?? "local" }
        set { UserDefaults.standard.set(newValue, forKey: kModel) }
    }

    // ---------------- 连接方式（直连 / cloudflared / EasyTier） ----------------

    /// direct = 局域网直连，cloudflare = 服务端 cloudflared 给出的 https 域名，easytier = 虚拟内网 IP
    static var mode: String {
        get { UserDefaults.standard.string(forKey: "locallm.mode") ?? "direct" }
        set { UserDefaults.standard.set(newValue, forKey: "locallm.mode") }
    }

    static var cloudflareUrl: String {
        get { UserDefaults.standard.string(forKey: "locallm.cloudflareUrl") ?? "" }
        set { UserDefaults.standard.set(newValue, forKey: "locallm.cloudflareUrl") }
    }

    static var easyTierUrl: String {
        get { UserDefaults.standard.string(forKey: "locallm.easyTierUrl") ?? "" }
        set { UserDefaults.standard.set(newValue, forKey: "locallm.easyTierUrl") }
    }

    /// 切换连接方式时该填的地址（没有记录就返回提示样例）
    static func preset(for mode: String) -> String {
        switch mode {
        case "cloudflare":
            return cloudflareUrl.isEmpty ? "https://xxx.trycloudflare.com/v1" : cloudflareUrl
        case "easytier":
            return easyTierUrl.isEmpty ? "http://10.0.0.2:8080/v1" : easyTierUrl
        default:
            return baseUrl
        }
    }

    static func savePreset(_ url: String, for mode: String) {
        switch mode {
        case "cloudflare": cloudflareUrl = url
        case "easytier": easyTierUrl = url
        default: break
        }
    }

    // ---------------- 对话参数（聚合接口模型） ----------------

    /// 联网搜索：由服务端网关执行，客户端只传 web_search=true
    static var webSearch: Bool {
        get { UserDefaults.standard.bool(forKey: "locallm.webSearch") }
        set { UserDefaults.standard.set(newValue, forKey: "locallm.webSearch") }
    }

    static var thinking: Bool {
        get { UserDefaults.standard.object(forKey: "locallm.thinking") as? Bool ?? true }
        set { UserDefaults.standard.set(newValue, forKey: "locallm.thinking") }
    }

    /// 检索方式：pre=先搜一次，think=边想边搜
    static var searchMode: String {
        get { UserDefaults.standard.string(forKey: "locallm.searchMode") ?? "pre" }
        set { UserDefaults.standard.set(newValue, forKey: "locallm.searchMode") }
    }

    /// think 模式最多几轮检索
    static var searchRounds: Int {
        get { UserDefaults.standard.object(forKey: "locallm.searchRounds") as? Int ?? 2 }
        set { UserDefaults.standard.set(newValue, forKey: "locallm.searchRounds") }
    }

    /// 每次检索取几条结果
    static var searchResults: Int {
        get { UserDefaults.standard.object(forKey: "locallm.searchResults") as? Int ?? 3 }
        set { UserDefaults.standard.set(newValue, forKey: "locallm.searchResults") }
    }

    static var temperature: Double {
        get { UserDefaults.standard.object(forKey: "locallm.temperature") as? Double ?? 0.7 }
        set { UserDefaults.standard.set(newValue, forKey: "locallm.temperature") }
    }

    static var maxTokens: Int {
        get { UserDefaults.standard.object(forKey: "locallm.maxTokens") as? Int ?? 768 }
        set { UserDefaults.standard.set(newValue, forKey: "locallm.maxTokens") }
    }

    static var topP: Double {
        get { UserDefaults.standard.object(forKey: "locallm.topP") as? Double ?? 0.95 }
        set { UserDefaults.standard.set(newValue, forKey: "locallm.topP") }
    }

    static var topK: Int {
        get { UserDefaults.standard.object(forKey: "locallm.topK") as? Int ?? 40 }
        set { UserDefaults.standard.set(newValue, forKey: "locallm.topK") }
    }

    static var minP: Double {
        get { UserDefaults.standard.object(forKey: "locallm.minP") as? Double ?? 0.05 }
        set { UserDefaults.standard.set(newValue, forKey: "locallm.minP") }
    }

    static var repeatPenalty: Double {
        get { UserDefaults.standard.object(forKey: "locallm.repeatPenalty") as? Double ?? 1.1 }
        set { UserDefaults.standard.set(newValue, forKey: "locallm.repeatPenalty") }
    }

    static var seed: Int {
        get { UserDefaults.standard.object(forKey: "locallm.seed") as? Int ?? -1 }
        set { UserDefaults.standard.set(newValue, forKey: "locallm.seed") }
    }

    static func options() -> ChatOptions {
        ChatOptions(temperature: temperature, maxTokens: maxTokens, topP: topP, topK: topK,
                    minP: minP, repeatPenalty: repeatPenalty, seed: seed,
                    thinking: thinking, webSearch: webSearch,
                    searchMode: searchMode, searchRounds: searchRounds, searchResults: searchResults)
    }

    static func apply(_ o: ChatOptions) {
        temperature = o.temperature
        maxTokens = o.maxTokens
        topP = o.topP
        topK = o.topK
        minP = o.minP
        repeatPenalty = o.repeatPenalty
        seed = o.seed
        thinking = o.thinking
        webSearch = o.webSearch
        searchMode = o.searchMode
        searchRounds = o.searchRounds
        searchResults = o.searchResults
    }
}
