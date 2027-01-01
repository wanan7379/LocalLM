package io.locallm.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.locallm.app.chat.ChatMsg
import io.locallm.app.chat.ChatSession
import io.locallm.app.chat.ChatStore
import io.locallm.app.engine.ChatClient
import io.locallm.app.engine.ChatParams
import io.locallm.app.engine.ChatTurn
import io.locallm.app.engine.Gateway
import io.locallm.app.engine.GgufMeta
import io.locallm.app.engine.ModelInfo
import io.locallm.app.engine.ModelStore
import io.locallm.app.engine.ServerManager
import io.locallm.app.engine.WhisperManager
import io.locallm.app.media.AudioDecoder
import io.locallm.app.media.VideoFrames
import io.locallm.app.train.TrainManager
import io.locallm.app.train.TrainOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

class AppViewModel(app: Application) : AndroidViewModel(app) {

    data class DeviceInfo(
        val cores: Int = 0,
        val totalGb: Double = 0.0,
        val availGb: Double = 0.0,
    )

    private val _device = MutableStateFlow(DeviceInfo())
    val device: StateFlow<DeviceInfo> = _device.asStateFlow()

    private val _models = MutableStateFlow<List<ModelInfo>>(emptyList())
    val models: StateFlow<List<ModelInfo>> = _models.asStateFlow()

    private val _whisper = MutableStateFlow<List<ModelInfo>>(emptyList())
    val whisperModels: StateFlow<List<ModelInfo>> = _whisper.asStateFlow()

    private val _metas = MutableStateFlow<Map<String, GgufMeta>>(emptyMap())
    val metas: StateFlow<Map<String, GgufMeta>> = _metas.asStateFlow()

    private val _active = MutableStateFlow<File?>(null)
    val active: StateFlow<File?> = _active.asStateFlow()

    private val _chat = MutableStateFlow<List<ChatMsg>>(emptyList())
    val chat: StateFlow<List<ChatMsg>> = _chat.asStateFlow()

    private val _sessions = MutableStateFlow<List<ChatSession>>(emptyList())
    val sessions: StateFlow<List<ChatSession>> = _sessions.asStateFlow()

    private val _currentId = MutableStateFlow<String?>(null)
    val currentId: StateFlow<String?> = _currentId.asStateFlow()

    private val _busyChat = MutableStateFlow(false)
    val busyChat: StateFlow<Boolean> = _busyChat.asStateFlow()

    private val _download = MutableStateFlow<String?>(null)
    val download: StateFlow<String?> = _download.asStateFlow()

    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    val instances = ServerManager.instances
    val serverLog get() = ServerManager::logOf
    val train = TrainManager.state

    /** 对话可选的模型：来自统一入口 /v1/models（多实例聚合结果） */
    private val _chatModels = MutableStateFlow<List<String>>(emptyList())
    val chatModels: StateFlow<List<String>> = _chatModels.asStateFlow()

    private val _chatModel = MutableStateFlow(ServerManager.chatModel())
    val chatModel: StateFlow<String> = _chatModel.asStateFlow()

