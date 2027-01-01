package io.locallm.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** 一次聚合接口访问的链路记录：谁、什么时候、用什么模型、结果如何、花了多久 */
data class GatewayEntry(
    val time: Long,
    val source: String,
    val method: String,
    val path: String,
    val model: String,
    val status: Int,
    val ms: Long,
)

/** 链路日志环形缓冲：网关线程写、界面线程读，写入后 version 变化驱动界面刷新 */
object GatewayLog {

    private const val MAX = 200
    private val items = java.util.Collections.synchronizedList(ArrayList<GatewayEntry>())

    /** 每写一条 +1，界面读一下就能跟着刷新 */
    var version by mutableStateOf(0)

    fun add(entry: GatewayEntry) {
        synchronized(items) {
            items.add(entry)
            while (items.size > MAX) items.removeAt(0)
        }
        version++
    }

    /** 界面用：先读 version 建立订阅，再取快照 */
    fun latest(limit: Int = 40): List<GatewayEntry> {
        version
        return synchronized(items) { items.takeLast(limit.coerceIn(1, MAX)) }
    }

    fun all(): List<GatewayEntry> = synchronized(items) { items.toList() }

    fun clear() {
        synchronized(items) { items.clear() }
        version++
    }
}

/** 桌面端统一入口：聚合所有实例的模型，按 model 路由，SSE 透传 */
object DesktopGateway {

    var enabled by mutableStateOf(true)
    var port by mutableStateOf(8080)
    var running by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var boundLan by mutableStateOf(false)

    private var socket: ServerSocket? = null
    private var acceptor: Thread? = null
    private val pool = Executors.newCachedThreadPool { r ->
        Thread(r, "gateway-conn").apply { isDaemon = true }
    }

    val baseUrl: String get() = "http://127.0.0.1:$port/v1"

    @Synchronized
    fun start(p: Int = port) {
        if (running && port == p && boundLan == MultiServer.lan) return
        stop()
        port = p
        boundLan = MultiServer.lan
        try {
            val ss = ServerSocket()
            ss.reuseAddress = true
            ss.bind(InetSocketAddress(if (MultiServer.lan) "0.0.0.0" else "127.0.0.1", p))
            socket = ss
            running = true
            error = null
            acceptor = Thread({
                while (!ss.isClosed) {
                    val c = try { ss.accept() } catch (_: Exception) { break }
                    pool.execute { serve(c) }
                }
            }, "gateway-accept").apply { isDaemon = true; start() }
            Engine.appLog("I", "网关启动：$p（${if (MultiServer.lan) "0.0.0.0" else "127.0.0.1"}）")
        } catch (e: Exception) {
            running = false
            error = e.message ?: e.javaClass.simpleName
            Engine.appLog("E", "网关启动失败：$error")
        }
    }

    @Synchronized
    fun stop() {
        runCatching { socket?.close() }
        socket = null
        acceptor?.interrupt()
        acceptor = null
        running = false
    }

    fun sync() {
        if (!enabled || MultiServer.instances.isEmpty()) stop() else start(port)
    }

    fun restart() = sync()

    // ---------------- HTTP ----------------

    private fun serve(s: Socket) {
        try {
            s.use { socket ->
                socket.tcpNoDelay = true
                val input = BufferedInputStream(socket.getInputStream())
                val out = socket.getOutputStream()
                while (true) {
                    val line = readLine(input) ?: return
                    if (line.isBlank()) continue
                    val parts = line.split(" ")
                    if (parts.size < 3) return
                    val method = parts[0].uppercase()
                    val target = parts[1]
                    val headers = readHeaders(input)
                    val body = readBody(input, headers)
                    val keepAlive = !headers["connection"].equals("close", true)
                    val path = target.substringBefore('?')
                    val src = sourceOf(socket, headers)
                    val t0 = System.nanoTime()
                    val status = handle(method, target, headers, body, out)
                    GatewayLog.add(
                        GatewayEntry(
                            time = System.currentTimeMillis(),
                            source = src,
                            method = method,
                            path = path,
                            model = requestedModel(body, path),
                            status = status,
                            ms = (System.nanoTime() - t0) / 1_000_000,
                        ),
                    )
                    if (!keepAlive) return
                }
            }
        } catch (_: IOException) {
        } catch (_: Exception) {
        }
    }

