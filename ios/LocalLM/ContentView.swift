import SwiftUI
import AVFoundation
import PhotosUI
import UIKit

struct ContentView: View {
    @State private var messages: [ChatMessage] = []
    @State private var input = ""
    @State private var busy = false
    @State private var baseUrl = Config.baseUrl
    @State private var apiKey = Config.apiKey
    @State private var model = Config.model
    @State private var mode = Config.mode
    @State private var options = Config.options()
    @State private var logs: [GatewayLogRow] = []
    @State private var models: [String] = []
    @State private var status = "未连接"
    @State private var showSettings = false
    /// 端上训练：iOS 不本地训练，直接驱动被连机器的 /v1/train
    @State private var showTrain = false
    /// 待发送的图片（相册选图）与录音转写状态
    @State private var pendingImage: Data?
    @State private var pickerItem: PhotosPickerItem?
    @State private var recorder: AudioRecorder?
    @State private var transcribing = false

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

                if let image = pendingImage, let ui = UIImage(data: image) {
                    HStack(spacing: 8) {
                        Image(uiImage: ui)
                            .resizable()
                            .scaledToFill()
                            .frame(width: 44, height: 44)
                            .clipShape(RoundedRectangle(cornerRadius: 8))
                        Text("图片会随下一条消息发出")
                            .font(.caption).foregroundStyle(.secondary)
                        Spacer()
                        Button {
                            pendingImage = nil
                        } label: { Image(systemName: "xmark.circle.fill") }
                            .foregroundStyle(.secondary)
                    }
                    .padding(.horizontal, 12)
                    .padding(.top, 6)
                }

