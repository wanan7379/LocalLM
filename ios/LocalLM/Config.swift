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

    static var model: String {
        get { UserDefaults.standard.string(forKey: kModel) ?? "local" }
        set { UserDefaults.standard.set(newValue, forKey: kModel) }
    }
}
