package io.locallm.app.engine

import io.locallm.app.App
import io.locallm.app.train.TrainManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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

/**
 * 一次聚合接口访问的链路记录：谁、什么时候、用什么模型、结果如何、花了多久。
 * 界面上直接展示，用来确认客户端到底有没有连上聚合入口、请求被路由给了哪个模型。
 */
data class LogEntry(
    val time: Long,
    val source: String,
    val method: String,
    val path: String,
    val model: String,
    val status: Int,
    val ms: Long,
)

/**
 * 统一入口网关：把所有实例的模型聚合到同一个端口。
 *
 * - `GET  /v1/models`           合并所有运行中实例的 alias（不再是每个端口只看得到一个模型）
 * - `POST /v1/chat/completions` 按 body 里的 model 路由到对应实例，SSE 原样边收边发
 * - `GET  /v1/logs`            最近的链路日志（需要鉴权）
 * - 其余路径透传到第一个运行中的实例
 *
 * 绑定地址与鉴权跟实例保持一致（局域网开关、API Key）。
 */
object Gateway {

    private const val PREF = "server"
    const val DEFAULT_PORT = 8080
    /** 与 ServerManager.start 的默认上下文长度保持一致 */
    private const val DEFAULT_CTX = 2048

    data class Status(
        val running: Boolean = false,
        val port: Int = DEFAULT_PORT,
        val error: String? = null,
    )

    private fun prefs() = App.ctx.getSharedPreferences(PREF, 0)

    fun enabled(): Boolean = prefs().getBoolean("gateway", true)

    fun setEnabled(value: Boolean) {
        prefs().edit().putBoolean("gateway", value).apply()
    }

    fun port(): Int = prefs().getInt("gateway_port", DEFAULT_PORT)

    fun setPort(value: Int) {
        prefs().edit().putInt("gateway_port", value).apply()
    }

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status.asStateFlow()

    /** 链路日志：只保留最近 200 条，界面读 StateFlow 即可 */
    private const val LOG_MAX = 200
    private val logLock = Any()
    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()

    private fun record(entry: LogEntry) {
        synchronized(logLock) {
            _logs.value = (_logs.value + entry).takeLast(LOG_MAX)
        }
    }

    fun clearLogs() {
        synchronized(logLock) { _logs.value = emptyList() }
    }

    @Volatile
    private var socket: ServerSocket? = null

    @Volatile
    private var acceptor: Thread? = null

