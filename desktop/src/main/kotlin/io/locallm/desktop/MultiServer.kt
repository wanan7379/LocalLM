package io.locallm.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.TimeUnit

/**
 * 桌面端多实例管理：每个实例一个 llama-server 进程 + 独立端口/GPU/日志。
 * 与 Android 的 ServerManager 行为对齐（端口从 8081 起、线程按实例数均分、GPU 失败回退 CPU）。
 */
object MultiServer {

    class Instance(
        val id: Long,
        val model: File,
        val alias: String,
        val port: Int,
    ) {
        var gpu by mutableStateOf(false)
        var vision: Boolean = false
        var phase by mutableStateOf("启动中")
        var proc: Process? = null
        var stopping = false
        val log = mutableStateListOf<String>()
    }

    val instances = mutableStateListOf<Instance>()

    var lan by mutableStateOf(false)
    var apiKey by mutableStateOf("")
    /** 上下文长度：桌面默认 4096，容器可用 LOCALLM_CTX 调整 */
    var ctx: Int = 4096

    private var seq = 0L

    val anyRunning: Boolean get() = instances.any { it.phase == "运行中" || it.phase == "启动中" }

    fun running(): List<Instance> = instances.filter { it.phase == "运行中" || it.phase == "启动中" }

    fun uniqueAlias(base: String): String {
        val used = instances.map { it.alias.lowercase() }.toSet()
        if (base.lowercase() !in used) return base
        var i = 2
        while ("$base-$i".lowercase() in used) i++
        return "$base-$i"
    }

    fun freePort(start: Int = 8081, gatewayPort: Int = 8080): Int {
        val used = instances.map { it.port }.toSet()
        var p = start
        while (p < 65535) {
            if (p != gatewayPort && p !in used && !busy(p)) return p
            p++
        }
        return start
    }

    private fun busy(port: Int): Boolean = try {
        ServerSocket().use { it.bind(java.net.InetSocketAddress("127.0.0.1", port)) }
        false
    } catch (_: Exception) {
        true
    }

    fun resolve(name: String): Instance? {
        if (name.isBlank()) return null
        val n = name.lowercase()
        return instances.firstOrNull { it.alias.lowercase() == n }
            ?: instances.firstOrNull { it.alias.lowercase().removeSuffix("-2") == n }
    }

    @Synchronized
    fun add(model: File, gpu: Boolean, port: Int? = null, gatewayPort: Int = 8080, alias: String? = null): Instance {
        val name = alias?.takeIf { it.isNotBlank() } ?: Engine.shortName(model)
        val finalAlias = uniqueAlias(name)
        val p = port ?: freePort(gatewayPort = gatewayPort)
        val inst = Instance(++seq, model, finalAlias, p).apply { this.gpu = gpu }
        instances.add(inst)
        start(inst)
        return inst
    }

    private fun threads(): Int {
        val n = instances.count { it.phase != "已停止" && it.phase != "异常" }.coerceAtLeast(1)
        return (Runtime.getRuntime().availableProcessors() / n).coerceIn(2, 6)
    }

    /** 训练/量化用的默认线程数：不受实例数影响，最多 8 */
    fun defaultThreads(): Int =
        (Runtime.getRuntime().availableProcessors() - 1).coerceIn(2, 8)

