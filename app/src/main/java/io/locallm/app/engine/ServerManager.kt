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

    /** alias 要在网关里唯一，否则 /v1/chat/completions 按名字路由会串台 */
    private fun uniqueAlias(base: String): String {
        val used = _instances.value.map { it.alias }.toSet()
        if (base !in used) return base
        var i = 2
        while ("$base-$i" in used) i++
        return "$base-$i"
    }

    private val _instances = MutableStateFlow<List<Instance>>(emptyList())
    val instances: StateFlow<List<Instance>> = _instances.asStateFlow()

    val anyRunning: Boolean get() = _instances.value.any { it.phase != Phase.STOPPED }

    /** 对话默认用第一个运行中的实例，没有则用第一个实例 */
    fun primary(): Instance? =
        _instances.value.firstOrNull { it.running } ?: _instances.value.firstOrNull()

    /**
     * 对外地址：网关开着就用网关（所有实例的模型都在这里），否则退回第一个实例。
     * 这样 App 内对话和外部客户端走的是同一个入口。
     */
    val baseUrl: String
        get() = when {
            Gateway.running && anyRunning -> "http://127.0.0.1:${Gateway.port()}/v1"
            else -> primary()?.baseUrl ?: "http://127.0.0.1:${Gateway.DEFAULT_PORT}/v1"
        }

    /** 对话用的模型名：默认实例的 alias，网关据此路由 */
    fun chatModel(): String = primary()?.alias ?: "local"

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
        // 网关占用的端口不能分配给实例，否则 /v1/models 聚合会被实例顶掉
        while (taken.contains(p) || p == Gateway.port()) p++
        val inst = Instance(
            id = "${model.name}-$p",
            model = model,
            alias = uniqueAlias(shortName(model)),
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

    fun start(id: String, ctxSize: Int = 2048, threads: Int = threadsFor()) {
        val inst = _instances.value.firstOrNull { it.id == id } ?: return
        if (inst.phase == Phase.STARTING || inst.phase == Phase.RUNNING) return
        val key = apiKey().trim()
        val lan = lanEnabled()
        logs[id] = StringBuilder()
        update(id, phase = Phase.STARTING, message = "加载中…")
        // 有实例要跑就顺手把统一入口拉起来，多个实例的模型就能被一起列出来
        Gateway.sync()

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
        // 全停了就没必要继续占着统一入口
        if (!anyRunning) Gateway.stop()
    }

    /** 兼容旧调用：启动一个默认实例 */
    fun start(model: File, ctxSize: Int = 2048, threads: Int = threadsFor(), mmproj: File? = null) {
        val exists = _instances.value.firstOrNull { it.model == model }
        val inst = exists ?: add(model, Gateway.port() + 1, false)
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

    /**
     * 单个实例的线程数：按当前实例数分摊总核数。
     * 以前每个实例都抢 cores 个线程，开两个以上就互相踩，表现就是“连上了但非常卡”。
     */
    fun threadsFor(): Int {
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val busy = _instances.value.count { it.phase == Phase.RUNNING || it.phase == Phase.STARTING } + 1
        return (cores / busy).coerceIn(1, 6)
    }
}
