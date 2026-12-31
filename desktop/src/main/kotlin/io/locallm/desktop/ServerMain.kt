package io.locallm.desktop

import java.io.File

/**
 * 无界面服务入口：给 Docker / Kubernetes 用。
 *
 * 环境变量：
 * - LOCALLM_PORT      网关端口，默认 8080
 * - LOCALLM_MODELS    模型列表，支持 "别名=文件.gguf" 或文件名，逗号/换行分隔；留空表示 models 目录下全部
 * - LOCALLM_GPU       1 = 优先 CUDA / Vulkan，失败自动回退 CPU
 * - LOCALLM_CTX       上下文长度，默认 4096
 * - LOCALLM_API_KEY   非空则校验 Authorization（/v1/models 与 /health 除外）
 * - LOCALLM_HOME      数据目录（模型 / 日志），由 -Dlocallm.home 决定，默认 ~/.local/share/locallm
 *
 * 启动：java -Djava.awt.headless=true -cp LocalLM.jar io.locallm.desktop.ServerMain
 */
object ServerMain {

    @JvmStatic
    fun main(args: Array<String>) {
        System.setProperty("java.awt.headless", "true")
        val port = System.getenv("LOCALLM_PORT")?.toIntOrNull() ?: 8080
        val key = System.getenv("LOCALLM_API_KEY").orEmpty().trim()
        val gpu = System.getenv("LOCALLM_GPU") == "1"
        val specs = System.getenv("LOCALLM_MODELS").orEmpty()

        MultiServer.lan = true
        MultiServer.apiKey = key
        MultiServer.ctx = System.getenv("LOCALLM_CTX")?.toIntOrNull()?.coerceIn(512, 262144) ?: 4096

        val models = resolveModels(specs)
        println("[LocalLM] data=${Engine.root} models=${Engine.modelsDir} gateway=$port gpu=$gpu ctx=${MultiServer.ctx} auth=${key.isNotBlank()}")
        if (models.isEmpty()) {
            println("[LocalLM] 没有找到模型：把 *.gguf 放进 ${Engine.modelsDir}，或用 LOCALLM_MODELS 指定")
        }
        models.forEach { (alias, file) ->
            MultiServer.add(file, gpu, null, port, alias)
            println("[LocalLM] 启动 ${file.name}${if (alias != null) " (as $alias)" else ""}")
        }
        if (gpu) println("[LocalLM] GPU 后端：${Engine.gpuBackend()}")

        DesktopGateway.enabled = true
        DesktopGateway.port = port
        DesktopGateway.start(port)
        if (DesktopGateway.running) {
            println("[LocalLM] 聚合入口 http://0.0.0.0:$port/v1 （容器内网卡）")
        } else {
            println("[LocalLM] 网关启动失败：${DesktopGateway.error}")
        }

        Runtime.getRuntime().addShutdownHook(Thread {
            println("[LocalLM] 收到退出信号，停止实例…")
            MultiServer.shutdown()
        })
        // 主线程挂起，由 JVM 关闭钩子处理 SIGTERM
        Thread.currentThread().join()
    }

    /** "别名=文件.gguf,文件2.gguf"；留空则扫描 models 目录下所有非 mmproj 的 gguf */
    private fun resolveModels(specs: String): List<Pair<String?, File>> {
        if (specs.isBlank()) {
            return Engine.modelsDir.listFiles { f ->
                f.isFile && f.name.endsWith(".gguf", true) && !f.name.startsWith("mmproj-", true)
            }?.sortedBy { it.name }?.map { Pair(null, it) } ?: emptyList()
        }
        val out = mutableListOf<Pair<String?, File>>()
        specs.split(',', '\n', ';').map { it.trim() }.filter { it.isNotEmpty() }.forEach { item ->
            val eq = item.indexOf('=')
            val alias = if (eq > 0) item.substring(0, eq).trim().takeIf { it.isNotEmpty() } else null
            val name = if (eq > 0) item.substring(eq + 1).trim() else item
            val direct = File(name)
            val resolved = if (direct.isAbsolute) {
                direct.takeIf { it.exists() }
            } else {
                Engine.modelsDir.listFiles { m -> m.isFile && m.name == name }?.firstOrNull()
            }
            if (resolved != null) out.add(Pair(alias, resolved)) else println("[LocalLM] 跳过不存在的模型：$name")
        }
        return out
    }
}
