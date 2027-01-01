package io.locallm.desktop

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

data class Turn(val role: String, val content: String)

/** 进程与 HTTP 封装：Windows/Linux/macOS 共用（只换 bin/ 下的可执行文件） */
object Engine {

    val root: File = File(System.getProperty("locallm.home") ?: System.getProperty("user.dir"))
    /** 安装到 /usr 时二进制在只读目录，模型与日志仍写到用户目录 */
    val binDir: File = File(System.getProperty("locallm.bin") ?: File(root, "bin").path).apply { mkdirs() }
    val modelsDir: File = File(root, "models").apply { mkdirs() }
    val logsDir: File = File(root, "logs").apply { mkdirs() }

    val isWin: Boolean = System.getProperty("os.name").lowercase().contains("win")
    val isMac: Boolean = System.getProperty("os.name").lowercase().contains("mac")

    fun bin(name: String): File = File(binDir, if (isWin) "$name.exe" else name)

    /**
     * GPU 二进制优先级：CUDA（NVIDIA 容器）> Vulkan（Linux x64 发行包）> CPU。
     * 打包时把对应后端放到 bin/ 下即可，开关只决定用不用。
     */
    fun serverBin(gpu: Boolean): File {
        if (!gpu) return bin("llama-server")
        val cuda = bin("llama-server-cuda")
        if (cuda.exists()) return cuda
        val vk = bin("llama-server-vulkan")
        if (vk.exists()) return vk
        return bin("llama-server")
    }

    /** 当前 GPU 后端名：cuda / vulkan / cpu，给 `/v1/models` 与日志用 */
    fun gpuBackend(): String = when (serverBin(true).name) {
        bin("llama-server-cuda").name -> "cuda"
        bin("llama-server-vulkan").name -> "vulkan"
        else -> "cpu"
    }

    internal val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    /** GET 一次只关心是否 200，用于实例/网关健康检查 */
    fun httpOk(url: String): Boolean = try {
        http.newCall(Request.Builder().url(url).build()).execute().use { it.isSuccessful }
    } catch (_: Exception) {
        false
    }