    private val modelsHttp = okhttp3.OkHttpClient.Builder()
        .connectTimeout(3, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    init {
        refreshDevice()
        refreshModels()
        _active.value = ModelStore.active()

        viewModelScope.launch {
            ServerManager.instances.collect {
                refreshChatModels()
            }
        }

        // 训练结束时把产物并进模型列表：TrainManager 已经切换了当前模型，这里只补刷界面
        viewModelScope.launch {
            TrainManager.state.collect { s ->
                if (s.stage == TrainManager.Stage.DONE && s.output != null && s.output != lastTrained) {
                    lastTrained = s.output
                    refreshModels()
                }
            }
        }

        val saved = ChatStore.load()
        _sessions.value = saved
        val first = saved.maxByOrNull { it.updatedAt }
        if (first != null) {
            _currentId.value = first.id
            _chat.value = first.messages
        } else {
            newSession()
        }
    }

    /** 从聚合入口拉模型列表；接口不可用时退回本机运行中实例的别名 */
    private suspend fun refreshChatModels() {
        val remote = withContext(Dispatchers.IO) {
            runCatching { fetchModels(ServerManager.baseUrl) }.getOrDefault(emptyList())
        }
        val locals = ServerManager.instances.value.filter { it.running }.map { it.alias }
        _chatModels.value = remote.ifEmpty { locals }
        _chatModel.value = ServerManager.chatModel()
    }

    private fun fetchModels(baseUrl: String): List<String> {
        val req = okhttp3.Request.Builder().url("$baseUrl/models").build()
        modelsHttp.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val obj = org.json.JSONObject(resp.body?.string() ?: "{}")
            val arr = obj.optJSONArray("data") ?: return emptyList()
            return (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("id") }
                .filter { it.isNotBlank() }
        }
    }

    /** 切换对话使用的模型（对应统一入口返回的模型 id） */
    fun selectChatModel(id: String) {
        ServerManager.setChatModel(id)
        _chatModel.value = id
    }

    fun refreshChatModelList() {
        viewModelScope.launch { refreshChatModels() }
    }

    fun refreshDevice() {
        val am = getApplication<Application>().getSystemService(android.app.ActivityManager::class.java)
        val info = android.app.ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        val gb = 1024.0 * 1024.0 * 1024.0
        _device.value = DeviceInfo(
            cores = Runtime.getRuntime().availableProcessors(),
            totalGb = info.totalMem / gb,
            availGb = info.availMem / gb,
        )
    }

    // ---------------- 模型 ----------------