    private fun start(inst: Instance) {
        val exe = Engine.serverBin(inst.gpu)
        if (!exe.exists()) {
            inst.phase = "异常(无二进制)"
            inst.log.add("找不到 ${exe.absolutePath}")
            return
        }
        val mmproj = mmprojFor(inst.model)
        inst.vision = mmproj != null
        val args = buildList {
            add(exe.absolutePath)
            add("--model"); add(inst.model.absolutePath)
            mmproj?.let { add("--mmproj"); add(it.absolutePath) }
            add("--alias"); add(inst.alias)
            add("--host"); add(if (lan) "0.0.0.0" else "127.0.0.1")
            add("--port"); add(inst.port.toString())
            if (apiKey.isNotBlank() && lan) { add("--api-key"); add(apiKey) }
            add("--ctx-size"); add(ctx.toString())
            add("--threads"); add(threads().toString())
            add("-ngl"); add(if (inst.gpu) "99" else "0")
            add("--jinja")
        }
        Engine.appLog("I", "启动实例 ${inst.alias}:${inst.port} gpu=${inst.gpu}")
        inst.log.add("启动：${args.joinToString(" ")}")
        val p = try {
            ProcessBuilder(args).directory(Engine.root).redirectErrorStream(true).start()
        } catch (e: Exception) {
            inst.phase = "异常"
            inst.log.add("启动失败：${e.message}")
            return
        }
        inst.proc = p
        inst.phase = "启动中"
        Thread {
            val file = File(Engine.logsDir, "server-${inst.port}.log")
            runCatching { file.writeText("") }
            p.inputStream.bufferedReader().forEachLine { line ->
                runCatching { file.appendText(line + "\n") }
                inst.log.add(line)
                while (inst.log.size > 400) inst.log.removeAt(0)
            }
            val code = p.waitFor()
            inst.proc = null
            Engine.appLog(if (code == 0) "I" else "E", "${inst.alias}:${inst.port} 退出码 $code")
            if (!inst.stopping && inst.gpu && code != 0) {
                Engine.appLog("E", "${inst.alias} GPU 初始化失败，回退 CPU 重试")
                inst.log.add("GPU 初始化失败，回退 CPU 重试")
                inst.gpu = false
                start(inst)
            } else {
                inst.phase = "已停止"
            }
        }.apply { isDaemon = true }.start()

        Thread {
            val deadline = System.currentTimeMillis() + 90_000
            while (System.currentTimeMillis() < deadline) {
                if (inst.phase == "启动中" && healthy(inst.port)) {
                    inst.phase = "运行中"
                    return@Thread
                }
                if (inst.proc == null) return@Thread
                Thread.sleep(700)
            }
            if (inst.phase == "启动中") inst.phase = "启动超时"
        }.apply { isDaemon = true }.start()
    }

    fun healthy(port: Int): Boolean = Engine.httpOk("http://127.0.0.1:$port/health")

    /**
     * 视觉投影文件：按模型名配对（`mmproj-SmolVLM2-2.2B-Instruct-*.gguf` 配 `SmolVLM2-2.2B-Instruct-*.gguf`），
     * 名字对不上时只有「目录里只有一个对话模型」才回退使用唯一一个 mmproj，
     * 否则多实例时会把视觉投影错配给纯文本模型，然后连图片一起发过去。
     */
    private fun mmprojFor(model: File): File? {
        val all = Engine.modelsDir.listFiles { f ->
            f.isFile && f.name.startsWith("mmproj-") && f.name.endsWith(".gguf", true)
        }?.sortedBy { it.name } ?: return null
        if (all.isEmpty()) return null
        val stem = model.name.removeSuffix(".gguf").removeSuffix(".GGUF").lowercase()
        return all.firstOrNull { f ->
            val tag = f.name.removePrefix("mmproj-").removeSuffix(".gguf").lowercase()
            stem.startsWith(tag) || tag.startsWith(stem)
        } ?: all.singleOrNull()?.takeIf { Engine.models().size <= 1 }
    }

    /** 这个模型配了 mmproj 才算能看图（模型页展示用） */
    fun hasVision(model: File): Boolean = mmprojFor(model) != null

    @Synchronized
    fun stop(inst: Instance) {
        inst.stopping = true
        inst.proc?.let { p ->
            try {
                p.destroy()
                if (!p.waitFor(3, TimeUnit.SECONDS)) p.destroyForcibly()
            } catch (_: Exception) {
            }
        }
        inst.proc = null
        inst.phase = "已停止"
    }

    fun stopAll() {
        instances.toList().forEach { stop(it) }
    }

    fun startAll() {
        instances.filter { it.phase == "已停止" || it.phase == "异常" || it.phase == "启动超时" }
            .forEach { start(it) }
    }

    fun remove(inst: Instance) {
        stop(inst)
        instances.remove(inst)
    }

    fun shutdown() {
        stopAll()
        DesktopGateway.stop()
        Tunnel.shutdown()
    }
}
