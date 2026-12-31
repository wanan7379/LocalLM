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
        /** 已经因 GPU 失败回退过一次，避免死循环 */
        val retriedCpu: Boolean = false,
    ) {
        val running: Boolean get() = phase == Phase.RUNNING
        val baseUrl: String get() = "http://127.0.0.1:$port/v1"
        /** 带 mmproj 的视觉模型才能收图片 */
        val vision: Boolean get() = ModelStore.mmprojFor(model) != null
    }

    private const val PREF = "server"

    fun apiKey(): String =
        App.ctx.getSharedPreferences(PREF, 0).getString("api_key", "") ?: ""

    fun setApiKey(key: String) {
        App.ctx.getSharedPreferences(PREF, 0).edit().putString("api_key", key).apply()
    }

    fun lanEnabled(): Boolean = App.ctx.getSharedPreferences(PREF, 0).getBoolean("lan", false)

    /** 联网搜索开关：开启后对话请求带 web_search=true，由网关执行搜索并注入上下文 */
    fun webSearch(): Boolean = App.ctx.getSharedPreferences(PREF, 0).getBoolean("web_search", false)

    fun setWebSearch(value: Boolean) {
        App.ctx.getSharedPreferences(PREF, 0).edit().putBoolean("web_search", value).apply()
    }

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

    /**
     * 指定模型的地址：网关不可用时不能一律退到「第一个实例」，
     * 否则用户选了第二个模型，请求仍被第一个实例接走（表现就是聚合接口只有第一个模型能用）。
     */
    fun baseUrlFor(model: String): String {
        if (Gateway.running && anyRunning) return "http://127.0.0.1:${Gateway.port()}/v1"
        val inst = resolve(model) ?: primary()
        return inst?.baseUrl ?: "http://127.0.0.1:${Gateway.DEFAULT_PORT}/v1"
    }

    /** 归一化模型名：大小写、空格、下划线、量化后缀都可能不一样 */
    private fun norm(s: String): String = s.trim().lowercase()
        .removeSuffix(".gguf")
        .replace('_', '-')

    /** 把 `foo-2` 这类去重后缀也认成 `foo`，但别把 `qwen2.5` 误拆 */
    private fun stripSuffix(s: String): String = s.replace(Regex("-\\d+$"), "")

    /** 按 alias / 文件名找实例；找不到返回 null（不要静默回落） */
    fun resolve(model: String): Instance? {
        val m = norm(model)
        if (m.isEmpty() || m == "local" || m == "auto" || m == "default") return null
        val list = _instances.value
        fun match(i: Instance): Boolean {
            val alias = norm(i.alias)
            val file = norm(i.model.name)
            val plain = norm(i.model.nameWithoutExtension ?: i.model.name)
            return alias == m || file == m || plain == m ||
                stripSuffix(alias) == m || stripSuffix(plain) == m
        }
        return list.firstOrNull { it.running && match(it) } ?: list.firstOrNull { match(it) }
    }

    /** 对话用的模型名：用户在聚合模型列表里选的那一个，没选就退回默认实例 */
    fun chatModel(): String {
        val picked = App.ctx.getSharedPreferences(PREF, 0).getString("chat_model", null)
        val running = _instances.value.filter { it.running }
        picked?.let { p ->
            running.firstOrNull { norm(it.alias) == norm(p) }?.let { return it.alias }
            running.firstOrNull { norm(it.model.name) == norm(p) }?.let { return it.alias }
        }
        return primary()?.alias ?: "local"
    }

    fun setChatModel(alias: String) {
        App.ctx.getSharedPreferences(PREF, 0).edit().putString("chat_model", alias).apply()
    }

    /** 发图片时优先选一个能看图的实例，避免把图片发给纯文本模型报 400 */
    fun visionInstance(): Instance? = _instances.value.firstOrNull { it.running && it.vision }

    private val runners = HashMap<String, ProcRunner>()
    private val logs = HashMap<String, StringBuilder>()
    /** 主动停止的实例，区分“用户停止”和“GPU 启动失败” */
    private val stoppingIds = java.util.Collections.synchronizedSet(HashSet<String>())

    private val http = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .build()

    /** GPU 后端是否可用：要求随包带了 Vulkan 版二进并且设备上真的能枚举出 Vulkan 设备 */
    @Volatile
    private var gpuProbe: Boolean? = null

    fun gpuAvailable(): Boolean {
        gpuProbe?.let { return it }
        val ok = if (android.os.Build.VERSION.SDK_INT < 28) {
            false
        } else {
            try {
                val bin = NativeBin.serverVulkan()
                if (!bin.exists()) {
                    false
                } else {
                    bin.setExecutable(true, false)
                    val p = ProcessBuilder(bin.absolutePath, "--list-devices")
                        .redirectErrorStream(true)
                        .start()
                    val out = p.inputStream.bufferedReader().readText()
                    p.waitFor()
                    out.contains("Vulkan", true) || out.contains("CUDA", true)
                }
            } catch (_: Exception) {
                false
            }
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

    /** GPU 初始化失败时回退 CPU，只回退一次 */
    private fun fallbackToCpu(id: String) {
        _instances.update { list ->
            list.map { if (it.id == id) it.copy(gpu = false, retriedCpu = true) else it }
        }
        start(id)
    }

    fun start(id: String, ctxSize: Int = 2048, threads: Int = threadsFor()) {
        val inst = _instances.value.firstOrNull { it.id == id } ?: return
        if (inst.phase == Phase.STARTING || inst.phase == Phase.RUNNING) return
        stoppingIds.remove(id)
        logs[id] = StringBuilder()
        update(id, phase = Phase.STARTING, message = "加载中…")
        AppLog.info("server", "启动实例 ${inst.alias} · 端口 ${inst.port} · ${if (inst.gpu) "GPU" else "CPU"}")
        // 有实例要跑就顺手把统一入口拉起来，多个实例的模型就能被一起列出来
        Gateway.sync()

        val args = buildList {
            add("-m"); add(inst.model.absolutePath)
            ModelStore.mmprojFor(inst.model)?.let { add("--mmproj"); add(it.absolutePath) }
            add("--alias"); add(inst.alias)
            // 实例只监听回环：局域网访问统一走网关，鉴权也只在网关做，
            // 这样 /v1/models 裸访问也能拿到列表（llama-server 自己的 --api-key 是全局的，没法放行单个路径）
            add("--host"); add("127.0.0.1")
            add("--port"); add(inst.port.toString())
            add("-c"); add(ctxSize.toString())
            add("-t"); add(threads.toString())
            add("-ngl"); add(if (inst.gpu) "99" else "0")
            add("--jinja")
            add("--no-warmup")
        }
        val logFile = File(App.ctx.filesDir, "logs/server-${inst.port}.log")
        val runner = ProcRunner("llama-server-${inst.port}")
        runners[id] = runner
        runner.start(NativeBin.serverFor(inst.gpu), args, logFile, onLine = { line ->
            val sb = logs[id] ?: StringBuilder()
            sb.append(line).append('\n')
            if (sb.length > 20_000) sb.delete(0, sb.length - 20_000)
            logs[id] = sb
            if (line.contains("error", true) || line.contains("failed", true) || line.contains("abort", true)) {
                AppLog.error("server", "[${inst.alias}] $line")
            }
        }, onExit = { code ->
            val cur = _instances.value.firstOrNull { it.id == id }
            val manual = stoppingIds.remove(id)
            when {
                !manual && code != 0 && cur != null && cur.gpu && !cur.retriedCpu -> {
                    AppLog.error("server", "实例 ${inst.alias} GPU 初始化失败（退出码 $code），回退 CPU")
                    update(id, phase = Phase.STOPPED, message = "GPU 初始化失败，回退 CPU 重试")
                    fallbackToCpu(id)
                }
                manual || code == 0 -> {
                    AppLog.info("server", "实例 ${inst.alias} 已停止")
                    update(id, phase = Phase.STOPPED, message = "已停止")
                }
                else -> {
                    AppLog.error("server", "实例 ${inst.alias} 异常退出（退出码 $code）")
                    update(id, phase = Phase.ERROR, message = "异常退出 ($code)")
                }
            }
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
        stoppingIds.add(id)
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
        // 以实例列表为准：即使进程表里已经没有对应 runner（例如异常退出后残留 RUNNING），
        // 也要把状态归零，否则「全部停止」按钮不会变回「全部启动」
        _instances.value.map { it.id }.forEach { stop(it) }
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
