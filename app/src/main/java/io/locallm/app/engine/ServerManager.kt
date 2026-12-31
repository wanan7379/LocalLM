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
 * 多实例服务管理器：每个模型一个 llama-server 进程，各自端口、各自 GPU 开关。
 * 模型对外名（/v1/models 里的 id）用简化名，通过 --alias 传给 llama-server。
 */
object ServerManager {

    enum class Phase { STOPPED, STARTING, RUNNING, ERROR }

    data class Instance(
        val id: String,
        val model: File,
        val alias: String,
        val port: Int,
        val gpu: Boolean,
        val phase: Phase = Phase.STOPPED,
        val message: String? = null,
        val log: String = "",
    ) {
        val running: Boolean get() = phase == Phase.RUNNING
        val baseUrl: String get() = "http://127.0.0.1:$port/v1"
    }

    private const val PREF = "server"

    fun apiKey(): String =
        App.ctx.getSharedPreferences(PREF, 0).getString("api_key", "") ?: ""

    fun setApiKey(key: String) {
        App.ctx.getSharedPreferences(PREF, 0).edit().putString("api_key", key).apply()
    }

    fun lanEnabled(): Boolean = App.ctx.getSharedPreferences(PREF, 0).getBoolean("lan", false)

    fun setLan(enabled: Boolean) {
        App.ctx.getSharedPreferences(PREF, 0).edit().putBoolean("lan", enabled).apply()
    }