    private val pool = Executors.newCachedThreadPool { r ->
        Thread(r, "gateway-conn").apply { isDaemon = true }
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .writeTimeout(0, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .build()

    val running: Boolean get() = _status.value.running

    @Synchronized
    fun start(port: Int = port()): Boolean {
        if (_status.value.running && _status.value.port == port) return true
        stop()
        return try {
            val host = if (ServerManager.lanEnabled()) "0.0.0.0" else "127.0.0.1"
            val ss = ServerSocket()
            ss.reuseAddress = true
            ss.bind(InetSocketAddress(host, port))
            socket = ss
            _status.value = Status(running = true, port = port)
            acceptor = Thread({
                while (!ss.isClosed) {
                    val c = try {
                        ss.accept()
                    } catch (_: Exception) {
                        break
                    }
                    pool.execute { serve(c) }
                }
            }, "gateway-accept").apply {
                isDaemon = true
                start()
            }
            true
        } catch (e: Exception) {
            _status.value = Status(
                running = false,
                port = port,
                error = e.message ?: e.javaClass.simpleName,
            )
            false
        }
    }

    @Synchronized
    fun stop() {
        try {
            socket?.close()
        } catch (_: Exception) {
        }
        socket = null
        acceptor?.interrupt()
        acceptor = null
        if (_status.value.running) _status.value = Status(running = false, port = _status.value.port)
    }

    /** 配置变化（端口/局域网/开关）后按需重启 */
    fun sync() {
        if (!enabled() || !ServerManager.anyRunning) {
            stop()
            return
        }
        start(port())
    }

    /** 绑定地址或端口变了，必须重开监听 */
    fun restart() {
        if (!enabled() || !ServerManager.anyRunning) {
            stop()
            return
        }
        stop()
        start(port())
    }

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
                    if (headers["expect"]?.equals("100-continue", true) == true) {
                        out.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray())
                        out.flush()
                    }
                    val body = readBody(input, headers)
                    val keepAlive = !headers["connection"].equals("close", true)
                    val path = target.substringBefore('?')
                    val src = sourceOf(socket, headers)
                    val t0 = System.nanoTime()
                    val code = handle(method, target, headers, body, out)
                    record(
                        LogEntry(
                            time = System.currentTimeMillis(),
                            source = src,
                            method = method,
                            path = path,
                            model = requestedModel(body, path),
                            status = code,
                            ms = (System.nanoTime() - t0) / 1_000_000,
                        ),
                    )
                    if (!keepAlive) return
                }
            }
        } catch (_: IOException) {
            // 客户端断开，正常现象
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
        // 模型列表与健康检查永远免鉴权：客户端要能先拉列表再决定用哪个 key
        if (!isPublic(method, path) && !authorized(headers)) {
            writeJson(
                out,
                401,
                JSONObject().put(
                    "error",
                    JSONObject().put("message", "invalid api key").put("type", "invalid_request_error"),
                ),
            )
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
                    writeJson(out, 404, notFound())
                    404
                }
            }
            method == "GET" && path in setOf("/health", "/v1/health") -> {
                writeJson(out, 200, health())
                200
            }
            method == "GET" && path in setOf("/v1/logs", "/logs") -> {
                writeJson(out, 200, logList(query))
                200
            }
            method == "GET" && path in setOf("/v1/train", "/train") -> {
                writeJson(out, 200, TrainManager.statusJson())
                200
            }
            method == "POST" && path in setOf("/v1/train", "/train") -> trainStart(body, out)
            method == "POST" && path in setOf("/v1/train/stop", "/train/stop") -> {
                TrainManager.cancel()
                writeJson(out, 200, TrainManager.statusJson())
                200
            }
            else -> forward(method, path, query, headers, body, out)
        }
    }

    /**
     * POST /v1/train：远程启动端上训练。
     *
     * 请求体：`{"model":"基座","urls":["https://..."],"files":["a.txt"],"text":"正文",
     *           "epochs":1,"ctx":512,"lr":"1e-4","optimizer":"sgd","seed":42,
     *           "threads":0,"chunk_chars":600,"chunks_per_page":20}`
     *
     * 训练会占满 CPU/内存，所以先把运行中的实例停掉；进度用 GET /v1/train 轮询。
     */
    private fun trainStart(body: ByteArray, out: OutputStream): Int {
        val obj = try {
            JSONObject(String(body, Charsets.UTF_8))
        } catch (_: Exception) {
            writeJson(out, 400, badRequest("invalid JSON body"))
            return 400
        }
        val wanted = obj.optString("model", "")
        val models = ModelStore.list()
        val base = if (wanted.isBlank() || wanted in setOf("local", "auto", "default")) {
            ModelStore.active()
        } else {
            // 客户端通常直接传 /v1/models 里的 id（实例别名），所以别名也要能解析到文件
            models.firstOrNull {
                it.name == wanted || it.file.name == wanted || it.file.nameWithoutExtension == wanted
            }?.file ?: ServerManager.resolve(wanted)?.model
        }
        if (base == null) {
            writeJson(out, 404, notFound())
            return 404
        }
        if (!ModelStore.isChatModel(base)) {
            writeJson(out, 400, badRequest("${base.name} 不是对话模型，不能作为训练基座", "model"))
            return 400
        }
        val urls = (0 until (obj.optJSONArray("urls")?.length() ?: 0))
            .mapNotNull { obj.optJSONArray("urls")?.optString(it)?.trim() }
            .filter { it.startsWith("http://") || it.startsWith("https://") }
            .distinct()
        // files 可以写服务端绝对路径，也可以只写导入到 datasets/upload 里的文件名
        val files = (0 until (obj.optJSONArray("files")?.length() ?: 0))
            .mapNotNull { i -> obj.optJSONArray("files")?.optString(i)?.trim()?.takeIf { it.isNotEmpty() } }
            .mapNotNull { name ->
                val direct = File(name)
                when {
                    direct.isFile -> direct
                    File(TrainManager.corpusDir(), name).isFile -> File(TrainManager.corpusDir(), name)
                    else -> null
                }
            }
        val text = obj.optString("text", "")
        if (urls.isEmpty() && files.isEmpty() && text.length < 40) {
            writeJson(out, 400, badRequest("需要 urls / files / text 中至少一种语料来源", "urls"))
            return 400
        }
        ServerManager.stopAll()
        if (!TrainManager.start(base, urls, files, text, TrainManager.parseOptions(obj))) {
            writeJson(out, 409, badRequest("已有训练在跑，先 POST /v1/train/stop"))
            return 409
        }
        writeJson(out, 202, TrainManager.statusJson())
        return 202
    }

    /** OpenAI 风格的 400：带 param，客户端能直接指出是哪一项写错了 */
    private fun badRequest(message: String, param: String = ""): JSONObject {
        val e = JSONObject().put("message", message).put("type", "invalid_request_error")
        if (param.isNotEmpty()) e.put("param", param)
        return JSONObject().put("error", e)
    }

    /** 链路日志查询：`?limit=50` 只取最近若干条；需要鉴权，避免局域网里被随便看 */
    private fun logList(query: String): JSONObject {
        val limit = queryParam(query, "limit").toIntOrNull()?.coerceIn(1, LOG_MAX) ?: 100
        val arr = org.json.JSONArray()
        _logs.value.takeLast(limit).forEach { e ->
            arr.put(
                JSONObject().put("time", e.time).put("source", e.source).put("method", e.method)
                    .put("path", e.path).put("model", e.model).put("status", e.status).put("ms", e.ms),
            )
        }
        return JSONObject().put("object", "list").put("data", arr)
    }

    private fun queryParam(query: String, name: String): String =
        query.split('&').map { it.split('=', limit = 2) }
            .firstOrNull { it.size == 2 && it[0] == name }
            ?.get(1)?.trim().orEmpty()

    /** 把模型名映射到实例：按 alias / 文件名精确匹配，只有没写模型或写 local 才回落到第一个 */
    private fun pick(body: ByteArray, path: String): ServerManager.Instance? {
        val list = ServerManager.instances.value.filter { it.running }
        if (list.isEmpty()) return null
        val model = requestedModel(body, path)
        if (model.isBlank() || model.equals("local", true) || model.equals("auto", true) ||
            model.equals("default", true)
        ) {
            return list.first()
        }
        return ServerManager.resolve(model)?.takeIf { it.running }
    }

    /** 从 JSON 请求体取 model；multipart（转写）没有 model 就返回空 */
    private fun requestedModel(body: ByteArray, path: String): String {
        if (body.isEmpty() || !path.contains("chat/completions") && !path.endsWith("/completions") &&
            !path.endsWith("/embeddings")
        ) {
            return ""
        }
        return try {
            JSONObject(String(body, Charsets.UTF_8)).optString("model", "")
        } catch (_: Exception) {
            ""
        }
    }

    /** 把请求体里的 model 改写成目标实例的 alias，避免上游按别名校验时 404 */
    private fun rewriteModel(body: ByteArray, path: String, alias: String): ByteArray {
        if (body.isEmpty() || !path.contains("chat/completions") && !path.endsWith("/completions") &&
            !path.endsWith("/embeddings")
        ) {
            return body
        }
        return try {
            val obj = JSONObject(String(body, Charsets.UTF_8))
            if (obj.optString("model", "") == alias) body
            else obj.put("model", alias).toString().toByteArray()
        } catch (_: Exception) {
            body
        }
    }

    /**
     * 补上思考参数：外部客户端走聚合入口时，默认让它带上 chat_template_kwargs，
     * 否则 Qwen3 / DeepSeek 这类模型默认不吐思考过程。
     * 客户端显式传了（哪怕是 {"enable_thinking": false}）就原样尊重。
     */
    private fun withThinking(body: ByteArray, path: String): ByteArray {
        if (body.isEmpty() || !path.endsWith("/chat/completions")) return body
        return try {
            val obj = JSONObject(String(body, Charsets.UTF_8))
            if (!obj.has("chat_template_kwargs")) {
                obj.put("chat_template_kwargs", JSONObject().put("enable_thinking", true))
            }
            if (!obj.has("reasoning_format")) {
                obj.put("reasoning_format", "deepseek")
            }
            obj.toString().toByteArray()
        } catch (_: Exception) {
            body
        }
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
    private val planHttp = http.newBuilder()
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
        val obj = try {
            JSONObject(String(body, Charsets.UTF_8))
        } catch (_: Exception) {
            return body
        }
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
        val next = org.json.JSONArray().put(JSONObject().put("role", "system").put("content", ctx))
        for (i in 0 until msgs.length()) next.put(msgs.optJSONObject(i))
        obj.put("messages", next)
        AppLog.info(
            "gateway",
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
        msgs: org.json.JSONArray,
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
    private fun planQueries(port: Int, msgs: org.json.JSONArray, tried: Set<String>): List<String> {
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
                "messages", org.json.JSONArray()
                    .put(JSONObject().put("role", "system").put("content", sys))
                    .put(JSONObject().put("role", "user").put("content", recent)),
            )
        val builder = Request.Builder()
            .url("http://127.0.0.1:$port/v1/chat/completions")
            .post(body.toString().toRequestBody("application/json".toMediaTypeOrNull()))
        val key = ServerManager.apiKey().trim()
        if (key.isNotEmpty()) builder.header("Authorization", "Bearer $key")
        val text = planHttp.newCall(builder.build()).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            resp.body?.string().orEmpty()
        }
        val content = try {
            JSONObject(text).optJSONArray("choices")?.optJSONObject(0)
                ?.optJSONObject("message")?.optString("content").orEmpty()
        } catch (_: Exception) {
            ""
        }
        return parseQueries(content)
    }

    /** 从模型输出里抠检索词：容忍 ```json 包裹与前后废话 */
    private fun parseQueries(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        val start = raw.indexOf('[')
        val end = raw.lastIndexOf(']')
        if (start < 0 || end <= start) return emptyList()
        val arr = try {
            org.json.JSONArray(raw.substring(start, end + 1))
        } catch (_: Exception) {
            return emptyList()
        }
        return (0 until arr.length())
            .mapNotNull { arr.optString(it, "").trim().takeIf { q -> q.isNotBlank() && q.length <= 60 } }
            .distinct().take(3)
    }

    private fun forward(
        method: String,
        path: String,
        query: String,
        headers: Map<String, String>,
        body: ByteArray,
        out: OutputStream,
    ): Int {
        val running = ServerManager.instances.value.filter { it.running }
        if (running.isEmpty()) {
            writeJson(
                out,
                503,
                JSONObject().put(
                    "error",
                    JSONObject().put("message", "no model is running").put("type", "service_unavailable"),
                ),
            )
            return 503
        }
        val wanted = requestedModel(body, path)
        // 对话接口按 OpenAI 规范校验：messages 必须是数组且非空，客户端才好定位问题
        if (path.endsWith("/chat/completions") && body.isNotEmpty()) {
            val obj = runCatching { JSONObject(String(body, Charsets.UTF_8)) }.getOrNull()
            if (obj != null) {
                val msgs = obj.optJSONArray("messages")
                if (msgs == null || msgs.length() == 0) {
                    writeJson(
                        out,
                        400,
                        JSONObject().put(
                            "error",
                            JSONObject()
                                .put("message", "you must provide a messages array with at least one message")
                                .put("type", "invalid_request_error")
                                .put("param", "messages")
                                .put("code", "missing_required_parameter"),
                        ),
                    )
                    return 400
                }
            }
        }
        val inst = pick(body, path)
        if (inst == null) {
            val available = org.json.JSONArray(running.map { it.alias })
            AppLog.info("gateway", "未知模型 $wanted，可用：${running.joinToString { it.alias }}")
            writeJson(
                out,
                404,
                JSONObject().put(
                    "error",
                    JSONObject().put(
                        "message",
                        "model '$wanted' is not running; available: ${running.joinToString(", ") { it.alias }}",
                    ).put("type", "invalid_request_error").put("code", "model_not_found"),
                ).put("data", available),
            )
            return 404
        }
        if (wanted.isNotBlank() && !wanted.equals(inst.alias, true)) {
            AppLog.info("gateway", "模型 $wanted → ${inst.alias}:${inst.port}")
        }
        val trace = SearchTrace()
        var prepared = rewriteModel(body, path, inst.alias)
        prepared = normalizeMessages(prepared, path)
        prepared = withThinking(prepared, path)
        prepared = withSearch(prepared, path, inst.port, trace)
        val forwarded = prepared
        val includeUsage = includeUsageRequested(forwarded)
        val url = buildString {
            append("http://127.0.0.1:").append(inst.port).append(path)
            if (query.isNotEmpty()) append('?').append(query)
        }
        val media = headers["content-type"]?.toMediaTypeOrNull()
        val payload = when {
            method == "GET" || method == "HEAD" -> null
            forwarded.isEmpty() -> ByteArray(0).toRequestBody(media)
            else -> forwarded.toRequestBody(media)
        }
        val builder = Request.Builder().url(url).method(method, payload)
        val key = ServerManager.apiKey().trim()
        if (key.isNotEmpty()) builder.header("Authorization", "Bearer $key")
        headers["accept"]?.let { builder.header("Accept", it) }
        val call = http.newCall(builder.build())
        var started = false
        val isChat = path.endsWith("/chat/completions")
        try {
            call.execute().use { resp ->
                val code = resp.code
                val ctype = resp.header("Content-Type") ?: "application/json; charset=utf-8"
                // 非流式对话：补齐 OpenAI 规定的字段，content 是数组时拍平成字符串
                if (isChat && code == 200 && method != "HEAD" && ctype.startsWith("application/json")) {
                    val raw = resp.body?.string().orEmpty()
                    val obj = runCatching { JSONObject(raw) }.getOrNull()
                    val extra = trace.headerValue()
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
                    .append(if (streaming) "text/event-stream; charset=utf-8" else ctype)
                    .append("\r\n")
                if (code == 204 || method == "HEAD") {
                    head.append("Content-Length: 0\r\n")
                    appendCommon(head)
                    head.append("\r\n")
                    out.write(head.toString().toByteArray())
                    out.flush()
                    return code
                }
                head.append("Transfer-Encoding: chunked\r\n")
                head.append("X-Accel-Buffering: no\r\n")
                trace.headerValue()?.let { head.append("X-LocalLM-Search: ").append(it).append("\r\n") }
                appendCommon(head)
                head.append("\r\n")
                out.write(head.toString().toByteArray())
                out.flush()
                started = true
                val source = resp.body?.source()
                if (streaming) {
                    if (source != null) relayChatSse(source, out, inst.alias, includeUsage)
                } else if (source != null) {
                    val buf = ByteArray(8192)
                    while (true) {
                        val n = source.read(buf)
                        if (n == -1) break
                        out.write(Integer.toHexString(n).toByteArray())
                        out.write(CRLF)
                        out.write(buf, 0, n)
                        out.write(CRLF)
                        out.flush()
                    }
                }
                out.write(("0\r\n\r\n").toByteArray())
                out.flush()
                return code
            }
        } catch (e: Exception) {
            if (!started) {
                writeJson(
                    out,
                    502,
                    JSONObject().put(
                        "error",
                        JSONObject().put(
                            "message", e.message ?: e.javaClass.simpleName,
                        ).put("type", "upstream_error"),
                    ),
                )
                return 502
            }
            // 已经进入流式，只能补一个终止块
            try {
                out.write("0\r\n\r\n".toByteArray())
                out.flush()
            } catch (_: Exception) {
            }
            return 200
        }
    }

    // ---------------- 响应体 ----------------

    // ---------------- OpenAI 规范收口 ----------------

    /**
     * messages 归一化：把多层数组、纯文本数组拍平（llama-server 只认字符串或单层多模态数组），
     * 缺 role 的按 user 处理，content 为空但带 tool_calls 的保持 null。
     */
    private fun normalizeMessages(body: ByteArray, path: String): ByteArray {
        if (body.isEmpty() || !path.endsWith("/chat/completions")) return body
        val obj = runCatching { JSONObject(String(body, Charsets.UTF_8)) }.getOrNull() ?: return body
        val msgs = obj.optJSONArray("messages") ?: return body
        val out = org.json.JSONArray()
        for (i in 0 until msgs.length()) {
            val m = msgs.opt(i) as? JSONObject ?: continue
            val next = JSONObject()
            next.put("role", m.optString("role").trim().ifBlank { "user" })
            when (val content = m.opt("content")) {
                null, JSONObject.NULL ->
                    if (m.has("tool_calls")) next.put("content", JSONObject.NULL)
                is org.json.JSONArray -> {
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
    private fun flattenParts(arr: org.json.JSONArray, depth: Int = 0): org.json.JSONArray {
        val out = org.json.JSONArray()
        if (depth > 6) return out
        for (i in 0 until arr.length()) {
            when (val v = arr.opt(i)) {
                is org.json.JSONArray -> {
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
            val choices = chunk.optJSONArray("choices") ?: org.json.JSONArray()
            val next = org.json.JSONArray()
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
                org.json.JSONArray().put(
                    JSONObject().put("index", 0).put("delta", JSONObject()).put("finish_reason", "stop"),
                ),
            )
            sseSend(out, last)
        }
        if (includeUsage) {
            sseSend(
                out,
                envelope(null, id, created, model).put("choices", org.json.JSONArray())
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
                if (content is org.json.JSONArray) msg.put("content", PromptContent.text(content))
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
        val arr = org.json.JSONArray()
        ServerManager.instances.value.filter { it.running || it.phase == ServerManager.Phase.STARTING }
            .forEach { inst ->
                arr.put(modelJson(inst, created))
            }
        return JSONObject().put("object", "list").put("data", arr)
    }

    /** 单个模型的元数据：别名、端口 + locallm.* 能力与缺失参数（量化/参数量/体积/视觉/可训练） */
    private fun modelJson(inst: ServerManager.Instance, created: Long): JSONObject {
        val bytes = inst.model.length()
        return JSONObject()
            .put("id", inst.alias)
            .put("object", "model")
            .put("created", created)
            .put("owned_by", "locallm")
            .put("root", inst.model.name)
            .put("port", inst.port)
            .put(
                "locallm",
                JSONObject()
                    .put("vision", inst.vision)
                    .put("gpu", inst.gpu)
                    .put("backend", if (inst.gpu) "vulkan" else "cpu")
                    .put("ctx", DEFAULT_CTX)
                    .put("quant", ModelMeta.quant(inst.model.name))
                    .put("params", ModelMeta.params(inst.model.name))
                    .put("size_bytes", bytes)
                    .put("size", ModelMeta.sizeLabel(bytes))
                    .put("trainable", ModelMeta.trainable(inst.model.name))
                    .put("reasoning", true)
                    .put("web_search", true)
                    .put("web_search_modes", org.json.JSONArray(listOf("pre", "think"))),
            )
    }

    private fun model(id: String): JSONObject? {
        val inst = ServerManager.instances.value.firstOrNull { it.alias.equals(id, true) } ?: return null
        return modelJson(inst, System.currentTimeMillis() / 1000)
    }

    private fun health(): JSONObject = JSONObject()
        .put("status", if (ServerManager.anyRunning) "ok" else "idle")
        .put("models", ServerManager.instances.value.count { it.running })

    private fun info(): JSONObject = JSONObject()
        .put("name", "LocalLM gateway")
        .put("version", io.locallm.app.BuildConfig.VERSION_NAME)
        .put("models", ServerManager.instances.value.count { it.running })
        .put("endpoints", org.json.JSONArray(listOf("/v1/models", "/v1/chat/completions", "/v1/completions", "/v1/embeddings", "/v1/logs", "/v1/train")))

    private fun notFound(): JSONObject = JSONObject().put(
        "error",
        JSONObject().put("message", "model not found").put("type", "invalid_request_error"),
    )

    /** 免鉴权的只读路径 */
    private fun isPublic(method: String, path: String): Boolean {
        if (method != "GET" && method != "HEAD") return false
        return path == "/" || path == "/v1" ||
            path == "/models" || path == "/v1/models" || path.startsWith("/v1/models/") ||
            path == "/health" || path == "/v1/health"
    }

    private fun authorized(headers: Map<String, String>): Boolean {
        val key = ServerManager.apiKey().trim()
        if (key.isEmpty()) return true
        val bearer = headers["authorization"]?.trim()?.removePrefixIgnoreCase("Bearer ")?.trim()
        return bearer == key || headers["x-api-key"]?.trim() == key
    }

    private fun String.removePrefixIgnoreCase(prefix: String): String =
        if (startsWith(prefix, ignoreCase = true)) substring(prefix.length) else this

    private fun appendCommon(sb: StringBuilder) {
        sb.append("Access-Control-Allow-Origin: *\r\n")
        sb.append("Access-Control-Allow-Headers: authorization, content-type, x-api-key\r\n")
        sb.append("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n")
        sb.append("Cache-Control: no-cache\r\n")
        sb.append("Connection: keep-alive\r\n")
    }

    private fun writeJson(
        out: OutputStream,
        code: Int,
        obj: JSONObject,
        extra: List<Pair<String, String>> = emptyList(),
    ) {
        val bytes = obj.toString().toByteArray()
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(code).append(' ').append(statusText(code)).append("\r\n")
        sb.append("Content-Type: application/json; charset=utf-8\r\n")
        sb.append("Content-Length: ").append(bytes.size).append("\r\n")
        extra.forEach { (k, v) -> sb.append(k).append(": ").append(v).append("\r\n") }
        appendCommon(sb)
        sb.append("\r\n")
        out.write(sb.toString().toByteArray())
        out.write(bytes)
        out.flush()
    }

    private fun writeText(out: OutputStream, code: Int, text: String) {
        val bytes = text.toByteArray()
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(code).append(' ').append(statusText(code)).append("\r\n")
        sb.append("Content-Type: text/plain; charset=utf-8\r\n")
        sb.append("Content-Length: ").append(bytes.size).append("\r\n")
        appendCommon(sb)
        sb.append("\r\n")
        out.write(sb.toString().toByteArray())
        out.write(bytes)
        out.flush()
    }

    private fun writeEmpty(out: OutputStream, code: Int) {
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(code).append(' ').append(statusText(code)).append("\r\n")
        sb.append("Content-Length: 0\r\n")
        appendCommon(sb)
        sb.append("\r\n")
        out.write(sb.toString().toByteArray())
        out.flush()
    }

    private fun statusText(code: Int): String = when (code) {
        200 -> "OK"
        204 -> "No Content"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        404 -> "Not Found"
        405 -> "Method Not Allowed"
        502 -> "Bad Gateway"
        503 -> "Service Unavailable"
        else -> "OK"
    }

    // ---------------- 请求解析 ----------------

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
        if (te != null && te.contains("chunked", ignoreCase = true)) {
            val bos = ByteArrayOutputStream()
            while (true) {
                val sizeLine = readLine(input) ?: break
                val size = sizeLine.trim().substringBefore(';').toIntOrNull(16) ?: break
                if (size == 0) {
                    readLine(input)
                    break
                }
                val chunk = ByteArray(size)
                var off = 0
                while (off < size) {
                    val n = input.read(chunk, off, size - off)
                    if (n < 0) break
                    off += n
                }
                bos.write(chunk, 0, off)
                readLine(input)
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

    private val CRLF = "\r\n".toByteArray()
}
