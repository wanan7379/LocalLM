package io.locallm.app.engine

import io.locallm.app.App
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
            else -> forward(method, path, query, headers, body, out)
        }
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

    /** 联网搜索：body 里 web_search=true 时先搜索再把结果注入 system 消息，字段本身不转发 */
    private fun withSearch(body: ByteArray, path: String): ByteArray {
        if (body.isEmpty() || !path.endsWith("/chat/completions")) return body
        val obj = try {
            JSONObject(String(body, Charsets.UTF_8))
        } catch (_: Exception) {
            return body
        }
        val flag = obj.optBoolean("web_search", false) || obj.optBoolean("webSearch", false) ||
            obj.optBoolean("locallm_web_search", false)
        obj.remove("web_search")
        obj.remove("webSearch")
        obj.remove("locallm_web_search")
        val plain = obj.toString().toByteArray()
        if (!flag) return plain
        val msgs = obj.optJSONArray("messages") ?: return plain
        val query = (msgs.length() - 1 downTo 0)
            .mapNotNull { msgs.optJSONObject(it) }
            .firstOrNull { it.optString("role") == "user" }
            ?.optString("content", "")
            ?.takeIf { it.isNotBlank() }
            ?: return plain
        val ctx = WebSearch.context(query)
        if (ctx.isBlank()) return plain
        val next = org.json.JSONArray().put(JSONObject().put("role", "system").put("content", ctx))
        for (i in 0 until msgs.length()) next.put(msgs.optJSONObject(i))
        obj.put("messages", next)
        AppLog.info("gateway", "联网搜索：${query.take(30)}（注入 ${ctx.length} 字）")
        return obj.toString().toByteArray()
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
        val forwarded = withSearch(withThinking(rewriteModel(body, path, inst.alias), path), path)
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
        try {
            call.execute().use { resp ->
                val code = resp.code
                val head = StringBuilder()
                head.append("HTTP/1.1 ").append(code).append(' ')
                    .append(resp.message.ifBlank { "OK" }).append("\r\n")
                head.append("Content-Type: ")
                    .append(resp.header("Content-Type") ?: "application/json; charset=utf-8")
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
                appendCommon(head)
                head.append("\r\n")
                out.write(head.toString().toByteArray())
                out.flush()
                started = true
                val source = resp.body?.source()
                if (source != null) {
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
                    .put("web_search", true),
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
        .put("endpoints", org.json.JSONArray(listOf("/v1/models", "/v1/chat/completions", "/v1/completions", "/v1/embeddings", "/v1/logs")))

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

    private fun writeJson(out: OutputStream, code: Int, obj: JSONObject) {
        val bytes = obj.toString().toByteArray()
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(code).append(' ').append(statusText(code)).append("\r\n")
        sb.append("Content-Type: application/json; charset=utf-8\r\n")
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