    fun lanIp(): String? = try {
        java.net.NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<java.net.Inet4Address>()
            .firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }
            ?.hostAddress
    } catch (_: Exception) {
        null
    }

    fun generateKey(): String {
        val bytes = ByteArray(24)
        java.security.SecureRandom().nextBytes(bytes)
        return "sk-" + android.util.Base64.encodeToString(
            bytes,
            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING,
        )
    }

    /** 简化模型名：去掉量化后缀与 .gguf，供 --alias 与界面显示 */
    fun shortName(file: File): String {
        val base = file.name.removeSuffix(".gguf")
        val drop = Regex("^(q[0-9].*|f16|f32|bf16|iq[0-9].*|ud-.*|q8_0|q4_k_m|q5_k_m|q6_k)$", RegexOption.IGNORE_CASE)
        val parts = base.split('-').filter { it.isNotBlank() && !drop.matches(it) }
        val name = parts.joinToString("-").lowercase()
        return name.take(32).ifBlank { base.lowercase().take(32) }
    }

    private val _instances = MutableStateFlow<List<Instance>>(emptyList())
    val instances: StateFlow<List<Instance>> = _instances.asStateFlow()

    val anyRunning: Boolean get() = _instances.value.any { it.phase != Phase.STOPPED }

    /** 对话默认用第一个运行中的实例，没有则用第一个实例 */
    fun primary(): Instance? =
        _instances.value.firstOrNull { it.running } ?: _instances.value.firstOrNull()

    /** 兼容旧调用：默认实例的地址 */
    val baseUrl: String get() = primary()?.baseUrl ?: "http://127.0.0.1:8080/v1"

    private val runners = HashMap<String, ProcRunner>()
    private val logs = HashMap<String, StringBuilder>()

    private val http = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .build()

    /** GPU 后端是否可用（Vulkan / CUDA 编进二进制才有） */
    @Volatile
    private var gpuProbe: Boolean? = null

    fun gpuAvailable(): Boolean {
        gpuProbe?.let { return it }
        val ok = try {
            val p = ProcessBuilder(NativeBin.server().absolutePath, "--list-devices")
                .redirectErrorStream(true)
                .start()
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor()
            out.contains("Vulkan", true) || out.contains("CUDA", true)
        } catch (_: Exception) {
            false
        }
        gpuProbe = ok
        return ok
    }

    fun add(model: File, port: Int, gpu: Boolean): Instance {
        val taken = _instances.value.map { it.port }.toSet()
        var p = port
        while (taken.contains(p)) p++
        val inst = Instance(
            id = "${model.name}-$p",
            model = model,
            alias = shortName(model),
            port = p,
            gpu = gpu,
        )
        _instances.update { it + inst }
        return inst
    }

    fun remove(id: String) {
        stop(id)
        _instances.update { list -> list.filterNot { it.id == id } }
        runners.remove(id)
        logs.remove(id)
    }

    fun start(id: String, ctxSize: Int = 2048, threads: Int = defaultThreads()) {
        val inst = _instances.value.firstOrNull { it.id == id } ?: return
        if (inst.phase == Phase.STARTING || inst.phase == Phase.RUNNING) return
        val key = apiKey().trim()
        val lan = lanEnabled()
        logs[id] = StringBuilder()
        update(id, phase = Phase.STARTING, message = "加载中…")

        val args = buildList {
            add("-m"); add(inst.model.absolutePath)
            ModelStore.mmprojFor(inst.model)?.let { add("--mmproj"); add(it.absolutePath) }
            add("--alias"); add(inst.alias)
            add("--host"); add(if (lan) "0.0.0.0" else "127.0.0.1")
            add("--port"); add(inst.port.toString())
            if (key.isNotEmpty()) { add("--api-key"); add(key) }
            add("-c"); add(ctxSize.toString())
            add("-t"); add(threads.toString())
            add("-ngl"); add(if (inst.gpu) "99" else "0")
            add("--jinja")
            add("--no-warmup")
        }
        val logFile = File(App.ctx.filesDir, "logs/server-${inst.port}.log")
        val runner = ProcRunner("llama-server-${inst.port}")
        runners[id] = runner
        runner.start(NativeBin.server(), args, logFile, onLine = { line ->
            val sb = logs[id] ?: StringBuilder()
            sb.append(line).append('\n')
            if (sb.length > 20_000) sb.delete(0, sb.length - 20_000)
            logs[id] = sb
        }, onExit = { code ->
            update(
                id,
                phase = if (code == 0) Phase.STOPPED else Phase.ERROR,
                message = if (code == 0) "已停止" else "异常退出 ($code)",
            )
        })

        Thread({
            val deadline = System.currentTimeMillis() + 180_000
            while (System.currentTimeMillis() < deadline) {
                if (!runner.running) return@Thread
                if (probe(inst.port)) {
                    update(id, phase = Phase.RUNNING, message = null)
                    return@Thread
                }
                Thread.sleep(700)
            }
            update(id, phase = Phase.ERROR, message = "启动超时，请看日志")
        }, "ready-${inst.port}").apply { isDaemon = true }.start()
    }

    fun stop(id: String) {
        runners.remove(id)?.stop()
        update(id, phase = Phase.STOPPED, message = null)
    }

    /** 兼容旧调用：启动一个默认实例 */
    fun start(model: File, ctxSize: Int = 2048, threads: Int = defaultThreads(), mmproj: File? = null) {
        val exists = _instances.value.firstOrNull { it.model == model }
        val inst = exists ?: add(model, 8080, false)
        start(inst.id, ctxSize, threads)
    }

    fun stopAll() {
        runners.keys.toList().forEach { stop(it) }
    }

    fun stopLegacy() = stopAll()

    fun logOf(id: String): String = logs[id]?.toString() ?: ""

    private fun update(
        id: String,
        phase: Phase? = null,
        message: String? = null,
    ) {
        _instances.update { list ->
            list.map {
                if (it.id == id) it.copy(
                    phase = phase ?: it.phase,
                    message = message,
                ) else it
            }
        }
    }

    private fun probe(port: Int): Boolean = try {
        val req = Request.Builder().url("http://127.0.0.1:$port/health").build()
        http.newCall(req).execute().use { it.isSuccessful }
    } catch (_: Exception) {
        false
    }

    fun defaultThreads(): Int {
        val n = Runtime.getRuntime().availableProcessors()
        return n.coerceIn(2, 6)
    }
}
