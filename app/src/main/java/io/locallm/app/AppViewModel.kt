package io.locallm.app

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.locallm.app.engine.ChatClient
import io.locallm.app.engine.GgufMeta
import io.locallm.app.engine.ModelInfo
import io.locallm.app.engine.ModelStore
import io.locallm.app.engine.ServerManager
import io.locallm.app.train.TrainManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class AppViewModel(app: Application) : AndroidViewModel(app) {

    data class ChatMsg(val role: String, val content: String, val streaming: Boolean = false)

    data class DeviceInfo(
        val cores: Int = 0,
        val totalGb: Double = 0.0,
        val availGb: Double = 0.0,
    )

    private val _device = MutableStateFlow(DeviceInfo())
    val device: StateFlow<DeviceInfo> = _device.asStateFlow()

    private val _models = MutableStateFlow<List<ModelInfo>>(emptyList())
    val models: StateFlow<List<ModelInfo>> = _models.asStateFlow()

    private val _metas = MutableStateFlow<Map<String, GgufMeta>>(emptyMap())
    val metas: StateFlow<Map<String, GgufMeta>> = _metas.asStateFlow()

    private val _active = MutableStateFlow<File?>(null)
    val active: StateFlow<File?> = _active.asStateFlow()

    private val _chat = MutableStateFlow<List<ChatMsg>>(emptyList())
    val chat: StateFlow<List<ChatMsg>> = _chat.asStateFlow()

    private val _busyChat = MutableStateFlow(false)
    val busyChat: StateFlow<Boolean> = _busyChat.asStateFlow()

    private val _download = MutableStateFlow<String?>(null)
    val download: StateFlow<String?> = _download.asStateFlow()

    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    val server = ServerManager.state
    val serverLog = ServerManager.log
    val train = TrainManager.state

    init {
        refreshDevice()
        refreshModels()
        _active.value = ModelStore.active()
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

    fun downloadModel(url: String) {
        if (url.isBlank()) return
        viewModelScope.launch {
            try {
                _download.value = "下载中…"
                val f = withContext(Dispatchers.IO) {
                    ModelStore.download(url) { got, total ->
                        _download.value = if (total > 0) {
                            "下载中 ${got * 100 / total}%  (${got / 1024 / 1024}/${total / 1024 / 1024} MB)"
                        } else {
                            "下载中 ${got / 1024 / 1024} MB"
                        }
                    }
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

    fun useModel(file: File) {
        ModelStore.setActive(file)
        _active.value = file
        if (server.value.running) {
            ServerManager.stop()
            toast("已切换模型，服务已停止，请重新启动")
        } else {
            toast("已选择 ${file.name}")
        }
    }

    fun deleteModel(file: File) {
        if (server.value.running) ServerManager.stop()
        ModelStore.delete(file)
        refreshModels()
    }

    // ---------------- 服务 ----------------

    fun startServer() {
        val model = _active.value ?: run {
            toast("请先选择或下载一个模型")
            return
        }
        EngineService.start(getApplication())
        ServerManager.start(model)
    }

    fun stopServer() {
        ServerManager.stop()
        EngineService.stop(getApplication())
    }

    private suspend fun ensureServer(): Boolean {
        if (server.value.running) return true
        val model = _active.value ?: return false
        EngineService.start(getApplication())
        ServerManager.start(model)
        var waited = 0
        while (waited < 180_000) {
            when (server.value.phase) {
                ServerManager.Phase.RUNNING -> return true
                ServerManager.Phase.ERROR, ServerManager.Phase.STOPPED -> return false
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

    fun send(text: String) {
        if (text.isBlank() || _busyChat.value) return
        chatJob = viewModelScope.launch {
            _busyChat.value = true
            try {
                if (!ensureServer()) {
                    toast("本地服务未就绪，请到“服务”页查看日志")
                    return@launch
                }
                _chat.update { it + ChatMsg("user", text) }
                _chat.update { it + ChatMsg("assistant", "", true) }

                val history = _chat.value.dropLast(1).takeLast(12).map { it.role to it.content }
                val messages = listOf("system" to SYSTEM_PROMPT) + history
                val sb = StringBuilder()

                withContext(Dispatchers.IO) {
                    ChatClient.chat(ServerManager.baseUrl, messages, onDelta = { d ->
                        sb.append(d)
                        val snapshot = sb.toString()
                        _chat.update { list ->
                            list.mapIndexed { i, m ->
                                if (i == list.lastIndex) m.copy(content = snapshot) else m
                            }
                        }
                    })
                }
                val answer = sb.toString().trim()
                finishLast(if (answer.isEmpty()) "（模型没有返回内容，试试换个模型或到“服务”页看日志）" else answer)
            } catch (e: kotlinx.coroutines.CancellationException) {
                finishLast("（已停止生成）")
                throw e
            } catch (e: Exception) {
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
            finishLast(_chat.value.last().content.ifBlank { "（已停止生成）" })
        }
    }

    private fun finishLast(content: String) {
        _chat.update { list ->
            list.mapIndexed { i, m ->
                if (i == list.lastIndex) m.copy(content = content, streaming = false) else m
            }
        }
    }

    fun clearChat() {
        _chat.value = emptyList()
    }

    // ---------------- 训练 ----------------

    fun startTraining(rawUrls: String, epochs: Int, ctxSize: Int) {
        val base = _active.value ?: run {
            toast("请先选择一个基座模型")
            return
        }
        val urls = rawUrls.split('\n', ',', ' ')
            .map { it.trim() }
            .filter { it.startsWith("http://") || it.startsWith("https://") }
            .distinct()
        if (urls.isEmpty()) {
            toast("请输入至少一个 http(s) 链接")
            return
        }
        ServerManager.stop()
        EngineService.stop(getApplication())
        TrainManager.start(base, urls, epochs, ctxSize)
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
