import SwiftUI

struct ContentView: View {
    @State private var messages: [ChatMessage] = []
    @State private var input = ""
    @State private var busy = false
    @State private var baseUrl = Config.baseUrl
    @State private var apiKey = Config.apiKey
    @State private var model = Config.model
    @State private var search = Config.webSearch
    @State private var models: [String] = []
    @State private var status = "未连接"
    @State private var showSettings = false

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                ScrollViewReader { proxy in
                    ScrollView {
                        LazyVStack(alignment: .leading, spacing: 10) {
                            ForEach(messages) { m in
                                MessageBubble(message: m)
                                    .id(m.id)
                            }
                        }
                        .padding(.horizontal, 14)
                        .padding(.vertical, 10)
                    }
                    .onChange(of: messages.count) { _, _ in
                        if let last = messages.last {
                            withAnimation { proxy.scrollTo(last.id, anchor: .bottom) }
                        }
                    }
                }

                if busy {
                    ProgressView().padding(.vertical, 6)
                }

                HStack(spacing: 8) {
                    TextField("说点什么…", text: $input, axis: .vertical)
                        .lineLimit(1...4)
                        .textFieldStyle(.roundedBorder)
                    Button(busy ? "生成中" : "发送") { send() }
                        .buttonStyle(.borderedProminent)
                        .disabled(busy || input.trimmingCharacters(in: .whitespaces).isEmpty)
                }
                .padding(12)
            }
            .navigationTitle("LocalLM")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Text(status).font(.caption).foregroundStyle(.secondary)
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button { showSettings = true } label: { Image(systemName: "gearshape") }
                }
            }
            .sheet(isPresented: $showSettings) {
                SettingsView(baseUrl: $baseUrl, apiKey: $apiKey, model: $model,
                             search: $search, models: models, status: $status) {
                    Config.baseUrl = baseUrl
                    Config.apiKey = apiKey
                    Config.model = model
                    Config.webSearch = search
                    Task { await connect() }
                }
            }
            .task { await connect() }
        }
    }

    private func connect() async {
        status = "连接中…"
        do {
            let list = try await ChatApi.models(baseUrl: baseUrl, key: apiKey)
            models = list
            status = "已连接 · \(list.count) 个模型"
            if model == "local", let first = list.first { model = first }
        } catch {
            status = "连接失败"
        }
    }

    private func send() {
        let text = input.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty, !busy else { return }
        input = ""
        messages.append(ChatMessage(role: .user, content: text))
        busy = true
        let history = messages.filter { $0.role != .reasoning }
        let turns = [ChatMessage(role: .system, content: "你是运行在用户设备上的本地助手，回答简洁准确。")] + history
        Task {
            defer { busy = false }
            do {
                let reply = try await ChatApi.chat(baseUrl: baseUrl, key: apiKey, model: model, messages: turns, webSearch: search)
                if !reply.reasoning.isEmpty {
                    messages.append(ChatMessage(role: .reasoning, content: reply.reasoning))
                }
                messages.append(ChatMessage(role: .assistant,
                                            content: reply.content.isEmpty ? "（空回复）" : reply.content))
            } catch {
                messages.append(ChatMessage(role: .assistant, content: "请求失败：\(error.localizedDescription)"))
            }
        }
    }
}

private struct MessageBubble: View {
    let message: ChatMessage

    var body: some View {
        HStack {
            if message.role == .user { Spacer(minLength: 40) }
            Text(message.content)
                .font(message.role == .reasoning ? .footnote : .body)
                .italic(message.role == .reasoning)
                .padding(10)
                .background(background)
                .foregroundStyle(message.role == .user ? Color.white : Color.primary)
                .clipShape(RoundedRectangle(cornerRadius: 12))
            if message.role != .user { Spacer(minLength: 40) }
        }
    }

    private var background: Color {
        switch message.role {
        case .user: return .accentColor
        case .reasoning: return Color(.tertiarySystemBackground)
        default: return Color(.secondarySystemBackground)
        }
    }
}

private struct SettingsView: View {
    @Binding var baseUrl: String
    @Binding var apiKey: String
    @Binding var model: String
    @Binding var search: Bool
    let models: [String]
    @Binding var status: String
    let onSave: () -> Void
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Form {
                Section("服务地址") {
                    TextField("http://192.168.1.23:8080/v1", text: $baseUrl)
                        .keyboardType(.URL)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    SecureField("API Key（可空）", text: $apiKey)
                }
                Section("模型") {
                    TextField("模型名", text: $model)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    if !models.isEmpty {
                        Picker("运行中的模型", selection: $model) {
                            ForEach(models, id: \.self) { Text($0).tag($0) }
                        }
                    }
                }
                Section("联网搜索") {
                    Toggle("让模型先联网搜索", isOn: $search)
                    Text("由服务端网关执行 DuckDuckGo 搜索，再把结果注入上下文；关闭后纯本地回答。")
                        .font(.caption).foregroundStyle(.secondary)
                }
                Section {
                    Text(status).font(.caption).foregroundStyle(.secondary)
                } footer: {
                    Text("iOS 端只做客户端，推理由同一局域网里运行 LocalLM 的电脑/手机完成；公网调试请用隧道并保留 API Key。")
                }
            }
            .navigationTitle("设置")
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") { onSave(); dismiss() }
                }
            }
        }
    }
}