    fun refreshModels() {
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) { ModelStore.list() }
            _models.value = list
            val wl = withContext(Dispatchers.IO) { ModelStore.listWhisper() }
            _whisper.value = wl
            withContext(Dispatchers.IO) {
                val m = list.take(20).mapNotNull { info ->
                    GgufMeta.read(info.file)?.let { info.name to it }
                }.toMap()
                _metas.value = m
            }
            _active.value = ModelStore.active()
        }
    }

    fun importModel(uri: Uri) {
        viewModelScope.launch {
            try {
                _download.value = "导入中…"
                val f = withContext(Dispatchers.IO) {
                    ModelStore.import(uri) { got, _ ->
                        _download.value = "导入中 ${got / 1024 / 1024} MB"
                    }
                }
                toast("已导入 ${f.name}")
                refreshModels()
                useModel(f)
            } catch (e: Exception) {
                toast("导入失败：${e.message}")
            } finally {
                _download.value = null
            }
        }
    }

    fun downloadModel(url: String, mmprojUrl: String? = null) {
        if (url.isBlank()) return
        viewModelScope.launch {
            try {
                _download.value = "下载中…"
                val progress: (Long, Long) -> Unit = { got, total -> _download.value = progressLabel(got, total) }
                val f = withContext(Dispatchers.IO) { ModelStore.download(url, progress) }
                if (mmprojUrl != null) {
                    _download.value = "下载视觉投影文件…"
                    val mp = withContext(Dispatchers.IO) { ModelStore.download(mmprojUrl, progress) }
                    ModelStore.setMmproj(f, mp)
                }
                toast("已下载 ${f.name}")
                refreshModels()
                useModel(f)
            } catch (e: Exception) {
                toast("下载失败：${e.message}")
            } finally {
                _download.value = null
            }
        }
    }

    /** whisper 的 .bin 不是对话模型，下载后只刷新列表，不能设为当前模型 */
    fun downloadWhisper(url: String) {
        if (url.isBlank()) return
        viewModelScope.launch {
            try {
                _download.value = "下载中…"
                val progress: (Long, Long) -> Unit = { got, total -> _download.value = progressLabel(got, total) }
                val f = withContext(Dispatchers.IO) { ModelStore.download(url, progress) }
                toast("whisper 模型已就绪：${f.name}")
                refreshModels()
            } catch (e: Exception) {
                toast("下载失败：${e.message}")
            } finally {
                _download.value = null
            }
        }
    }

    private fun progressLabel(got: Long, total: Long): String = if (total > 0) {
        "下载中 ${got * 100 / total}%  (${got / 1024 / 1024}/${total / 1024 / 1024} MB)"
    } else {
        "下载中 ${got / 1024 / 1024} MB"
    }

    fun useModel(file: File) {
        if (!ModelStore.isChatModel(file)) {
            toast("${file.name} 不是对话模型")
            return
        }
        ModelStore.setActive(file)
        _active.value = file
        toast("已选择 ${file.name}")
    }

    fun deleteModel(file: File) {
        ServerManager.instances.value.filter { it.model == file }.forEach { ServerManager.remove(it.id) }
        ModelStore.delete(file)
        refreshModels()
    }

    // ---------------- 服务（多实例） ----------------

    /** 为模型添加一个服务实例：自定义端口、GPU 开关 */
    fun addInstance(model: File, port: Int, gpu: Boolean): String {
        val inst = ServerManager.add(model, port, gpu)
        EngineService.start(getApplication())
        return inst.id
    }

    fun startInstance(id: String) {
        EngineService.start(getApplication())
        ServerManager.start(id)
    }

    fun stopInstance(id: String) {
        ServerManager.stop(id)
        if (!ServerManager.anyRunning) EngineService.stop(getApplication())
    }

    fun removeInstance(id: String) {
        ServerManager.remove(id)
        if (!ServerManager.anyRunning) EngineService.stop(getApplication())
    }

    fun stopAllServers() {
        ServerManager.stopAll()
        EngineService.stop(getApplication())
    }

    /** 「全部停止」之后按钮变成「全部启动」：把停掉的实例逐个拉起来 */
    fun startAllInstances() {
        val targets = ServerManager.instances.value.filter {
            it.phase == ServerManager.Phase.STOPPED || it.phase == ServerManager.Phase.ERROR
        }
        if (targets.isEmpty()) return
        EngineService.start(getApplication())
        targets.forEach { ServerManager.start(it.id) }
    }

    fun instanceLog(id: String): String = ServerManager.logOf(id)

    fun gpuAvailable(): Boolean = ServerManager.gpuAvailable()

    // ---------------- 统一入口网关 ----------------

    val gateway = Gateway.status
    /** 聚合接口链路日志：谁在什么时候用了哪个模型、状态码与耗时 */
    val gatewayLogs = Gateway.logs

    fun clearGatewayLogs() = Gateway.clearLogs()

    // ---------------- 公网访问（可选） ----------------

    val cloudflared = io.locallm.app.engine.Tunnel.cloudflared
    val easyTier = io.locallm.app.engine.Tunnel.easy

    fun setCloudflared(on: Boolean) {
        if (on) io.locallm.app.engine.Tunnel.startCloudflared(Gateway.port())
        else io.locallm.app.engine.Tunnel.stopCloudflared()
    }

    fun setEasyTier(on: Boolean) {
        if (on) io.locallm.app.engine.Tunnel.startEasyTier()
        else io.locallm.app.engine.Tunnel.stopEasyTier()
    }

    fun setEasyNetwork(v: String) {
        io.locallm.app.engine.Tunnel.easyNetwork = v
    }

    fun setEasySecret(v: String) {
        io.locallm.app.engine.Tunnel.easySecret = v
    }

    fun setEasyPeer(v: String) {
        io.locallm.app.engine.Tunnel.easyPeer = v
    }

    fun cloudflaredInstalled(): Boolean = io.locallm.app.engine.Tunnel.cloudflaredBin() != null

    fun easytierInstalled(): Boolean = io.locallm.app.engine.Tunnel.easytierBin() != null

    fun setGateway(enabled: Boolean) {
        Gateway.setEnabled(enabled)
        Gateway.sync()
    }

    fun setGatewayPort(port: Int) {
        Gateway.setPort(port)
        Gateway.restart()
    }

    /** 局域网开关会影响网关绑定地址，需要重开监听 */
    fun setLan(enabled: Boolean) {
        ServerManager.setLan(enabled)
        Gateway.restart()
    }

    fun setWebSearch(enabled: Boolean) = ChatParams.setWebSearch(enabled)

    // ---------------- 自动更新（GitHub Releases） ----------------

    val update = io.locallm.app.update.UpdateManager.state

    val appVersion: String get() = io.locallm.app.update.UpdateManager.versionName

    fun checkUpdate() = io.locallm.app.update.UpdateManager.check()

    fun installUpdate() = io.locallm.app.update.UpdateManager.install(getApplication())

    fun openReleasePage() = io.locallm.app.update.UpdateManager.openPage(getApplication())

    private suspend fun ensureServer(): Boolean {
        // 只要有一个实例在跑，网关就能把请求转过去
        if (ServerManager.instances.value.any { it.running }) return true
        val model = _active.value ?: return false
        val inst = ServerManager.instances.value
            .firstOrNull { it.model == model && it.phase != ServerManager.Phase.ERROR }
            ?: ServerManager.add(model, Gateway.port() + 1, ServerManager.gpuAvailable())
        EngineService.start(getApplication())
        ServerManager.start(inst.id)
        var waited = 0
        while (waited < 180_000) {
            if (ServerManager.instances.value.any { it.running }) return true
            when (ServerManager.instances.value.firstOrNull { it.id == inst.id }?.phase) {
                ServerManager.Phase.ERROR, ServerManager.Phase.STOPPED, null -> return false
                else -> {
                    delay(500)
                    waited += 500
                }
            }
        }
        return false
    }

    // ---------------- 对话 ----------------

    private var chatJob: kotlinx.coroutines.Job? = null

    // ---------------- 会话管理 ----------------

    fun newSession() {
        if (_busyChat.value) stopGenerating()
        val s = ChatSession(UUID.randomUUID().toString(), "新会话", System.currentTimeMillis(), emptyList())
        _sessions.update { listOf(s) + it }
        _currentId.value = s.id
        _chat.value = emptyList()
        ChatStore.save(_sessions.value)
    }

    fun selectSession(id: String) {
        if (_busyChat.value) stopGenerating()
        val s = _sessions.value.firstOrNull { it.id == id } ?: return
        persistCurrent()
        _currentId.value = s.id
        _chat.value = s.messages
    }

    fun clearSession() {
        if (_busyChat.value) stopGenerating()
        _chat.value = emptyList()
        persistCurrent(title = "新会话")
        toast("已清空当前会话")
    }

    fun deleteSession(id: String) {
        _sessions.update { list -> list.filterNot { it.id == id } }
        if (_currentId.value == id) {
            val next = _sessions.value.firstOrNull()
            if (next != null) {
                _currentId.value = next.id
                _chat.value = next.messages
            } else {
                newSession()
                return
            }
        }
        ChatStore.save(_sessions.value)
    }

    private fun persistCurrent(title: String? = null) {
        val id = _currentId.value ?: return
        val msgs = _chat.value
        val auto = title
            ?: msgs.firstOrNull { it.role == "user" }?.content?.trim()?.take(20)?.ifBlank { null }
            ?: "新会话"
        _sessions.update { list ->
            val updated = ChatSession(id, auto, System.currentTimeMillis(), msgs)
            if (list.any { it.id == id }) list.map { if (it.id == id) updated else it }
            else listOf(updated) + list
        }
        ChatStore.save(_sessions.value)
    }

    private val _expanded = MutableStateFlow<Set<Long>>(emptySet())
    val expanded: StateFlow<Set<Long>> = _expanded.asStateFlow()

    fun toggleReasoning(id: Long) {
        _expanded.update { if (id in it) it - id else it + id }
    }

    private fun append(m: ChatMsg) {
        _chat.update { it + m }
    }

    private fun updateLast(content: String, reasoning: String) {
        _chat.update { list ->
            list.mapIndexed { i, m ->
                if (i == list.lastIndex) m.copy(content = content, reasoning = reasoning) else m
            }
        }
    }

    private fun finishLast(content: String, reasoning: String = "") {
        _chat.update { list ->
            list.mapIndexed { i, m ->
                if (i == list.lastIndex) m.copy(content = content, reasoning = reasoning, streaming = false) else m
            }
        }
        persistCurrent()
    }

    // ---------------- 发送 ----------------

    fun send(
        text: String,
        imageUris: List<Uri> = emptyList(),
        videoUri: Uri? = null,
        audioFile: File? = null,
    ) {
        val hasAttachment = imageUris.isNotEmpty() || videoUri != null || audioFile != null
        if (text.isBlank() && !hasAttachment) return
        if (_busyChat.value) return
        chatJob = viewModelScope.launch {
            _busyChat.value = true
            try {
                if (!ensureServer()) {
                    toast("本地服务未就绪，请到“服务”页查看日志")
                    return@launch
                }
                // 网关没起来时按模型名直连对应实例，别把请求一股脑塞给第一个实例
                if (Gateway.enabled() && ServerManager.anyRunning && !Gateway.running) Gateway.restart()

                // 图片/视频必须交给带 mmproj 的视觉实例，否则 llama-server 会直接 400
                var model = ServerManager.chatModel()
                if (imageUris.isNotEmpty() || videoUri != null) {
                    val running = ServerManager.instances.value.filter { it.running }
                    val current = running.firstOrNull { it.alias.equals(model, true) } ?: running.firstOrNull()
                    if (current != null && !current.vision) {
                        val vision = ServerManager.visionInstance()
                        if (vision == null) {
                            toast("当前模型不支持图片：请用 SmolVLM 等带 mmproj 的视觉模型新建实例")
                            return@launch
                        }
                        model = vision.alias
                        toast("已切换到视觉模型 ${vision.alias} 处理图片")
                    }
                }

                val images = withContext(Dispatchers.IO) {
                    val list = ArrayList<String>()
                    imageUris.forEach { u -> encodeImage(u)?.let { list.add(it) } }
                    videoUri?.let { v ->
                        VideoFrames.extract(getApplication(), v).forEach { list.add(VideoFrames.toBase64(it)) }
                    }
                    list
                }
                val wavBytes = audioFile?.let { withContext(Dispatchers.IO) { it.readBytes() } }

                val shownText = text.ifBlank {
                    when {
                        videoUri != null -> "（视频）"
                        audioFile != null -> "（语音）"
                        else -> "请描述这些内容"
                    }
                }
                append(
                    ChatMsg(
                        role = "user",
                        content = shownText,
                        images = imageUris.map { it.toString() },
                        audioUri = audioFile?.absolutePath,
                    ),
                )
                append(ChatMsg(role = "assistant", content = "", streaming = true))

                val history = _chat.value.dropLast(1).takeLast(10)
                val turns = ArrayList<ChatTurn>()
                turns.add(ChatTurn("system", SYSTEM_PROMPT))
                history.forEachIndexed { i, m ->
                    val isLast = i == history.lastIndex
                    turns.add(
                        ChatTurn(
                            m.role,
                            m.content,
                            images = if (isLast) images else emptyList(),
                            audioWav = if (isLast) wavBytes else null,
                        ),
                    )
                }

                val textBuf = StringBuilder()
                val reasonBuf = StringBuilder()
                withContext(Dispatchers.IO) {
                    ChatClient.chat(
                        ServerManager.baseUrlFor(model),
                        turns,
                        model = model,
                        temperature = ChatParams.temperature(),
                        maxTokens = ChatParams.maxTokens(),
                        topP = ChatParams.topP(),
                        topK = ChatParams.topK(),
                        minP = ChatParams.minP(),
                        repeatPenalty = ChatParams.repeatPenalty(),
                        seed = ChatParams.seed(),
                        thinking = ChatParams.thinking(),
                        webSearch = ChatParams.webSearch(),
                        searchMode = ChatParams.searchMode(),
                        searchRounds = ChatParams.searchRounds(),
                        searchResults = ChatParams.searchResults(),
                        onReasoning = { r ->
                            reasonBuf.append(r)
                            updateLast(textBuf.toString(), reasonBuf.toString())
                        },
                        onText = { t ->
                            textBuf.append(t)
                            updateLast(textBuf.toString(), reasonBuf.toString())
                        },
                    )
                }
                val answer = textBuf.toString().trim()
                when {
                    answer.isNotEmpty() -> finishLast(answer, reasonBuf.toString())
                    reasonBuf.isNotEmpty() -> finishLast(reasonBuf.toString(), reasonBuf.toString())
                    else -> finishLast("（模型没有返回内容，试试换个模型或到“服务”页看日志）")
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                finishLast(_chat.value.lastOrNull()?.content?.ifBlank { "（已停止生成）" } ?: "（已停止生成）")
                throw e
            } catch (e: Exception) {
                io.locallm.app.engine.AppLog.throwable("chat", e)
                finishLast("⚠️ 推理失败：${e.message ?: e.javaClass.simpleName}")
            } finally {
                _busyChat.value = false
                chatJob = null
            }
        }
    }

    /** 中断正在进行的生成（网络卡住时也能立刻恢复输入） */
    fun stopGenerating() {
        ChatClient.cancel()
        chatJob?.cancel()
        chatJob = null
        _busyChat.value = false
        if (_chat.value.lastOrNull()?.streaming == true) {
            val last = _chat.value.last()
            finishLast(last.content.ifBlank { "（已停止生成）" }, last.reasoning)
        }
    }

    fun toastPublic(msg: String) = toast(msg)

    /** 选择本地音频文件 → 解码为 16k 单声道 WAV */
    fun prepareAudio(uri: Uri, onReady: (File) -> Unit) {
        viewModelScope.launch {
            val f = withContext(Dispatchers.IO) {
                val out = File(getApplication<Application>().cacheDir, "picked_${System.currentTimeMillis()}.wav")
                AudioDecoder.toWav(getApplication(), uri, out)
            }
            if (f == null) toast("无法解析该音频文件") else onReady(f)
        }
    }

    private val _transcribing = MutableStateFlow(false)
    val transcribing: StateFlow<Boolean> = _transcribing.asStateFlow()

    /** 语音转写（需要当前模型支持音频输入，如 Voxtral） */
    fun transcribe(file: File, onResult: (String) -> Unit) {
        if (_busyChat.value || _transcribing.value) return
        viewModelScope.launch {
            _transcribing.value = true
            try {
                if (WhisperManager.available()) {
                    val text = withContext(Dispatchers.IO) { WhisperManager.transcribe(file) }
                    if (text.isBlank()) toast("没有识别到内容") else onResult(text)
                    return@launch
                }
                if (!ensureServer()) {
                    toast("本地服务未就绪，请到“服务”页查看日志")
                    return@launch
                }
                val text = withContext(Dispatchers.IO) {
                    ChatClient.transcribe(ServerManager.baseUrl, file.readBytes())
                }
                if (text.isBlank()) toast("没有识别到内容") else onResult(text)
            } catch (e: Exception) {
                toast("转写失败：${e.message ?: "当前模型可能不支持音频"}")
            } finally {
                _transcribing.value = false
            }
        }
    }

    private fun encodeImage(uri: Uri): String? {
        return try {
            val cr = getApplication<Application>().contentResolver
            // 先只读尺寸再按需降采样，避免直接 decode 原图把内存打爆（多选大图时最容易 400/OOM）
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                toast("图片读取失败")
                return null
            }
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1600) sample *= 2
            val src = cr.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: run { toast("图片读取失败"); return null }
            val max = 896
            val scale = minOf(1f, max.toFloat() / maxOf(src.width, src.height))
            val bmp: Bitmap = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    src,
                    (src.width * scale).toInt().coerceAtLeast(1),
                    (src.height * scale).toInt().coerceAtLeast(1),
                    true,
                )
            } else src
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        } catch (e: Exception) {
            io.locallm.app.engine.AppLog.throwable("image", e)
            toast("图片处理失败：${e.message}")
            null
        }
    }

    // ---------------- 训练 ----------------

    /** 已导入的本地语料文件，训练页直接列出来 */
    private val _corpusFiles = MutableStateFlow<List<File>>(emptyList())
    val corpusFiles: StateFlow<List<File>> = _corpusFiles.asStateFlow()

    /** 训练完成后把新产物并进模型列表，界面不用手动刷新 */
    private var lastTrained: String? = null

    /**
     * 开始训练：本地文件、链接、粘贴文本三种语料可以混用，参数由界面（或 /v1/train 接口）给。
     */
    fun startTraining(
        rawUrls: String,
        options: TrainOptions,
        files: List<File> = emptyList(),
        pasteText: String = "",
        baseModel: File? = null,
    ) {
        val base = baseModel ?: _active.value ?: run {
            toast("请先选择一个基座模型")
            return
        }
        if (!ModelStore.isChatModel(base)) {
            toast("${base.name} 不是对话模型，不能作为训练基座")
            return
        }
        val urls = rawUrls.split('\n', ',', ' ')
            .map { it.trim() }
            .filter { it.startsWith("http://") || it.startsWith("https://") }
            .distinct()
        if (urls.isEmpty() && files.isEmpty() && pasteText.length < 40) {
            toast("请添加本地语料文件、http(s) 链接，或粘贴一段正文")
            return
        }
        ServerManager.stopAll()
        EngineService.stop(getApplication())
        if (!TrainManager.start(base, urls, files, pasteText, options)) {
            toast("已有训练在跑，先停止再开始")
        }
    }

    /** 导入本地语料文件（txt / md / json / csv 等文本）到 <files>/datasets/upload */
    fun importCorpus(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val out = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri ->
                    runCatching {
                        val name = queryName(uri) ?: "corpus-${System.currentTimeMillis()}.txt"
                        val target = File(TrainManager.corpusDir(), name)
                        App.ctx.contentResolver.openInputStream(uri).use { input ->
                            requireNotNull(input) { "无法读取所选文件" }
                            target.outputStream().use { o -> input.copyTo(o) }
                        }
                        target
                    }.onFailure { toast("导入失败：${it.message}") }.getOrNull()
                }
            }
            _corpusFiles.value = _corpusFiles.value + out
            toast(if (out.isEmpty()) "没有可用的文本文件" else "已添加 ${out.size} 个语料文件")
        }
    }

    /** 清空已导入的语料文件（连副本一起删掉，避免占存储） */
    fun clearCorpus() {
        _corpusFiles.value.forEach { runCatching { it.delete() } }
        _corpusFiles.value = emptyList()
    }

    private fun queryName(uri: Uri): String? =
        App.ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@use null
            val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (idx < 0) null else c.getString(idx)
        }

    fun cancelTraining() = TrainManager.cancel()

    fun toast(msg: String) {
        _notice.value = msg
        viewModelScope.launch {
            delay(4000)
            if (_notice.value == msg) _notice.value = null
        }
    }

    companion object {
        const val SYSTEM_PROMPT = "你是运行在手机本地的 AI 助手，回答简洁、准确，优先使用中文。"
    }
}