                HStack(spacing: 8) {
                    PhotosPicker(selection: $pickerItem, matching: .images) {
                        Image(systemName: "photo")
                    }
                    .onChange(of: pickerItem) { _, item in
                        guard let item else { return }
                        Task {
                            if let data = try? await item.loadTransferable(type: Data.self) {
                                pendingImage = data
                            }
                            pickerItem = nil
                        }
                    }

                    Button {
                        toggleRecord()
                    } label: {
                        Image(systemName: recorder == nil ? "mic" : "stop.circle.fill")
                    }
                    .disabled(transcribing)
                    .foregroundStyle(recorder == nil ? Color.accentColor : Color.red)

                    TextField("说点什么…", text: $input, axis: .vertical)
                        .lineLimit(1...4)
                        .textFieldStyle(.roundedBorder)
                    Button(busy ? "生成中" : "发送") { send() }
                        .buttonStyle(.borderedProminent)
                        .disabled(busy || (input.trimmingCharacters(in: .whitespaces).isEmpty && pendingImage == nil))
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
                    Button { showTrain = true } label: { Image(systemName: "brain") }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button { showSettings = true } label: { Image(systemName: "gearshape") }
                }
            }
            .sheet(isPresented: $showTrain) {
                TrainView(baseUrl: baseUrl, apiKey: apiKey, models: models)
            }
            .sheet(isPresented: $showSettings) {
                SettingsView(baseUrl: $baseUrl, apiKey: $apiKey, model: $model,
                             mode: $mode, options: $options, models: models, status: $status,
                             logs: logs, onRefreshLogs: { Task { await loadLogs() } }) {
                    Config.baseUrl = baseUrl
                    Config.apiKey = apiKey
                    Config.model = model
                    Config.mode = mode
                    Config.savePreset(baseUrl, for: mode)
                    Config.apply(options)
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
            if model == "local" || !list.contains(model) { model = "local" }
            await loadLogs()
        } catch {
            status = "连接失败"
        }
    }

    /// 拉一次聚合接口的链路日志，确认请求真的到了服务端
    private func loadLogs() async {
        logs = (try? await ChatApi.logs(baseUrl: baseUrl, key: apiKey, limit: 30)) ?? []
    }

    private func send() {
        let text = input.trimmingCharacters(in: .whitespacesAndNewlines)
        let image = pendingImage
        guard !text.isEmpty || image != nil, !busy else { return }
        input = ""
        pendingImage = nil
        messages.append(ChatMessage(role: .user, content: text, image: image))
        busy = true
        let history = messages.filter { $0.role != .reasoning }
        let turns = [ChatMessage(role: .system, content: "你是运行在用户设备上的本地助手，回答简洁准确。")] + history
        // 先占位再流式填充：思考一个气泡、答复一个气泡，顺序与最终结果一致
        messages.append(ChatMessage(role: .reasoning, content: ""))
        let reasonIndex = messages.count - 1
        messages.append(ChatMessage(role: .assistant, content: ""))
        let replyIndex = messages.count - 1
        Task {
            do {
                _ = try await ChatApi.chatStream(
                    baseUrl: baseUrl, key: apiKey, model: model, messages: turns, options: options,
                    onReasoning: { piece in
                        DispatchQueue.main.async {
                            guard messages.indices.contains(reasonIndex) else { return }
                            messages[reasonIndex].content += piece
                        }
                    },
                    onDelta: { piece in
                        DispatchQueue.main.async {
                            guard messages.indices.contains(replyIndex) else { return }
                            messages[replyIndex].content += piece
                        }
                    })
                DispatchQueue.main.async {
                    if messages.indices.contains(replyIndex), messages[replyIndex].content.isEmpty {
                        messages[replyIndex].content = "（空回复）"
                    }
                    if messages.indices.contains(reasonIndex), messages[reasonIndex].content.isEmpty {
                        messages.remove(at: reasonIndex)
                    }
                    busy = false
                }
            } catch {
                DispatchQueue.main.async {
                    if messages.indices.contains(replyIndex), messages[replyIndex].content.isEmpty {
                        messages[replyIndex].content = "请求失败：\(error.localizedDescription)"
                    }
                    if messages.indices.contains(reasonIndex), messages[reasonIndex].content.isEmpty {
                        messages.remove(at: reasonIndex)
                    }
                    busy = false
                }
            }
        }
    }

    /// 录音 → 直接把 wav 字节 POST 给服务端转写，结果填进输入框
    private func toggleRecord() {
        if let rec = recorder {
            recorder = nil
            guard let data = rec.stop() else { return }
            transcribing = true
            Task {
                defer { transcribing = false }
                do {
                    let text = try await ChatApi.transcribe(baseUrl: baseUrl, key: apiKey, audio: data)
                    let clean = text.trimmingCharacters(in: .whitespacesAndNewlines)
                    if !clean.isEmpty {
                        input = input.isEmpty ? clean : input + clean
                    }
                } catch {
                    messages.append(ChatMessage(role: .assistant, content: "转写失败：\(error.localizedDescription)"))
                }
            }
            return
        }
        AVAudioSession.sharedInstance().requestRecordPermission { granted in
            DispatchQueue.main.async {
                guard granted else {
                    messages.append(ChatMessage(role: .assistant, content: "没有麦克风权限，无法录音"))
                    return
                }
                let rec = AudioRecorder()
                do {
                    try rec.start()
                    recorder = rec
                } catch {
                    messages.append(ChatMessage(role: .assistant, content: "录音失败：\(error.localizedDescription)"))
                }
            }
        }
    }
}

private struct MessageBubble: View {
    let message: ChatMessage

