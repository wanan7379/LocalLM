package io.locallm.app.engine

import io.locallm.app.App
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 用 llama-server 在 127.0.0.1 上起一个 OpenAI 兼容的 HTTP 服务。
 * 支持 /v1/chat/completions、/v1/completions、/v1/models、/v1/embeddings 等。
 */
object ServerManager {

    enum class Phase { STOPPED, STARTING, RUNNING, ERROR }

    data class State(
        val phase: Phase = Phase.STOPPED,
        val port: Int = 8080,
        val modelName: String? = null,
        val message: String? = null,
        val lan: Boolean = false,
        val hasKey: Boolean = false,
        val lanUrl: String? = null,
    ) {
        val running: Boolean get() = phase == Phase.RUNNING
    }

    private const val PREF = "server"

    /** 对外提供的 API Key，留空表示不鉴权 */
    fun apiKey(): String =
        App.ctx.getSharedPreferences(PREF, 0).getString("api_key", "") ?: ""

    fun setApiKey(key: String) {
        App.ctx.getSharedPreferences(PREF, 0).edit().putString("api_key", key).apply()
    }

    fun lanEnabled(): Boolean = App.ctx.getSharedPreferences(PREF, 0).getBoolean("lan", false)

    fun setLan(enabled: Boolean) {
        App.ctx.getSharedPreferences(PREF, 0).edit().putBoolean("lan", enabled).apply()
    }

    /** 局域网 IPv4 地址（Wi-Fi / 热点） */
    fun lanIp(): String? = try {
        java.net.NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<java.net.Inet4Address>()
            .firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }
            ?.hostAddress
    } catch (_: Exception) {
        null
    }

    /** 生成一个 sk- 前缀的随机密钥 */
    fun generateKey(): String {
        val bytes = ByteArray(24)
        java.security.SecureRandom().nextBytes(bytes)
        return "sk-" + android.util.Base64.encodeToString(
            bytes,
            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING,
        )
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val _log = MutableStateFlow("")
    val log: StateFlow<String> = _log.asStateFlow()

    private val runner = ProcRunner("llama-server")

    private val http = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .build()

    val baseUrl: String get() = "http://127.0.0.1:${_state.value.port}/v1"

    fun start(model: File, ctxSize: Int = 2048, threads: Int = defaultThreads(), mmproj: File? = null) {
        if (_state.value.phase == Phase.STARTING || _state.value.phase == Phase.RUNNING) return
        val port = 8080
        val key = apiKey().trim()
        val lan = lanEnabled()
        _log.value = ""
        _state.value = State(
            phase = Phase.STARTING,
            port = port,
            modelName = model.name,
            message = "模型加载中…",
            lan = lan,
            hasKey = key.isNotEmpty(),
            lanUrl = if (lan) lanIp()?.let { "http://$it:$port/v1" } else null,
        )

        val args = buildList {
            add("-m"); add(model.absolutePath)
            mmproj?.let { add("--mmproj"); add(it.absolutePath) }
            add("--host"); add(if (lan) "0.0.0.0" else "127.0.0.1")
            add("--port"); add(port.toString())
            if (key.isNotEmpty()) {
                add("--api-key"); add(key)
            }
            add("-c"); add(ctxSize.toString())
            add("-t"); add(threads.toString())
            add("-ngl"); add("0")
            add("--jinja")
            add("--no-warmup")
        }
        val logFile = File(App.ctx.filesDir, "logs/server.log")

        runner.start(NativeBin.server(), args, logFile, onLine = { line ->
            appendLog(line)
        }, onExit = { code ->
            if (_state.value.phase != Phase.STOPPED) {
                _state.update {
                    it.copy(
                        phase = if (code == 0) Phase.STOPPED else Phase.ERROR,
                        message = if (code == 0) "服务已退出" else "服务异常退出 ($code)",
                    )
                }
            }
        })

        Thread({
            val deadline = System.currentTimeMillis() + 180_000
            while (System.currentTimeMillis() < deadline) {
                if (!runner.running) return@Thread
                if (probe(port)) {
                    _state.update { it.copy(phase = Phase.RUNNING, message = null) }
                    return@Thread
                }
                Thread.sleep(700)
            }
            _state.update { it.copy(phase = Phase.ERROR, message = "启动超时，请查看日志") }
        }, "server-ready").apply { isDaemon = true }.start()
    }

    fun stop() {
        runner.stop()
        _state.update { it.copy(phase = Phase.STOPPED, message = null) }
    }

    private fun probe(port: Int): Boolean = try {
        val req = Request.Builder().url("http://127.0.0.1:$port/health").build()
        http.newCall(req).execute().use { it.isSuccessful }
    } catch (_: Exception) {
        false
    }

    private fun appendLog(line: String) {
        val next = _log.value + line + "\n"
        _log.value = if (next.length > 24_000) next.takeLast(24_000) else next
    }

    fun defaultThreads(): Int {
        val n = Runtime.getRuntime().availableProcessors()
        return n.coerceIn(2, 6)
    }
}