    /** GET 文本（联网搜索用），带浏览器 UA */
    fun fetchText(url: String, timeoutSec: Long = 12): String {
        val client = http.newBuilder().readTimeout(timeoutSec, TimeUnit.SECONDS).build()
        val req = Request.Builder().url(url)
            .header("User-Agent", "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/122 Safari/537.36")
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            .build()
        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            resp.body?.string() ?: ""
        }
    }

    var port: Int = 8080
    var apiKey: String = ""

    val baseUrl: String get() = "http://127.0.0.1:$port/v1"

    private var proc: Process? = null

    /** 用户主动停止时不要触发 GPU→CPU 自动回退 */
    @Volatile
    private var stopping = false

    @Volatile
    private var gpuProbe: Boolean? = null

    /** 当前 llama-server 是否带 GPU 后端（Vulkan/CUDA） */
    fun gpuAvailable(): Boolean {
        gpuProbe?.let { return it }
        val exe = serverBin(true).takeIf { it.exists() } ?: bin("llama-server")
        val ok = if (!exe.exists()) {
            false
        } else {
            try {
                val p = ProcessBuilder(exe.absolutePath, "--list-devices")
                    .redirectErrorStream(true)
                    .start()
                val out = p.inputStream.bufferedReader().readText()
                p.waitFor()
                Regex("vulkan|cuda", RegexOption.IGNORE_CASE).containsMatchIn(out)
            } catch (_: Exception) {
                false
            }
        }
        gpuProbe = ok
        return ok
    }

    fun shortName(file: File): String {
        val base = file.name.removeSuffix(".gguf")
        val drop = Regex("^(q[0-9].*|f16|f32|bf16|iq[0-9].*|ud-.*|q8_0|q4_k_m|q5_k_m|q6_k)$", RegexOption.IGNORE_CASE)
        val parts = base.split('-').filter { it.isNotBlank() && !drop.matches(it) }
        return parts.joinToString("-").lowercase().take(32).ifBlank { base.lowercase().take(32) }
    }

    private val quantRe = Regex(
        """(?i)(?:^|[-_.])((?:i?q\d+(?:_[a-z0-9]+)+)|f16|f32|bf16)(?=[-_.]|$)""",
    )
    private val paramsRe = Regex("""(?i)(\d+(?:\.\d+)?)b(?![a-z0-9])""")

    /** 文件名里的量化标签（Q4_K_M / Q8_0 / F16 …），没有返回空串 */
    fun quantOf(name: String): String = quantRe.find(name)?.groupValues?.get(1)?.uppercase() ?: ""

    /** 文件名里的参数量（0.5B / 7B / 1.5B），没有返回空串 */
    fun paramsOf(name: String): String =
        paramsRe.findAll(name).lastOrNull()?.groupValues?.get(1)?.let { "${it}B" } ?: ""

    fun sizeLabel(bytes: Long): String {
        val mb = bytes / 1048576.0
        return if (mb >= 1024) String.format("%.2f GB", mb / 1024) else String.format("%.0f MB", mb)
    }

    /** 只有 F32 全精度权重能直接微调，量化模型只能推理 */
    fun trainableOf(name: String): Boolean = quantOf(name) == "F32"

    /** 视觉投影文件（mmproj-*.gguf）只是附属文件，不能当对话模型 */    fun isChatModel(f: File): Boolean =
        f.name.endsWith(".gguf", ignoreCase = true) && !f.name.startsWith("mmproj-")

    fun models(): List<File> =
        modelsDir.listFiles { f -> f.isFile && isChatModel(f) }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()

    fun whisperModels(): List<File> =
        modelsDir.listFiles { f -> f.isFile && f.name.endsWith(".bin") }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()

    fun startServer(
        model: File,
        mmproj: File? = null,
        ctxSize: Int = 4096,
        threads: Int = Runtime.getRuntime().availableProcessors().coerceIn(2, 12),
        lan: Boolean = false,
        key: String = "",
        alias: String = "",
        gpu: Boolean = false,
        retriedCpu: Boolean = false,
        onLog: (String) -> Unit,
        onExit: (Int) -> Unit,
    ) {
        stopServer()
        stopping = false
        apiKey = key
        val exe = serverBin(gpu)
        if (!exe.exists()) {
            onLog("找不到 ${exe.absolutePath}")
            return
        }
        val args = buildList {
            add(exe.absolutePath)
            add("--model"); add(model.absolutePath)
            mmproj?.let { add("--mmproj"); add(it.absolutePath) }
            if (alias.isNotBlank()) { add("--alias"); add(alias) }
            add("--host"); add(if (lan) "0.0.0.0" else "127.0.0.1")
            add("--port"); add(port.toString())
            // 只有真的要暴露到局域网时才给 llama-server 设 key，
            // 否则本机 /v1/models 也会被拦（llama-server 的 key 是全局的，没法只放行模型列表）
            if (key.isNotBlank() && lan) { add("--api-key"); add(key) }
            add("--ctx-size"); add(ctxSize.toString())
            add("--threads"); add(threads.toString())
            add("-ngl"); add(if (gpu) "99" else "0")
            add("--jinja")
        }
        val pb = ProcessBuilder(args).directory(root).redirectErrorStream(true)
        val logFile = File(logsDir, "server.log")
        runCatching { logFile.writeText("") }
        appLog("I", "启动服务：${args.joinToString(" ")}")
        val p = pb.start()
        proc = p
        Thread {
            p.inputStream.bufferedReader().forEachLine { line ->
                runCatching { logFile.appendText(line + "\n") }
                onLog(line)
            }
            val code = p.waitFor()
            appLog(if (code == 0) "I" else "E", "llama-server 退出码 $code")
            if (!stopping && gpu && code != 0 && !retriedCpu) {
                appLog("E", "GPU 后端初始化失败，回退 CPU 重试")
                onLog("GPU 后端初始化失败，回退 CPU 重试")
                startServer(
                    model = model, mmproj = mmproj, ctxSize = ctxSize, threads = threads,
                    lan = lan, key = key, alias = alias, gpu = false, retriedCpu = true,
                    onLog = onLog, onExit = onExit,
                )
            } else {
                onExit(code)
            }
        }.apply { isDaemon = true }.start()
    }

    fun stopServer() {
        stopping = true
        proc?.let { p ->
            try {
                p.destroy()
                if (!p.waitFor(3, TimeUnit.SECONDS)) p.destroyForcibly()
            } catch (_: Exception) {
            }
        }
        proc = null
    }

    fun healthy(): Boolean = try {
        val req = Request.Builder().url("http://127.0.0.1:$port/health").build()
        http.newCall(req).execute().use { it.isSuccessful }
    } catch (_: Exception) {
        false
    }

    fun download(url: String, dest: File, onProgress: (Long, Long) -> Unit) {
        val req = Request.Builder().url(url).header("User-Agent", "LocalLM/0.6").build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            val total = resp.body?.contentLength() ?: -1
            val part = File(dest.parentFile, dest.name + ".part")
            part.outputStream().use { out ->
                resp.body!!.byteStream().use { input ->
                    val buf = ByteArray(1 shl 20)
                    var got = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        got += n
                        onProgress(got, total)
                    }
                }
            }
            part.renameTo(dest)
        }
    }

    /** 流式对话，块内阻塞；回调在调用线程触发 */
    fun chat(
        turns: List<Turn>,
        model: String = "local",
        url: String = baseUrl,
        temperature: Double = 0.7,
        maxTokens: Int = 768,
        topP: Double = 0.95,
        topK: Int = 40,
        minP: Double = 0.05,
        repeatPenalty: Double = 1.1,
        presencePenalty: Double = 0.0,
        frequencyPenalty: Double = 0.0,
        seed: Int = -1,
        stop: List<String> = emptyList(),
        thinking: Boolean = true,
        webSearch: Boolean = false,
        searchMode: String = "pre",
        searchRounds: Int = 2,
        searchResults: Int = 3,
        onReasoning: (String) -> Unit,
        onText: (String) -> Unit,
        onError: (String) -> Unit,
    ) {
        val msgs = JSONArray()
        turns.forEach { msgs.put(JSONObject().put("role", it.role).put("content", it.content)) }
        val body = JSONObject()
            .put("model", model)
            .put("messages", msgs)
            .put("stream", true)
            .put("temperature", temperature)
            .put("max_tokens", maxTokens)
            .put("top_p", topP)
            .put("top_k", topK)
            .put("min_p", minP)
            .put("repeat_penalty", repeatPenalty)
            .put("presence_penalty", presencePenalty)
            .put("frequency_penalty", frequencyPenalty)
            .apply {
                if (seed >= 0) put("seed", seed)
                if (stop.isNotEmpty()) put("stop", JSONArray(stop))
            }
            // 与 Android 端一致：显式打开模板思考开关，思考内容走 reasoning_content
            .put("chat_template_kwargs", JSONObject().put("enable_thinking", thinking))
            .put("reasoning_format", if (thinking) "deepseek" else "none")
            // 思考时联网补充：网关收到 web_search=true 会先搜索并把结果注入 system 上下文
            .apply {
                if (webSearch) {
                    put("web_search", true)
                    put("web_search_mode", searchMode)
                    put("web_search_rounds", searchRounds)
                    put("web_search_results", searchResults)
                }
            }
            .toString()
        val builder = Request.Builder()
            .url("$url/chat/completions")
            .post(body.toRequestBody("application/json".toMediaType()))
        if (apiKey.isNotBlank()) builder.header("Authorization", "Bearer $apiKey")
        try {
            http.newCall(builder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    onError("HTTP ${resp.code}: ${resp.body?.string()?.take(200)}")
                    return
                }
                val body = resp.body ?: return
                // 有的部署（或中间代理）不按 stream 回，直接给完整 JSON
                if (!resp.header("Content-Type").orEmpty().startsWith("text/event-stream")) {
                    val raw = body.string()
                    val msg = runCatching {
                        JSONObject(raw).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
                    }.getOrNull()
                    if (msg == null) {
                        onError("HTTP ${resp.code}: ${raw.take(200)}")
                        return
                    }
                    PromptContent.text(msg.opt("reasoning_content")).takeIf { it.isNotBlank() }?.let(onReasoning)
                    PromptContent.text(msg.opt("content")).takeIf { it.isNotBlank() }?.let(onText)
                    return
                }
                val reader = body.charStream().buffered()
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isBlank() || line.startsWith(":")) continue
                    if (!line.startsWith("data:")) continue
                    val payload = line.removePrefix("data:").trim()
                    if (payload == "[DONE]") break
                    val obj = runCatching { JSONObject(payload) }.getOrNull() ?: continue
                    val choice = obj.optJSONArray("choices")?.optJSONObject(0) ?: continue
                    // 首包只有 role，没有内容
                    val delta = choice.optJSONObject("delta") ?: choice.optJSONObject("message") ?: continue
                    // content 可能是多模态数组，统一拍平成字符串
                    PromptContent.text(delta.opt("reasoning_content")).takeIf { it.isNotBlank() }
                        ?.let(onReasoning)
                    PromptContent.text(delta.opt("content")).takeIf { it.isNotBlank() }?.let(onText)
                    val finish = choice.opt("finish_reason")
                    if (finish != null && finish != JSONObject.NULL && finish.toString().isNotBlank()) break
                }
            }
        } catch (e: Exception) {
            onError(e.message ?: e.javaClass.simpleName)
        }
    }

    /** whisper 转写（wav），返回文本；stdout 是结果，stderr 是日志，必须分开读 */
    fun transcribe(wav: File, lang: String = "zh"): String {
        val exe = bin("whisper-cli")
        // macOS 包按设计不带 whisper-cli：统一用 Voxtral 这类音频模型转写
        if (isMac || !exe.exists()) {
            return transcribeViaModel(wav)
        }
        val model = whisperModels().firstOrNull() ?: error("未下载 whisper 模型")
        val args = listOf(
            exe.absolutePath, "-m", model.absolutePath, "-f", wav.absolutePath,
            "-l", lang, "-nt", "-np", "-t", "4",
        )
        val p = ProcessBuilder(args).directory(root).redirectErrorStream(false).start()
        val err = StringBuilder()
        val drain = Thread {
            runCatching {
                p.errorStream.bufferedReader().forEachLine { if (err.length < 4000) err.append(it).append('\n') }
            }
        }.apply { isDaemon = true; start() }
        val out = p.inputStream.bufferedReader().readText()
        val code = p.waitFor()
        runCatching { drain.join(500) }
        if (code != 0) appLog("E", "whisper 退出码 $code：${err.takeLast(300)}")
        return cleanTranscript(out)
    }

    /**
     * 没有 whisper-cli 的平台（macOS 包）用小体积音频模型转写：
     * 需要先启动 Voxtral 这类带音频能力的模型，走 chat/completions 的 input_audio。
     */
    private fun transcribeViaModel(wav: File): String {
        val b64 = java.util.Base64.getEncoder().encodeToString(wav.readBytes())
        val parts = JSONArray()
            .put(JSONObject().put("type", "text").put("text", "请原样转写这段音频，只输出转写文字，不要解释。"))
            .put(
                JSONObject().put("type", "input_audio")
                    .put("input_audio", JSONObject().put("data", b64).put("format", "wav")),
            )
        val msgs = JSONArray().put(JSONObject().put("role", "user").put("content", parts))
        val body = JSONObject()
            .put("model", "local")
            .put("messages", msgs)
            .put("stream", false)
            .put("temperature", 0.1)
            .put("max_tokens", 1024)
            .toString()
        val builder = Request.Builder()
            .url("$baseUrl/chat/completions")
            .post(body.toRequestBody("application/json".toMediaType()))
        if (apiKey.isNotBlank()) builder.header("Authorization", "Bearer $apiKey")
        return try {
            http.newCall(builder.build()).execute().use { resp ->
                val text = resp.body?.string() ?: ""
                if (!resp.isSuccessful) error("HTTP ${resp.code}: ${text.take(200)}")
                val obj = JSONObject(text)
                val content = obj.optJSONArray("choices")?.optJSONObject(0)
                    ?.optJSONObject("message")?.optString("content", "") ?: ""
                if (content.isBlank()) {
                    error("转写失败：请先启动 Voxtral 这类音频模型（macOS 包不带 whisper-cli）")
                }
                content.trim()
            }
        } catch (e: Exception) {
            appLog("E", "音频模型转写失败：${e.message}")
            throw IllegalStateException(
                "macOS 包未内置 whisper-cli，请先启动 Voxtral 音频模型再转写：${e.message}",
                e,
            )
        }
    }

    /** 过滤 whisper / ggml / miniaudio 的非结果行 */
    fun cleanTranscript(raw: String): String {
        val noise = listOf(
            "read_audio_data", "miniaudio", "whisper_", "ggml_", "system_info",
            "load_time", "encode_time", "decode_time", "sample time", "acquire", "compute buffer",
        )
        val logPrefix = Regex("^(main:|init:|load:|encode:|decode:|error:|warning:|whisper_init|ggml_)", RegexOption.IGNORE_CASE)
        return raw.replace("\r", "\n")
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .filter { line ->
                val lower = line.lowercase()
                !line.startsWith("[") && !logPrefix.containsMatchIn(line) &&
                    noise.none { lower.contains(it) }
            }
            .joinToString(" ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /** 应用运行/报错日志：logs/app.log，界面上能直接看 */
    fun appLog(level: String, message: String) {
        val line = "${java.time.LocalDateTime.now().withNano(0)} $level: $message"
        runCatching { File(logsDir, "app.log").appendText(line + "\n") }
        if (level == "E") System.err.println(line) else println(line)
    }

    fun appLogText(): String = runCatching {
        File(logsDir, "app.log").takeIf { it.exists() }?.readLines()?.takeLast(200)?.joinToString("\n") ?: ""
    }.getOrDefault("")

    fun lanIp(): String? = try {
        java.net.NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<java.net.Inet4Address>()
            .firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }
            ?.hostAddress
    } catch (_: Exception) {
        null
    }

    // ---------------- 自动更新（GitHub Releases，Gitee 镜像备用） ----------------

    const val VERSION = "0.10.0"
    private const val REPO = "wanan7379/LocalLM"
    const val RELEASES = "https://github.com/$REPO/releases/latest"
    /** 国内镜像：GitHub 不通时改走 Gitee，tag 与资产名保持一致 */
    private const val GITEE_REPO = "wananonline/LocalLM"
    const val GITEE_RELEASES = "https://gitee.com/$GITEE_REPO/releases/latest"

    data class UpdateInfo(
        val tag: String,
        val version: String,
        val notes: String,
        val page: String,
        val asset: String?,
        val assetName: String?,
        val mirror: Boolean = false,
    )

    fun checkUpdate(): Result<UpdateInfo> = runCatching {
        runCatching {
            fetchUpdate("https://api.github.com/repos/$REPO/releases/latest", mirror = false)
        }.getOrElse {
            fetchUpdate("https://gitee.com/api/v5/repos/$GITEE_REPO/releases/latest", mirror = true)
        }
    }

    private fun fetchUpdate(api: String, mirror: Boolean): UpdateInfo {
        val req = Request.Builder()
            .url(api)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "LocalLM/$VERSION")
            .build()
        return http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            val obj = JSONObject(resp.body!!.string())
            val tag = obj.optString("tag_name").ifBlank { "v0.0.0" }
            val version = tag.removePrefix("v").removePrefix("V")
            val urls = LinkedHashMap<String, String>()
            val assets = obj.optJSONArray("assets") ?: JSONArray()
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                urls[a.optString("name")] = a.optString("browser_download_url")
            }
            var picked = urls.entries.firstOrNull { it.key.endsWith(".msi", true) }
                ?: urls.entries.firstOrNull { it.key.endsWith(".zip", true) }
                ?: urls.entries.firstOrNull { it.key.endsWith(".dmg", true) }
            // Gitee 单附件上限 100 MB，桌面安装包一般超限：没有直链就引导去 GitHub 发布页
            val page = if (mirror && picked == null) {
                RELEASES
            } else {
                obj.optString("html_url", if (mirror) GITEE_RELEASES else RELEASES)
            }
            UpdateInfo(
                tag = tag,
                version = version,
                notes = obj.optString("body", "").take(500),
                page = page,
                asset = picked?.value,
                assetName = picked?.key,
                mirror = mirror,
            )
        }
    }

    fun newer(remote: String, local: String): Boolean {
        val a = remote.split('.', '-', '+').mapNotNull { it.toIntOrNull() }
        val b = local.split('.', '-', '+').mapNotNull { it.toIntOrNull() }
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** 下载到 ~/Downloads，交给系统安装器打开 */
    fun downloadUpdate(info: UpdateInfo, onProgress: (String) -> Unit): File {
        val url = info.asset ?: error("该版本没有 Windows 安装包资产")
        val dir = File(System.getProperty("user.home"), "Downloads").apply { mkdirs() }
        val dest = File(dir, info.assetName ?: url.substringAfterLast('/'))
        download(url, dest) { got, total ->
            onProgress(
                if (total > 0) "下载中 ${got * 100 / total}%"
                else "下载中 ${got / 1024 / 1024} MB",
            )
        }
        return dest
    }

    fun openFile(file: File) {
        if (java.awt.Desktop.isDesktopSupported()) java.awt.Desktop.getDesktop().open(file)
    }

    fun openUrl(url: String) {
        if (java.awt.Desktop.isDesktopSupported()) {
            java.awt.Desktop.getDesktop().browse(java.net.URI(url))
        }
    }
}
