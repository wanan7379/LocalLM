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
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors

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
                    handle(method, target, headers, body, out)
                    if (!keepAlive) return
                }
            }
        } catch (_: IOException) {
        } catch (_: Exception) {
        }
    }

    private fun handle(
        method: String,
        target: String,
        headers: Map<String, String>,
        body: ByteArray,
        out: OutputStream,
    ) {
        val path = target.substringBefore('?')
        val query = target.substringAfter('?', "")
        if (method == "OPTIONS") {
            writeEmpty(out, 204)
            return
        }
        if (!isPublic(method, path) && !authorized(headers)) {
            writeJson(out, 401, err("invalid api key", "invalid_request_error"))
            return
        }
        when {
            path == "/" || path == "/v1" -> writeJson(out, 200, info())
            method == "GET" && path in setOf("/v1/models", "/models") -> writeJson(out, 200, models())
            method == "GET" && path in setOf("/health", "/v1/health") -> writeJson(out, 200, health())
            else -> forward(method, path, query, headers, body, out)
        }
    }

    private fun forward(
        method: String,
        path: String,
        query: String,
        headers: Map<String, String>,
        body: ByteArray,
        out: OutputStream,
    ) {
        val list = MultiServer.running()
        if (list.isEmpty()) {
            writeJson(out, 503, err("no model is running", "service_unavailable"))
            return
        }
        val wanted = requestedModel(body, path)
        val inst = if (wanted.isBlank() || wanted in setOf("local", "auto", "default")) list.first()
        else MultiServer.resolve(wanted)?.takeIf { it.phase == "运行中" || it.phase == "启动中" }
        if (inst == null) {
            writeJson(
                out, 404,
                err("model '$wanted' is not running; available: ${list.joinToString(", ") { it.alias }}", "invalid_request_error")
                    .put("code", "model_not_found"),
            )
            return
        }
        var payload = rewriteModel(body, path, inst.alias)
        payload = withThinking(payload, path)
        payload = withSearch(payload, path)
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
        try {
            Engine.http.newCall(builder.build()).execute().use { resp ->
                val head = StringBuilder()
                head.append("HTTP/1.1 ").append(resp.code).append(' ')
                    .append(resp.message.ifBlank { "OK" }).append("\r\n")
                head.append("Content-Type: ")
                    .append(resp.header("Content-Type") ?: "application/json; charset=utf-8").append("\r\n")
                if (resp.code == 204 || method == "HEAD") {
                    head.append("Content-Length: 0\r\n"); common(head); head.append("\r\n")
                    out.write(head.toString().toByteArray()); out.flush(); return
                }
                head.append("Transfer-Encoding: chunked\r\nX-Accel-Buffering: no\r\n")
                common(head); head.append("\r\n")
                out.write(head.toString().toByteArray()); out.flush()
                started = true
                resp.body?.source()?.let { src ->
                    val buf = ByteArray(8192)
                    while (true) {
                        val n = src.read(buf)
                        if (n == -1) break
                        out.write(Integer.toHexString(n).toByteArray()); out.write(CRLF)
                        out.write(buf, 0, n); out.write(CRLF); out.flush()
                    }
                }
                out.write("0\r\n\r\n".toByteArray()); out.flush()
            }
        } catch (e: Exception) {
            if (!started) writeJson(out, 502, err(e.message ?: "upstream error", "upstream_error"))
            else runCatching { out.write("0\r\n\r\n".toByteArray()); out.flush() }
        }
    }

    private fun requestedModel(body: ByteArray, path: String): String {
        if (body.isEmpty() || !path.contains("chat/completions") && !path.endsWith("/completions") &&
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

    /** 联网搜索：body 里 web_search=true 时先搜再注入 system 消息，字段本身不转发 */
    private fun withSearch(body: ByteArray, path: String): ByteArray {
        if (body.isEmpty() || !path.endsWith("/chat/completions")) return body
        val obj = runCatching { JSONObject(String(body, Charsets.UTF_8)) }.getOrNull() ?: return body
        val flag = obj.optBoolean("web_search", false) || obj.optBoolean("webSearch", false) ||
            obj.optBoolean("locallm_web_search", false)
        obj.remove("web_search")
        obj.remove("webSearch")
        obj.remove("locallm_web_search")
        if (!flag) return obj.toString().toByteArray()
        val msgs = obj.optJSONArray("messages") ?: return obj.toString().toByteArray()
        val query = (msgs.length() - 1 downTo 0)
            .mapNotNull { msgs.optJSONObject(it) }
            .firstOrNull { it.optString("role") == "user" }
            ?.optString("content", "")
            ?.takeIf { it.isNotBlank() }
            ?: return obj.toString().toByteArray()
        val ctx = WebSearch.context(query)
        if (ctx.isNotBlank()) {
            val system = JSONObject().put("role", "system").put("content", ctx)
            val next = JSONArray().put(system)
            for (i in 0 until msgs.length()) next.put(msgs.optJSONObject(i))
            obj.put("messages", next)
            Engine.appLog("I", "联网搜索：${query.take(30)}（注入 ${ctx.length} 字）")
        }
        return obj.toString().toByteArray()
    }

    private fun models(): JSONObject {
        val created = System.currentTimeMillis() / 1000
        val arr = JSONArray()
        MultiServer.running().forEach { inst ->
            arr.put(
                JSONObject().put("id", inst.alias).put("object", "model").put("created", created)
                    .put("owned_by", "locallm").put("root", inst.model.name).put("port", inst.port)
                    .put("locallm", JSONObject().put("vision", false).put("gpu", inst.gpu)
                        .put("ctx", 4096).put("reasoning", true).put("web_search", true)),
            )
        }
        return JSONObject().put("object", "list").put("data", arr)
    }

    private fun health(): JSONObject = JSONObject()
        .put("status", if (MultiServer.anyRunning) "ok" else "idle")
        .put("models", MultiServer.running().size)

    private fun info(): JSONObject = JSONObject()
        .put("name", "LocalLM gateway")
        .put("version", Engine.VERSION)
        .put("models", MultiServer.running().size)
        .put("endpoints", JSONArray(listOf("/v1/models", "/v1/chat/completions", "/v1/completions", "/v1/embeddings")))

    private fun isPublic(method: String, path: String): Boolean {
        if (method != "GET" && method != "HEAD") return false
        return path == "/" || path == "/v1" || path == "/models" || path == "/v1/models" ||
            path == "/health" || path == "/v1/health"
    }

    private fun authorized(headers: Map<String, String>): Boolean {
        val key = MultiServer.apiKey.trim()
        if (key.isEmpty()) return true
        val bearer = headers["authorization"]?.trim()?.removePrefix("Bearer ")?.trim()
        return bearer == key || headers["x-api-key"]?.trim() == key
    }

    private fun err(message: String, type: String): JSONObject =
        JSONObject().put("error", JSONObject().put("message", message).put("type", type))

    private fun common(sb: StringBuilder) {
        sb.append("Access-Control-Allow-Origin: *\r\n")
        sb.append("Access-Control-Allow-Headers: authorization, content-type, x-api-key\r\n")
        sb.append("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n")
        sb.append("Cache-Control: no-cache\r\nConnection: keep-alive\r\n")
    }

    private fun writeJson(out: OutputStream, code: Int, obj: JSONObject) {
        val bytes = obj.toString().toByteArray()
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(code).append(' ').append(if (code == 200) "OK" else "ERR").append("\r\n")
        sb.append("Content-Type: application/json; charset=utf-8\r\n")
        sb.append("Content-Length: ").append(bytes.size).append("\r\n")
        common(sb); sb.append("\r\n")
        out.write(sb.toString().toByteArray()); out.write(bytes); out.flush()
    }

    private fun writeEmpty(out: OutputStream, code: Int) {
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(code).append(" No Content\r\nContent-Length: 0\r\n")
        common(sb); sb.append("\r\n")
        out.write(sb.toString().toByteArray()); out.flush()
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