    /** 来源 IP：隧道进来时优先用转发头，否则取连接对端 */
    private fun sourceOf(socket: Socket, headers: Map<String, String>): String =
        headers["cf-connecting-ip"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: headers["x-forwarded-for"]?.substringBefore(',')?.trim()?.takeIf { it.isNotEmpty() }
            ?: headers["x-real-ip"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: socket.inetAddress?.hostAddress
            ?: "-"

    private fun handle(
        method: String,
        target: String,
        headers: Map<String, String>,
        body: ByteArray,
        out: OutputStream,
    ): Int {
        val path = target.substringBefore('?')
        val query = target.substringAfter('?', "")
        if (method == "OPTIONS") {
            writeEmpty(out, 204)
            return 204
        }
        if (!isPublic(method, path) && !authorized(headers)) {
            writeJson(out, 401, err("invalid api key", "invalid_request_error"))
            return 401
        }
        return when {
            path == "/" || path == "/v1" -> {
                writeJson(out, 200, info())
                200
            }
            method == "GET" && path in setOf("/v1/models", "/models") -> {
                writeJson(out, 200, models())
                200
            }
            method == "GET" && path.startsWith("/v1/models/") -> {
                val one = model(path.removePrefix("/v1/models/"))
                if (one != null) {
                    writeJson(out, 200, one)
                    200
                } else {
                    writeJson(out, 404, err("model not found", "invalid_request_error"))
                    404
                }
            }
            method == "GET" && path in setOf("/health", "/v1/health") -> {
                writeJson(out, 200, health())
                200
            }
            method == "GET" && path in setOf("/v1/logs", "/logs") -> {
                writeJson(out, 200, logs(query))
                200
            }
            method == "POST" && path in setOf("/v1/audio/transcriptions", "/audio/transcriptions") ->
                transcribe(headers, query, body, out)
            method == "GET" && path in setOf("/v1/train", "/train") -> {
                writeJson(out, 200, TrainJob.statusJson())
                200
            }
            method == "POST" && path in setOf("/v1/train", "/train") -> trainStart(body, out)
            method == "POST" && path in setOf("/v1/train/stop", "/train/stop") -> {
                TrainJob.stop()
                writeJson(out, 200, TrainJob.statusJson())
                200
            }
            else -> forward(method, path, query, headers, body, out)
        }
    }

    /**
     * POST /v1/train：远程启动本机训练，iOS / 鸿蒙这类只做客户端的平台靠它用上端上训练。
     *
     * 请求体：`{"model":"基座","urls":["https://..."],"files":["/abs/a.txt"],"text":"正文",
     *           "epochs":1,"ctx":512,"lr":"1e-4","optimizer":"sgd","seed":42,
     *           "threads":0,"chunk_chars":600,"chunks_per_page":20}`
     *
     * 进度用 GET /v1/train 轮询，停止用 POST /v1/train/stop。
     */
    private fun trainStart(body: ByteArray, out: OutputStream): Int {
        val obj = try {
            JSONObject(String(body, Charsets.UTF_8))
        } catch (_: Exception) {
            writeJson(out, 400, err("invalid JSON body", "invalid_request_error"))
            return 400
        }
        val wanted = obj.optString("model", "")
        val models = Engine.models()
        val base = if (wanted.isBlank() || wanted in setOf("local", "auto", "default")) {
            models.firstOrNull()
        } else {
            // 客户端通常直接传 /v1/models 里的 id（实例别名），所以别名也要能解析到文件
            models.firstOrNull { it.name == wanted || it.nameWithoutExtension == wanted }
                ?: MultiServer.resolve(wanted)?.model?.takeIf { it.isFile }
        }
        if (base == null) {
            writeJson(out, 404, err("model not found", "invalid_request_error", code = "model_not_found"))
            return 404
        }
        val urlsArr = obj.optJSONArray("urls")
        val urls = (0 until (urlsArr?.length() ?: 0))
            .mapNotNull { urlsArr?.optString(it)?.trim() }
            .filter { it.startsWith("http://") || it.startsWith("https://") }
            .distinct()
        val filesArr = obj.optJSONArray("files")
        val files = (0 until (filesArr?.length() ?: 0))
            .mapNotNull { i -> filesArr?.optString(i)?.trim()?.takeIf { it.isNotEmpty() } }
            .map { File(it).let { f -> if (f.isAbsolute) f else File(Engine.root, it) } }
            .filter { it.isFile }
        val text = obj.optString("text", "")
        if (urls.isEmpty() && files.isEmpty() && text.length < 40) {
            writeJson(
                out, 400,
                err("需要 urls / files / text 中至少一种语料来源", "invalid_request_error", code = "no_corpus"),
            )
            return 400
        }
        if (Trainer.trainer() == null) {
            writeJson(
                out, 503,
                err("训练器未安装：${Trainer.trainerHint}", "service_unavailable", code = "trainer_unavailable"),
            )
            return 503
        }
        if (!TrainJob.start(base, files, urls, text, TrainOptions.fromJson(obj))) {
            writeJson(out, 409, err("已有训练在跑，先 POST /v1/train/stop", "invalid_request_error"))
            return 409
        }
        writeJson(out, 202, TrainJob.statusJson())
        return 202
    }

    /** 链路日志查询：`?limit=50` 只取最近若干条；需要鉴权，避免局域网里被随便看 */
    private fun logs(query: String): JSONObject {
        val limit = queryParam(query, "limit").toIntOrNull()?.coerceIn(1, 200) ?: 100
        val arr = JSONArray()
        GatewayLog.all().takeLast(limit).forEach { e ->
            arr.put(
                JSONObject().put("time", e.time).put("source", e.source).put("method", e.method)
                    .put("path", e.path).put("model", e.model).put("status", e.status).put("ms", e.ms),
            )
        }
        return JSONObject().put("object", "list").put("data", arr)
    }

    private fun forward(
        method: String,
        path: String,
        query: String,
        headers: Map<String, String>,
        body: ByteArray,
        out: OutputStream,
    ): Int {
        val list = MultiServer.running()
        if (list.isEmpty()) {
            writeJson(out, 503, err("no model is running", "service_unavailable"))
            return 503
        }
        val wanted = requestedModel(body, path)
        // 对话接口按 OpenAI 规范校验：messages 必须是数组且非空，客户端才好定位问题
        if (path.endsWith("/chat/completions") && body.isNotEmpty()) {
            val obj = runCatching { JSONObject(String(body, Charsets.UTF_8)) }.getOrNull()
            if (obj != null) {
                val msgs = obj.optJSONArray("messages")
                if (msgs == null || msgs.length() == 0) {
                    val e = err("you must provide a messages array with at least one message",
                        "invalid_request_error", code = "missing_required_parameter")
                    e.getJSONObject("error").put("param", "messages")
                    writeJson(out, 400, e)
                    return 400
                }
            }
        }
        val inst = if (wanted.isBlank() || wanted in setOf("local", "auto", "default")) list.first()
        else MultiServer.resolve(wanted)?.takeIf { it.phase == "运行中" || it.phase == "启动中" }
        if (inst == null) {
            writeJson(
                out, 404,
                err(
                    "model '$wanted' is not running; available: ${list.joinToString(", ") { it.alias }}",
                    "invalid_request_error",
                    code = "model_not_found",
                ),
            )
            return 404
        }
        var payload = rewriteModel(body, path, inst.alias)
        payload = normalizeMessages(payload, path)
        payload = withThinking(payload, path)
        val search = SearchTrace()
        payload = withSearch(payload, path, inst.port, search)
        val includeUsage = includeUsageRequested(payload)
        val url = buildString {
            append("http://127.0.0.1:").append(inst.port).append(path)
            if (query.isNotEmpty()) append('?').append(query)
        }
        val media = headers["content-type"]?.toMediaTypeOrNull()
        val reqBody = when {
            method == "GET" || method == "HEAD" -> null
            payload.isEmpty() -> ByteArray(0).toRequestBody(media)
            else -> payload.toRequestBody(media)
        }
        val builder = Request.Builder().url(url).method(method, reqBody)
        if (MultiServer.apiKey.isNotBlank()) builder.header("Authorization", "Bearer ${MultiServer.apiKey}")
        headers["accept"]?.let { builder.header("Accept", it) }
        var started = false
        val isChat = path.endsWith("/chat/completions")
        try {
            Engine.http.newCall(builder.build()).execute().use { resp ->
                val code = resp.code
                val ctype = resp.header("Content-Type") ?: "application/json; charset=utf-8"
                // 非流式对话：补齐 OpenAI 规定的字段，content 是数组时拍平成字符串
                if (isChat && code == 200 && method != "HEAD" && ctype.startsWith("application/json")) {
                    val raw = resp.body?.string().orEmpty()
                    val obj = runCatching { JSONObject(raw) }.getOrNull()
                    val extra = search.headerValue()
                        ?.let { listOf("X-LocalLM-Search" to it) } ?: emptyList()
                    if (obj != null) writeJson(out, 200, normalizeChatJson(obj, inst.alias, includeUsage), extra)
                    else writeText(out, 200, raw)
                    return code
                }
                val head = StringBuilder()
                head.append("HTTP/1.1 ").append(code).append(' ')
                    .append(resp.message.ifBlank { "OK" }).append("\r\n")
                val streaming = isChat && code == 200 && ctype.startsWith("text/event-stream")
                head.append("Content-Type: ")
                    .append(if (streaming) "text/event-stream; charset=utf-8" else ctype).append("\r\n")
                if (code == 204 || method == "HEAD") {
                    head.append("Content-Length: 0\r\n"); common(head); head.append("\r\n")
                    out.write(head.toString().toByteArray()); out.flush()
                    return code
                }
                head.append("Transfer-Encoding: chunked\r\nX-Accel-Buffering: no\r\n")
                search.headerValue()?.let { head.append("X-LocalLM-Search: ").append(it).append("\r\n") }
                common(head); head.append("\r\n")
                out.write(head.toString().toByteArray()); out.flush()
                started = true
                val src = resp.body?.source()
                if (src != null) {
                    if (streaming) {
                        relayChatSse(src, out, inst.alias, includeUsage)
                    } else {
                        val buf = ByteArray(8192)
                        while (true) {
                            val n = src.read(buf)
                            if (n == -1) break
                            out.write(Integer.toHexString(n).toByteArray()); out.write(CRLF)
                            out.write(buf, 0, n); out.write(CRLF); out.flush()
                        }
                    }
                }
                out.write("0\r\n\r\n".toByteArray()); out.flush()
                return code
            }
        } catch (e: Exception) {
            if (!started) {
                writeJson(out, 502, err(e.message ?: "upstream error", "upstream_error"))
                return 502
            }
            runCatching { out.write("0\r\n\r\n".toByteArray()); out.flush() }
            return 200
        }
    }

    /**
     * OpenAI 兼容语音转写：`multipart/form-data` 传 `file`，或直接把音频字节当 body。
     * 走 whisper-cli（容器 / Windows / Linux），macOS 包回落到 Voxtral 音频模型。
     */
    private fun transcribe(
        headers: Map<String, String>,
        query: String,
        body: ByteArray,
        out: OutputStream,
    ): Int {
        if (body.isEmpty()) {
            writeJson(out, 400, err("empty audio body", "invalid_request_error"))
            return 400
        }
        if (Engine.whisperModels().isEmpty()) {
            writeJson(
                out, 503,
                err("没有 whisper 模型：把 ggml-*.bin 放到 ${Engine.modelsDir}", "service_unavailable"),
            )
            return 503
        }
        val type = headers["content-type"].orEmpty()
        val parts = if (type.startsWith("multipart/form-data", ignoreCase = true)) {
            parseMultipart(type, body)
        } else {
            emptyMap()
        }
        val file = parts["file"] ?: parts["audio"]
        val audio = file?.data ?: body
        val filename = file?.filename ?: "audio.wav"
        val lang = textField(parts, "language").ifBlank { queryParam(query, "language") }.ifBlank { "auto" }
        val format = textField(parts, "response_format").ifBlank { queryParam(query, "response_format") }
            .ifBlank { "json" }
        val ext = filename.substringAfterLast('.', "wav").lowercase().take(8)
        val tmpDir = File(Engine.root, "tmp").apply { mkdirs() }
        val tmp = File.createTempFile("upload-", ".$ext", tmpDir)
        try {
            tmp.writeBytes(audio)
            val text = Engine.transcribe(tmp, lang)
            Engine.appLog("I", "语音转写：$filename（${audio.size / 1024} KB，$lang）")
            if (format == "text") writeText(out, 200, text)
            else writeJson(out, 200, JSONObject().put("text", text))
        } catch (e: Exception) {
            writeJson(out, 500, err(e.message ?: "transcription failed", "server_error"))
            return 500
        } finally {
            runCatching { tmp.delete() }
        }
        return 200
    }

    private class Part(val filename: String?, val data: ByteArray)

    private fun textField(parts: Map<String, Part>, name: String): String =
        parts[name]?.data?.toString(Charsets.UTF_8)?.trim().orEmpty()

    private fun queryParam(query: String, name: String): String =
        query.split('&').map { it.split('=', limit = 2) }
            .firstOrNull { it.size == 2 && it[0] == name }
            ?.get(1)?.trim().orEmpty()

    /** 极简 multipart 解析：只取字段名、文件名与内容，够 OpenAI 客户端用 */
    private fun parseMultipart(contentType: String, body: ByteArray): Map<String, Part> {
        val boundary = Regex("boundary=\"?([^\";]+)\"?", RegexOption.IGNORE_CASE)
            .find(contentType)?.groupValues?.get(1) ?: return emptyMap()
        val text = String(body, Charsets.ISO_8859_1)
        val map = HashMap<String, Part>()
        text.split("--$boundary").forEach { part ->
            val sep = part.indexOf("\r\n\r\n")
            if (sep < 0) return@forEach
            val head = part.substring(0, sep)
            val name = Regex("name=\"([^\"]*)\"").find(head)?.groupValues?.get(1) ?: return@forEach
            val filename = Regex("filename=\"([^\"]*)\"").find(head)?.groupValues?.get(1)
            var content = part.substring(sep + 4)
            if (content.endsWith("--")) content = content.dropLast(2)
            if (content.endsWith("\r\n")) content = content.dropLast(2)
            map[name] = Part(filename, content.toByteArray(Charsets.ISO_8859_1))
        }
        return map
    }

    private fun requestedModel(body: ByteArray, path: String): String {        if (body.isEmpty() || !path.contains("chat/completions") && !path.endsWith("/completions") &&
            !path.endsWith("/embeddings")
        ) return ""
        return runCatching { JSONObject(String(body, Charsets.UTF_8)).optString("model", "") }.getOrDefault("")
    }

    private fun rewriteModel(body: ByteArray, path: String, alias: String): ByteArray {
        if (body.isEmpty() || !path.contains("chat/completions") && !path.endsWith("/completions") &&
            !path.endsWith("/embeddings")
        ) return body
        return runCatching {
            val obj = JSONObject(String(body, Charsets.UTF_8))
            if (obj.optString("model", "") == alias) body else obj.put("model", alias).toString().toByteArray()
        }.getOrDefault(body)
    }

    private fun withThinking(body: ByteArray, path: String): ByteArray {
        if (body.isEmpty() || !path.endsWith("/chat/completions")) return body
        return runCatching {
            val obj = JSONObject(String(body, Charsets.UTF_8))
            if (!obj.has("chat_template_kwargs")) {
                obj.put("chat_template_kwargs", JSONObject().put("enable_thinking", true))
            }
            if (!obj.has("reasoning_format")) obj.put("reasoning_format", "deepseek")
            obj.toString().toByteArray()
        }.getOrDefault(body)
    }

    /** 一次请求的联网检索轨迹：写进响应头 X-LocalLM-Search 与应用日志 */
    private class SearchTrace {
        var mode = ""
        var rounds = 0
        var queries = 0
        var chars = 0

        fun headerValue(): String? =
            if (mode.isEmpty()) null else "mode=$mode;rounds=$rounds;queries=$queries;chars=$chars"
    }

    /** 检索规划用的短连接：上游可能不回，必须带超时，不能拖住主请求 */
    private val planHttp = Engine.http.newBuilder()
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()

    private val searchKeys = listOf(
        "web_search", "webSearch", "locallm_web_search",
        "web_search_mode", "webSearchMode", "locallm_web_search_mode",
        "web_search_rounds", "webSearchRounds", "locallm_web_search_rounds",
        "web_search_results", "webSearchResults", "locallm_web_search_results",
    )

    private fun firstInt(obj: JSONObject, names: List<String>): Int? = names
        .mapNotNull { obj.optInt(it, 0).takeIf { v -> v > 0 } }
        .firstOrNull()

    /**
     * 联网搜索：开关与参数都在 body 里，网关解析后一律不转发给模型。
     * - `web_search=true` + `web_search_mode=pre`（默认）：取最后一条用户消息搜一次，结果注入 system
     * - `web_search_mode=think`：边想边搜，最多 `web_search_rounds` 轮，每轮让模型自己给检索词
     */
    private fun withSearch(body: ByteArray, path: String, port: Int, trace: SearchTrace): ByteArray {
        if (body.isEmpty() || !path.endsWith("/chat/completions")) return body
        val obj = runCatching { JSONObject(String(body, Charsets.UTF_8)) }.getOrNull() ?: return body
        val flag = obj.optBoolean("web_search", false) || obj.optBoolean("webSearch", false) ||
            obj.optBoolean("locallm_web_search", false)
        val mode = listOf("web_search_mode", "webSearchMode", "locallm_web_search_mode")
            .map { obj.optString(it, "") }.firstOrNull { it.isNotBlank() }
            ?.trim()?.lowercase() ?: "pre"
        val rounds = firstInt(obj, listOf("web_search_rounds", "webSearchRounds", "locallm_web_search_rounds"))
            ?.coerceIn(1, 5) ?: 2
        val results = firstInt(obj, listOf("web_search_results", "webSearchResults", "locallm_web_search_results"))
            ?.coerceIn(1, 8) ?: 3
        searchKeys.forEach { obj.remove(it) }
        val msgs = obj.optJSONArray("messages")
        if (!flag || msgs == null) return obj.toString().toByteArray()
        // 用户消息的 content 可能是字符串，也可能是多模态数组（甚至多层嵌套），统一拍平再当检索词
        val question = PromptContent.lastUser(msgs).ifBlank { return obj.toString().toByteArray() }
        val think = mode == "think"
        trace.mode = if (think) "think" else "pre"
        val ctx = if (think) thinkSearch(port, msgs, question, rounds, results, trace)
        else preSearch(question, results, trace)
        if (ctx.isBlank()) return obj.toString().toByteArray()
        val next = JSONArray().put(JSONObject().put("role", "system").put("content", ctx))
        for (i in 0 until msgs.length()) next.put(msgs.optJSONObject(i))
        obj.put("messages", next)
        Engine.appLog(
            "I",
            "联网搜索：mode=${trace.mode} rounds=${trace.rounds} queries=${trace.queries} chars=${ctx.length}",
        )
        return obj.toString().toByteArray()
    }

    /** 只搜一次：问句原样当检索词，保留原有行为 */
    private fun preSearch(question: String, results: Int, trace: SearchTrace): String {
        val ctx = WebSearch.context(question, results)
        trace.rounds = 1
        trace.queries = 1
        trace.chars = ctx.length
        return ctx
    }

    /**
     * 边想边搜：每轮先让模型给出检索词（关思考、短输出），本机搜完拼进资料，再问下一轮还缺什么。
     * 拿不到检索词、这轮一条新资料都没有、或到了最大轮数就停；一条结果都没有时退回 pre 行为。
     */
    private fun thinkSearch(
        port: Int,
        msgs: JSONArray,
        question: String,
        rounds: Int,
        results: Int,
        trace: SearchTrace,
    ): String {
        val tried = linkedSetOf<String>()
        val ctx = StringBuilder()
        for (r in 1..rounds) {
            if (ctx.length > 6000) break
            val queries = runCatching { planQueries(port, msgs, tried) }.getOrDefault(emptyList())
            if (queries.isEmpty()) break
            trace.rounds = r
            var found = false
            queries.forEach { q ->
                tried.add(q)
                trace.queries++
                val list = runCatching { WebSearch.search(q, results) }.getOrDefault(emptyList())
                list.filter { ctx.indexOf(it.url) < 0 }.forEach { item ->
                    ctx.append(item.title).append('\n')
                        .append("   ").append(item.url).append('\n')
                    if (item.snippet.isNotBlank()) ctx.append("   ").append(item.snippet).append('\n')
                    found = true
                }
            }
            if (!found) break
        }
        if (ctx.isEmpty()) return preSearch(question, results, trace)
        trace.chars = ctx.length
        return buildString {
            append("以下是实时联网搜索结果（检索词：").append(tried.joinToString("、")).append("）。")
            append("请先在思考中说明你检索了什么、还缺什么，再结合结果给出答案，并在末尾标注引用的链接：\n")
            append(ctx)
        }.take(8000)
    }

    /** 让同一实例出一组检索词：短输出、关思考，只要 JSON 数组 */
    private fun planQueries(port: Int, msgs: JSONArray, tried: Set<String>): List<String> {
        val recent = (msgs.length() - 4 until msgs.length())
            .mapNotNull { msgs.optJSONObject(it) }
            .filter { it.optString("role") == "user" || it.optString("role") == "assistant" }
            .joinToString("\n") { "${it.optString("role")}：${PromptContent.ofMessage(it).take(500)}" }
            .ifBlank { return emptyList() }
        val sys = buildString {
            append("你是检索规划助手。根据对话判断要回答还缺哪些实时资料，给出 1-3 条搜索关键词。")
            append("只输出 JSON 字符串数组，例如 [\"关键词一\",\"关键词二\"]，不要任何解释。")
            if (tried.isNotEmpty()) append("已经搜过：").append(tried.joinToString("、")).append("，不要重复。")
        }
        val body = JSONObject()
            .put("model", "local")
            .put("stream", false)
            .put("max_tokens", 120)
            .put("temperature", 0.2)
            .put("chat_template_kwargs", JSONObject().put("enable_thinking", false))
            .put(
                "messages", JSONArray()
                    .put(JSONObject().put("role", "system").put("content", sys))
                    .put(JSONObject().put("role", "user").put("content", recent)),
            )
        val builder = Request.Builder()
            .url("http://127.0.0.1:$port/v1/chat/completions")
            .post(body.toString().toRequestBody("application/json".toMediaTypeOrNull()))
        if (MultiServer.apiKey.isNotBlank()) builder.header("Authorization", "Bearer ${MultiServer.apiKey}")
        val text = planHttp.newCall(builder.build()).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            resp.body?.string().orEmpty()
        }
        val content = runCatching {
            JSONObject(text).optJSONArray("choices")?.optJSONObject(0)
                ?.optJSONObject("message")?.optString("content").orEmpty()
        }.getOrDefault("")
        return parseQueries(content)
    }

    /** 从模型输出里抠检索词：容忍 ```json 包裹与前后废话 */
    private fun parseQueries(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        val start = raw.indexOf('[')
        val end = raw.lastIndexOf(']')
        if (start < 0 || end <= start) return emptyList()
        val arr = runCatching { JSONArray(raw.substring(start, end + 1)) }.getOrNull() ?: return emptyList()
        return (0 until arr.length())
            .mapNotNull { arr.optString(it, "").trim().takeIf { q -> q.isNotBlank() && q.length <= 60 } }
            .distinct().take(3)
    }

    // ---------------- OpenAI 规范收口 ----------------

    /**
     * messages 归一化：把多层数组、纯文本数组拍平（llama-server 只认字符串或单层多模态数组），
     * 缺 role 的按 user 处理，content 为空但带 tool_calls 的保持 null。
     */
    private fun normalizeMessages(body: ByteArray, path: String): ByteArray {
        if (body.isEmpty() || !path.endsWith("/chat/completions")) return body
        val obj = runCatching { JSONObject(String(body, Charsets.UTF_8)) }.getOrNull() ?: return body
        val msgs = obj.optJSONArray("messages") ?: return body
        val out = JSONArray()
        for (i in 0 until msgs.length()) {
            val m = msgs.opt(i) as? JSONObject ?: continue
            val next = JSONObject()
            next.put("role", m.optString("role").trim().ifBlank { "user" })
            when (val content = m.opt("content")) {
                null, JSONObject.NULL ->
                    if (m.has("tool_calls")) next.put("content", JSONObject.NULL)
                is JSONArray -> {
                    val parts = flattenParts(content)
                    when {
                        parts.length() == 0 -> next.put("content", "")
                        (0 until parts.length()).all { isTextPart(parts.optJSONObject(it)) } ->
                            next.put("content", PromptContent.text(parts))
                        else -> next.put("content", parts)
                    }
                }
                else -> next.put("content", PromptContent.text(content))
            }
            // name / tool_calls / tool_call_id 之类原样带上
            m.keys().forEach { k -> if (k != "role" && k != "content") next.put(k, m.opt(k)) }
            out.put(next)
        }
        obj.put("messages", out)
        return obj.toString().toByteArray()
    }

    /** 多层数组拍成单层分片，字符串当 text 分片 */
    private fun flattenParts(arr: JSONArray, depth: Int = 0): JSONArray {
        val out = JSONArray()
        if (depth > 6) return out
        for (i in 0 until arr.length()) {
            when (val v = arr.opt(i)) {
                is JSONArray -> {
                    val sub = flattenParts(v, depth + 1)
                    for (j in 0 until sub.length()) out.put(sub.opt(j))
                }
                is String -> out.put(JSONObject().put("type", "text").put("text", v))
                is JSONObject -> out.put(v)
                null, JSONObject.NULL -> {}
                else -> out.put(JSONObject().put("type", "text").put("text", v.toString()))
            }
        }
        return out
    }

    private fun isTextPart(p: JSONObject?): Boolean {
        if (p == null) return true
        return when (p.optString("type").lowercase()) {
            "", "text", "input_text", "output_text" -> true
            else -> false
        }
    }

    /** 客户端要求流式带 usage（`stream_options.include_usage`）时，最后补一个只带 usage 的分片 */
    private fun includeUsageRequested(body: ByteArray): Boolean {
        if (body.isEmpty()) return false
        val obj = runCatching { JSONObject(String(body, Charsets.UTF_8)) }.getOrNull() ?: return false
        return obj.optJSONObject("stream_options")?.optBoolean("include_usage", false) == true
    }

    private fun zeroUsage(): JSONObject = JSONObject()
        .put("prompt_tokens", 0).put("completion_tokens", 0).put("total_tokens", 0)

    private fun newChatId(): String =
        "chatcmpl-" + java.util.UUID.randomUUID().toString().replace("-", "").take(24)

    /**
     * 流式分片统一收口成 OpenAI 规范：
     * 首包下发 `role`，正文只走增量 `delta`（content 数组拍平成字符串），
     * 每片都带 `finish_reason`（未结束为 null），结束补 `finish_reason: "stop"` 与 `data: [DONE]`。
     */
    private fun relayChatSse(
        src: okio.BufferedSource,
        out: OutputStream,
        model: String,
        includeUsage: Boolean,
    ) {
        val id = newChatId()
        val created = System.currentTimeMillis() / 1000
        var roleSent = false
        var finished = false
        var usage: JSONObject? = null
        while (true) {
            val line = src.readUtf8Line() ?: break
            if (line.isBlank() || !line.startsWith("data:")) continue
            val payload = line.removePrefix("data:").trim()
            if (payload == "[DONE]") break
            val chunk = runCatching { JSONObject(payload) }.getOrNull() ?: continue
            chunk.optJSONObject("usage")?.takeIf { it.length() > 0 }?.let { usage = it }
            val choices = chunk.optJSONArray("choices") ?: JSONArray()
            val next = JSONArray()
            for (i in 0 until choices.length()) {
                val c = choices.optJSONObject(i) ?: continue
                val inDelta = c.optJSONObject("delta") ?: c.optJSONObject("message") ?: JSONObject()
                val delta = JSONObject()
                // 首包必须有 role，客户端据此建立助手消息
                val role = inDelta.optString("role").ifBlank { if (!roleSent && i == 0) "assistant" else "" }
                if (role.isNotBlank()) {
                    delta.put("role", role)
                    if (i == 0) roleSent = true
                }
                fieldText(inDelta, "content")?.let { delta.put("content", it) }
                fieldText(inDelta, "reasoning_content", "reasoning", "thinking")
                    ?.let { delta.put("reasoning_content", it) }
                listOf("tool_calls", "function_call", "refusal").forEach { k ->
                    val v = inDelta.opt(k)
                    if (v != null && v != JSONObject.NULL) delta.put(k, v)
                }
                val fr = c.opt("finish_reason")
                val hasFinish = fr != null && fr != JSONObject.NULL && fr.toString().isNotBlank()
                if (hasFinish) finished = true
                next.put(
                    JSONObject().put("index", c.optInt("index", i)).put("delta", delta)
                        .put(
                            "finish_reason",
                            if (hasFinish) fr.toString().let { if (it == "null") "stop" else it }
                            else JSONObject.NULL,
                        ),
                )
            }
            val env = envelope(chunk, id, created, model).put("choices", next)
            if (usage != null) env.put("usage", usage)
            sseSend(out, env)
        }
        if (!finished) {
            val last = envelope(null, id, created, model).put(
                "choices",
                JSONArray().put(
                    JSONObject().put("index", 0).put("delta", JSONObject()).put("finish_reason", "stop"),
                ),
            )
            sseSend(out, last)
        }
        if (includeUsage) {
            sseSend(
                out,
                envelope(null, id, created, model).put("choices", JSONArray())
                    .put("usage", usage ?: zeroUsage()),
            )
        }
        sseSendRaw(out, "[DONE]")
    }

    private fun envelope(src: JSONObject?, id: String, created: Long, model: String): JSONObject =
        JSONObject()
            .put("id", src?.optString("id")?.ifBlank { id } ?: id)
            .put("object", "chat.completion.chunk")
            .put("created", src?.optLong("created", created)?.takeIf { it > 0 } ?: created)
            .put("model", src?.optString("model")?.ifBlank { model } ?: model)

    /** 取分片里的正文：字符串、多模态数组、多层嵌套都能读成字符串 */
    private fun fieldText(obj: JSONObject, vararg keys: String): String? {
        keys.forEach { k ->
            if (!obj.has(k)) return@forEach
            val v = obj.opt(k)
            if (v == null || v == JSONObject.NULL) return@forEach
            val t = PromptContent.text(v)
            if (t.isNotBlank()) return t
        }
        return null
    }

    private fun sseSend(out: OutputStream, obj: JSONObject) = sseSendRaw(out, obj.toString())

    private fun sseSendRaw(out: OutputStream, payload: String) {
        val bytes = "data: $payload\n\n".toByteArray(Charsets.UTF_8)
        out.write(Integer.toHexString(bytes.size).toByteArray())
        out.write(CRLF)
        out.write(bytes)
        out.write(CRLF)
        out.flush()
    }

    /** 非流式响应补齐 object / id / message.role / finish_reason，content 数组拍平成字符串 */
    private fun normalizeChatJson(obj: JSONObject, model: String, includeUsage: Boolean): JSONObject {
        if (obj.has("error")) return obj
        if (obj.optString("id").isBlank()) obj.put("id", newChatId())
        obj.put("object", "chat.completion")
        if (!obj.has("created")) obj.put("created", System.currentTimeMillis() / 1000)
        if (obj.optString("model").isBlank()) obj.put("model", model)
        val choices = obj.optJSONArray("choices")
        if (choices != null) {
            for (i in 0 until choices.length()) {
                val c = choices.optJSONObject(i) ?: continue
                val msg = c.optJSONObject("message") ?: JSONObject().put("role", "assistant")
                if (msg.optString("role").isBlank()) msg.put("role", "assistant")
                val content = msg.opt("content")
                if (content is JSONArray) msg.put("content", PromptContent.text(content))
                c.put("message", msg)
                val fr = c.opt("finish_reason")
                val hasFinish = fr != null && fr != JSONObject.NULL && fr.toString().isNotBlank()
                if (!hasFinish) {
                    val tools = msg.optJSONArray("tool_calls")
                    c.put("finish_reason", if (tools != null && tools.length() > 0) "tool_calls" else "stop")
                }
            }
            obj.put("choices", choices)
        }
        if (includeUsage && !obj.has("usage")) obj.put("usage", zeroUsage())
        return obj
    }

    private fun models(): JSONObject {
        val created = System.currentTimeMillis() / 1000
        val arr = JSONArray()
        MultiServer.running().forEach { inst -> arr.put(modelJson(inst, created)) }
        return JSONObject().put("object", "list").put("data", arr)
    }

    /** 单个模型对象，字段按 OpenAI /v1/models 规范：id / object / created / owned_by */
    private fun modelJson(inst: MultiServer.Instance, created: Long): JSONObject {
        val bytes = inst.model.length()
        return JSONObject().put("id", inst.alias).put("object", "model").put("created", created)
            .put("owned_by", "locallm").put("root", inst.model.name).put("port", inst.port)
            .put(
                "locallm",
                JSONObject().put("vision", inst.vision).put("gpu", inst.gpu)
                    .put("backend", if (inst.gpu) Engine.gpuBackend() else "cpu")
                    .put("ctx", MultiServer.ctx)
                    .put("quant", Engine.quantOf(inst.model.name))
                    .put("params", Engine.paramsOf(inst.model.name))
                    .put("size_bytes", bytes)
                    .put("size", Engine.sizeLabel(bytes))
                    .put("trainable", Engine.trainableOf(inst.model.name))
                    .put("reasoning", true).put("web_search", true)
                    .put("web_search_modes", JSONArray(listOf("pre", "think"))),
            )
    }

    /** GET /v1/models/<id>：部分客户端（LobeChat、OneAPI 渠道检测）会单独取一个模型 */
    private fun model(id: String): JSONObject? {
        val inst = MultiServer.running().firstOrNull { it.alias.equals(id, true) } ?: return null
        return modelJson(inst, System.currentTimeMillis() / 1000)
    }

    private fun health(): JSONObject = JSONObject()
        .put("status", if (MultiServer.anyRunning) "ok" else "idle")
        .put("models", MultiServer.running().size)

    private fun info(): JSONObject = JSONObject()
        .put("name", "LocalLM gateway")
        .put("version", Engine.VERSION)
        .put("models", MultiServer.running().size)
        .put("endpoints", JSONArray(listOf("/v1/models", "/v1/chat/completions", "/v1/completions", "/v1/embeddings", "/v1/audio/transcriptions", "/v1/logs", "/v1/train")))

    private fun isPublic(method: String, path: String): Boolean {
        if (method != "GET" && method != "HEAD") return false
        return path == "/" || path == "/v1" || path == "/models" || path == "/v1/models" ||
            path.startsWith("/v1/models/") ||
            path == "/health" || path == "/v1/health"
    }

    private fun authorized(headers: Map<String, String>): Boolean {
        val key = MultiServer.apiKey.trim()
        if (key.isEmpty()) return true
        val bearer = headers["authorization"]?.trim()?.removePrefix("Bearer ")?.trim()
        return bearer == key || headers["x-api-key"]?.trim() == key
    }

    private fun err(message: String, type: String, code: String? = null): JSONObject {
        val e = JSONObject().put("message", message).put("type", type)
        if (code != null) e.put("code", code)
        return JSONObject().put("error", e)
    }

    private fun common(sb: StringBuilder) {
        sb.append("Access-Control-Allow-Origin: *\r\n")
        sb.append("Access-Control-Allow-Headers: authorization, content-type, x-api-key\r\n")
        sb.append("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n")
        sb.append("Cache-Control: no-cache\r\nConnection: keep-alive\r\n")
    }

    private fun writeJson(out: OutputStream, code: Int, obj: JSONObject, extra: List<Pair<String, String>> = emptyList()) {
        val bytes = obj.toString().toByteArray()
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(code).append(' ').append(if (code == 200) "OK" else "ERR").append("\r\n")
        sb.append("Content-Type: application/json; charset=utf-8\r\n")
        sb.append("Content-Length: ").append(bytes.size).append("\r\n")
        extra.forEach { (k, v) -> sb.append(k).append(": ").append(v).append("\r\n") }
        common(sb); sb.append("\r\n")
        out.write(sb.toString().toByteArray()); out.write(bytes); out.flush()
    }

    private fun writeEmpty(out: OutputStream, code: Int) {        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(code).append(" No Content\r\nContent-Length: 0\r\n")
        common(sb); sb.append("\r\n")
        out.write(sb.toString().toByteArray()); out.flush()
    }

    private fun writeText(out: OutputStream, code: Int, text: String) {
        val bytes = text.toByteArray()
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(code).append(if (code == 200) " OK" else " ERR").append("\r\n")
        sb.append("Content-Type: text/plain; charset=utf-8\r\n")
        sb.append("Content-Length: ").append(bytes.size).append("\r\n")
        common(sb); sb.append("\r\n")
        out.write(sb.toString().toByteArray()); out.write(bytes); out.flush()
    }

    private val CRLF = "\r\n".toByteArray()

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b == -1) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
        }
        return sb.toString()
    }

    private fun readHeaders(input: InputStream): Map<String, String> {
        val map = HashMap<String, String>()
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val i = line.indexOf(':')
            if (i <= 0) continue
            map[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
        }
        return map
    }

    private fun readBody(input: InputStream, headers: Map<String, String>): ByteArray {
        val te = headers["transfer-encoding"]
        if (te != null && te.contains("chunked", true)) {
            val bos = ByteArrayOutputStream()
            while (true) {
                val sizeLine = readLine(input) ?: break
                val size = sizeLine.trim().substringBefore(';').toIntOrNull(16) ?: break
                if (size == 0) { readLine(input); break }
                val chunk = ByteArray(size)
                var off = 0
                while (off < size) {
                    val n = input.read(chunk, off, size - off)
                    if (n < 0) break
                    off += n
                }
                bos.write(chunk, 0, off); readLine(input)
            }
            return bos.toByteArray()
        }
        val len = headers["content-length"]?.toIntOrNull() ?: return ByteArray(0)
        if (len <= 0) return ByteArray(0)
        val bytes = ByteArray(len)
        var off = 0
        while (off < len) {
            val n = input.read(bytes, off, len - off)
            if (n < 0) break
            off += n
        }
        return if (off == len) bytes else bytes.copyOf(off)
    }
}