    var body: some View {
        HStack {
            if message.role == .user { Spacer(minLength: 40) }
            VStack(alignment: .leading, spacing: 6) {
                if let data = message.image, let ui = UIImage(data: data) {
                    Image(uiImage: ui)
                        .resizable()
                        .scaledToFit()
                        .frame(maxWidth: 200, maxHeight: 200)
                        .clipShape(RoundedRectangle(cornerRadius: 8))
                }
                if !message.content.isEmpty {
                    Text(message.content)
                        .font(message.role == .reasoning ? .footnote : .body)
                        .italic(message.role == .reasoning)
                        .foregroundStyle(message.role == .user ? Color.white : Color.primary)
                }
            }
            .padding(10)
            .background(background)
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
    @Binding var mode: String
    @Binding var options: ChatOptions
    let models: [String]
    @Binding var status: String
    let logs: [GatewayLogRow]
    let onRefreshLogs: () -> Void
    let onSave: () -> Void
    @Environment(\.dismiss) private var dismiss

    private var modeHint: String {
        switch mode {
        case "cloudflare":
            return "填服务端「公网访问」里 cloudflared 给出的 https 域名，末尾加 /v1；域名每次重启都会变。"
        case "easytier":
            return "填服务端「公网访问」里 EasyTier 的虚拟 IP，例如 http://10.0.0.2:8080/v1；两端要在同一网络名/密码下。"
        default:
            return "填运行 LocalLM 的电脑/手机在同一局域网里的地址，例如 http://192.168.1.23:8080/v1。"
        }
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("连接方式") {
                    Picker("连接方式", selection: $mode) {
                        Text("局域网直连").tag("direct")
                        Text("cloudflared").tag("cloudflare")
                        Text("EasyTier").tag("easytier")
                    }
                    .pickerStyle(.segmented)
                    .onChange(of: mode) { _, m in
                        baseUrl = Config.preset(for: m)
                    }
                    TextField("http://192.168.1.23:8080/v1", text: $baseUrl)
                        .keyboardType(.URL)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    SecureField("API Key（可空）", text: $apiKey)
                    Text(modeHint).font(.caption).foregroundStyle(.secondary)
                }
                Section("模型") {
                    Picker("对话模型", selection: $model) {
                        Text("聚合接口（自动路由）").tag("local")
                        ForEach(models.filter { $0 != "local" }, id: \.self) { Text($0).tag($0) }
                    }
                    Text("只列基座对话模型与聚合入口；mmproj 视觉投影、whisper .bin 不会出现在这里。")
                        .font(.caption).foregroundStyle(.secondary)
                }
                Section("对话参数") {
                    VStack(alignment: .leading) {
                        Text("temperature · \(String(format: "%.2f", options.temperature))").font(.caption)
                        Slider(value: $options.temperature, in: 0...2)
                    }
                    VStack(alignment: .leading) {
                        Text("top_p · \(String(format: "%.2f", options.topP))").font(.caption)
                        Slider(value: $options.topP, in: 0...1)
                    }
                    VStack(alignment: .leading) {
                        Text("min_p · \(String(format: "%.2f", options.minP))").font(.caption)
                        Slider(value: $options.minP, in: 0...1)
                    }
                    VStack(alignment: .leading) {
                        Text("repeat_penalty · \(String(format: "%.2f", options.repeatPenalty))").font(.caption)
                        Slider(value: $options.repeatPenalty, in: 0.5...2)
                    }
                    Stepper("max_tokens · \(options.maxTokens)", value: $options.maxTokens, in: 64...32768, step: 64)
                    Stepper("top_k · \(options.topK)", value: $options.topK, in: 0...200, step: 10)
                    Stepper("seed · \(options.seed < 0 ? "随机" : "\(options.seed)")",
                            value: $options.seed, in: -1...999999, step: 1)
                }
                Section("思考与联网") {
                    Toggle("思考链路（先想再答）", isOn: $options.thinking)
                    Toggle("思考时搜索网络资料补充", isOn: $options.webSearch)
                    if options.webSearch {
                        Picker("检索方式", selection: $options.searchMode) {
                            Text("先搜一次").tag("pre")
                            Text("边想边搜").tag("think")
                        }
                        .pickerStyle(.segmented)
                        Stepper("web_search_rounds · \(options.searchRounds)",
                                value: $options.searchRounds, in: 1...5, step: 1)
                        Stepper("web_search_results · \(options.searchResults)",
                                value: $options.searchResults, in: 1...8, step: 1)
                    }
                    Text("联网由服务端网关执行 DuckDuckGo 搜索，再把结果注入上下文；「边想边搜」由模型自己出检索词，最多搜几轮，没网时自动跳过。")
                        .font(.caption).foregroundStyle(.secondary)
                }
                Section("链路日志") {
                    Button("刷新最近请求") { onRefreshLogs() }
                    if logs.isEmpty {
                        Text("还没有记录。连接成功后这里会显示来源 IP、模型、状态码与耗时。")
                            .font(.caption).foregroundStyle(.secondary)
                    } else {
                        ForEach(logs.suffix(10).reversed()) { row in
                            Text(row.line)
                                .font(.system(size: 11, design: .monospaced))
                                .foregroundStyle(row.status < 300 ? Color.primary : Color.red)
                        }
                    }
                }
                Section {
                    Text(status).font(.caption).foregroundStyle(.secondary)
                } footer: {
                    Text("iOS 端只做客户端，推理由局域网/隧道另一端运行 LocalLM 的电脑或手机完成；公网务必保留 API Key。")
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

/// 端上训练页：所有活都在被连的那台机器上做（`POST /v1/train`），
/// iOS 这边只负责下参数、看进度、停止，与桌面 / Android 训练页能力一致。
private struct TrainView: View {
    let baseUrl: String
    let apiKey: String
    let models: [String]

    @Environment(\.dismiss) private var dismiss
    @State private var status = TrainStatus()
    @State private var base = ""
    @State private var links = ""
    @State private var paste = ""
    @State private var options = TrainOptions()
    @State private var notice = ""
    @State private var working = false

    var body: some View {
        NavigationStack {
            Form {
                Section("训练状态") {
                    HStack {
                        Text(status.stageLabel)
                        Spacer()
                        Text("\(status.progress)%").foregroundStyle(.secondary)
                    }
                    ProgressView(value: Double(status.progress) / 100.0)
                    if !status.message.isEmpty {
                        Text(status.message).font(.caption).foregroundStyle(.secondary)
                    }
                    HStack {
                        Text("\(status.pages) 个来源 · \(status.chars) 字符").font(.caption)
                        Spacer()
                        if let loss = status.loss {
                            Text(String(format: "loss %.3f", loss)).font(.caption).foregroundStyle(.secondary)
                        }
                    }
                    if let output = status.output {
                        Text(output).font(.system(size: 10, design: .monospaced))
                            .foregroundStyle(.secondary)
                    }
                    if !notice.isEmpty {
                        Text(notice).font(.caption).foregroundStyle(.red)
                    }
                }

                Section("基座模型") {
                    Picker("基座", selection: $base) {
                        Text("服务端最近一个模型").tag("")
                        ForEach(models.filter { $0 != "local" }, id: \.self) { Text($0).tag($0) }
                    }
                    Text("训练会在服务端进行，训练期间对话实例会被停掉腾内存；原基座文件不会被改动。")
                        .font(.caption).foregroundStyle(.secondary)
                }

                Section("语料") {
                    TextField("链接（每行一个，可空）", text: $links, axis: .vertical)
                        .lineLimit(2...4)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    TextField("也可以直接粘贴一段正文（40 字符以上）", text: $paste, axis: .vertical)
                        .lineLimit(3...8)
                    Text("服务端还会读它自己 `datasets/upload` 里导入的语料文件；iOS 这边只传链接与正文。")
                        .font(.caption).foregroundStyle(.secondary)
                }

                Section("训练参数") {
                    Stepper("轮数 · \(options.epochs)", value: $options.epochs, in: 1...10)
                    Stepper("上下文 ctx · \(options.ctx)", value: $options.ctx, in: 128...2048, step: 128)
                    Stepper("分块字符 · \(options.chunkChars)", value: $options.chunkChars, in: 200...2000, step: 100)
                    Stepper("每源段数 · \(options.chunksPerPage)", value: $options.chunksPerPage, in: 1...100, step: 5)
                    Stepper("线程 · \(options.threads == 0 ? "自动" : "\(options.threads)")",
                            value: $options.threads, in: 0...32, step: 2)
                    HStack {
                        Text("学习率").font(.caption)
                        TextField("1e-4", text: $options.lr)
                            .keyboardType(.numbersAndPunctuation)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                    }
                    Picker("优化器", selection: $options.optimizer) {
                        Text("sgd").tag("sgd")
                        Text("adamw").tag("adamw")
                    }
                    .pickerStyle(.segmented)
                    Stepper("seed · \(options.seed < 0 ? "随机" : "\(options.seed)")",
                            value: $options.seed, in: -1...999999, step: 1)
                    Text(options.summary).font(.caption).foregroundStyle(.secondary)
                }

                Section("训练日志") {
                    ScrollView {
                        Text(status.log.isEmpty ? "还没有日志。开始训练后这里会滚动显示 llama-finetune 输出。" : status.log)
                            .font(.system(size: 10, design: .monospaced))
                            .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    .frame(height: 180)
                }

                Section {
                    Button(working || status.busy ? "训练中…" : "开始训练") { start() }
                        .disabled(working || status.busy)
                    Button("停止训练", role: .destructive) { stop() }
                        .disabled(!status.busy)
                } footer: {
                    Text("进度每 2 秒从服务端拉一次；停止只杀掉训练进程，已产出的 trained-*.gguf 会留在服务端模型目录。")
                }
            }
            .navigationTitle("端上训练")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
            .task {
                while !Task.isCancelled {
                    await refresh()
                    try? await Task.sleep(nanoseconds: 2_000_000_000)
                }
            }
        }
    }

    private func refresh() async {
        do {
            status = try await ChatApi.trainStatus(baseUrl: baseUrl, key: apiKey)
            notice = ""
        } catch {
            notice = "训练接口不可用：\(error.localizedDescription)"
        }
    }

    private func start() {
        working = true
        notice = ""
        Task {
            defer { working = false }
            let urls = links.split(whereSeparator: { $0 == "\n" || $0 == "," || $0 == " " })
                .map { String($0).trimmingCharacters(in: .whitespaces) }
                .filter { $0.hasPrefix("http") }
            let text = paste.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !urls.isEmpty || text.count >= 40 else {
                notice = "给至少一个链接，或粘贴 40 字符以上的正文"
                return
            }
            do {
                status = try await ChatApi.trainStart(
                    baseUrl: baseUrl, key: apiKey, model: base, urls: urls, text: text, options: options)
            } catch {
                notice = "启动失败：\(error.localizedDescription)"
            }
        }
    }

    private func stop() {
        Task {
            do {
                status = try await ChatApi.trainStop(baseUrl: baseUrl, key: apiKey)
            } catch {
                notice = "停止失败：\(error.localizedDescription)"
            }
        }
    }
}

/// 16 kHz 单声道 16 bit 的 wav 录音，录完直接把字节交给服务端转写
final class AudioRecorder {
    private var recorder: AVAudioRecorder?
    private var url: URL?

    func start() throws {
        let session = AVAudioSession.sharedInstance()
        try session.setCategory(.playAndRecord, mode: .default, options: [.defaultToSpeaker])
        try session.setActive(true)
        let tmp = FileManager.default.temporaryDirectory
            .appendingPathComponent("locallm-\(Int(Date().timeIntervalSince1970)).wav")
        let settings: [String: Any] = [
            AVFormatIDKey: Int(kAudioFormatLinearPCM),
            AVSampleRateKey: 16000,
            AVNumberOfChannelsKey: 1,
            AVLinearPCMBitDepthKey: 16,
            AVLinearPCMIsFloatKey: false,
            AVLinearPCMIsBigEndianKey: false,
        ]
        let rec = try AVAudioRecorder(url: tmp, settings: settings)
        guard rec.record() else { throw URLError(.cannotWriteToFile) }
        recorder = rec
        url = tmp
    }

    func stop() -> Data? {
        recorder?.stop()
        recorder = nil
        guard let u = url else { return nil }
        url = nil
        return try? Data(contentsOf: u)
    }
}
