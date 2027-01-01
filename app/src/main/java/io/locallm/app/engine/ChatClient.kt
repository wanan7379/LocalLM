package io.locallm.app.engine

import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class ChatTurn(
    val role: String,
    val text: String,
    val images: List<String> = emptyList(),
    val audioWav: ByteArray? = null,
)

/** OpenAI 兼容的本地客户端（/v1/chat/completions，流式 + 视觉输入） */
object ChatClient {

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.MINUTES)
        .build()

    private val json = "application/json".toMediaType()

    @Volatile
    private var current: Call? = null

    fun cancel() {
        current?.cancel()
        current = null
    }

    fun chat(
        baseUrl: String,
        turns: List<ChatTurn>,
        model: String = "local",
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
    ): String {
        val arr = JSONArray()
        turns.forEach { t ->
            val o = JSONObject().put("role", t.role)
            if (t.images.isEmpty() && t.audioWav == null) {
                o.put("content", t.text)
            } else {
                val parts = JSONArray()
                if (t.text.isNotBlank()) {
                    parts.put(JSONObject().put("type", "text").put("text", t.text))
                }
                t.images.forEach { b64 ->
                    parts.put(
                        JSONObject().put("type", "image_url")
                            .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$b64")),
                    )
                }
                t.audioWav?.let { wav ->
                    parts.put(
                        JSONObject().put("type", "input_audio")
                            .put(
                                "input_audio",
                                JSONObject()
                                    .put("data", android.util.Base64.encodeToString(wav, android.util.Base64.NO_WRAP))
                                    .put("format", "wav"),
                            ),
                    )
                }
                o.put("content", parts)
            }
            arr.put(o)
        }

        val body = JSONObject()
            .put("model", model)
            .put("messages", arr)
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
                if (stop.isNotEmpty()) put("stop", org.json.JSONArray(stop))
            }
            // 思考链路：llama.cpp 用 chat_template_kwargs 打开模板里的 enable_thinking，
            // reasoning_format 让  thinking 内容走 reasoning_content 字段；不支持的模型会忽略
            .put("chat_template_kwargs", JSONObject().put("enable_thinking", thinking))
            .put("reasoning_format", if (thinking) "deepseek" else "none")
            // 思考时联网补充：网关收到 web_search=true 会先搜索再把结果注入 system 上下文
            .apply {
                if (webSearch) {
                    put("web_search", true)
                    put("web_search_mode", searchMode)
                    put("web_search_rounds", searchRounds)
                    put("web_search_results", searchResults)
                }
            }
            .toString()

        val req = Request.Builder()
            .url("$baseUrl/chat/completions")
            .withAuth()
            .post(body.toRequestBody(json))
            .build()

        val call = http.newCall(req)
        current = call
        val text = StringBuilder()
        val reasoning = StringBuilder()
        val splitter = ThinkSplitter(
            onText = { s -> text.append(s); onText(s) },
            onReason = { s -> reasoning.append(s); onReasoning(s) },
        )
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    error("HTTP ${resp.code}: ${resp.body?.string()?.take(200) ?: ""}")
                }
                val body = resp.body ?: return ""
                // 有的部署（或中间代理）不按 stream 回，直接给完整 JSON，这里也认
                if (!resp.header("Content-Type").orEmpty().startsWith("text/event-stream")) {
                    val raw = body.string()
                    val msg = runCatching {
                        JSONObject(raw).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
                    }.getOrNull() ?: error("HTTP ${resp.code}: ${raw.take(200)}")
                    firstText(msg, "reasoning_content", "reasoning", "thinking").takeIf { it.isNotEmpty() }
                        ?.let { reasoning.append(it); onReasoning(it) }
                    firstText(msg, "content").takeIf { it.isNotEmpty() }?.let { splitter.feed(it) }
                    splitter.flush()
                    return if (text.isNotEmpty()) text.toString() else reasoning.toString()
                }
                val source = body.source()
                while (true) {
                    val line = source.readUtf8Line() ?: break
                    if (line.isBlank() || line.startsWith(":")) continue
                    if (!line.startsWith("data:")) continue
                    val payload = line.removePrefix("data:").trim()
                    if (payload == "[DONE]") break
                    val choice = choiceOf(payload) ?: continue
                    // 首包只有 role 没有内容，取不到 delta 就跳过
                    val delta = choice.optJSONObject("delta")
                        ?: choice.optJSONObject("message")
                        ?: continue
                    // 有的实现叫 reasoning / thinking，有的把思考塞在 content 的  think 标签里；
                    // content 也可能是多模态数组，统一拍平成字符串
                    firstText(delta, "reasoning_content", "reasoning", "thinking")
                        .takeIf { it.isNotEmpty() }?.let { reasoning.append(it); onReasoning(it) }
                    firstText(delta, "content").takeIf { it.isNotEmpty() }?.let { splitter.feed(it) }
                    val finish = choice.opt("finish_reason")
                    if (finish != null && finish != JSONObject.NULL && finish.toString().isNotBlank()) break
                }
            }
        } finally {
            splitter.flush()
            current = null
        }
        return if (text.isNotEmpty()) text.toString() else reasoning.toString()
    }

    /** 语音转写：POST /v1/audio/transcriptions（OpenAI 兼容 multipart） */
    fun transcribe(baseUrl: String, wav: ByteArray): String {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", "audio.wav", wav.toRequestBody("audio/wav".toMediaType()))
            .addFormDataPart("model", "local")
            .addFormDataPart("response_format", "json")
            .build()
        val req = Request.Builder().url("$baseUrl/audio/transcriptions").withAuth().post(body).build()
        val call = http.newCall(req)
        current = call
        try {
            call.execute().use { resp ->
                val raw = resp.body?.string() ?: ""
                if (!resp.isSuccessful) error("HTTP ${resp.code}: ${raw.take(200)}")
                // 有的实现会把 whisper 日志混进 text 里，统一清一遍
                return WhisperManager.cleanTranscript(JSONObject(raw).optString("text", ""))
            }
        } finally {
            current = null
        }
    }

    private fun Request.Builder.withAuth(): Request.Builder {
        val key = ServerManager.apiKey().trim()
        return if (key.isBlank()) this else header("Authorization", "Bearer $key")
    }

    /** 取 choices[0]，流式分片与非流式响应都能用 */
    private fun choiceOf(payload: String): JSONObject? = try {
        JSONObject(payload).optJSONArray("choices")?.optJSONObject(0)
    } catch (_: Exception) {
        null
    }

    /** 取第一个非空文本字段：content 可能是字符串，也可能是多模态数组/多层数组 */
    private fun firstText(obj: JSONObject, vararg keys: String): String {
        keys.forEach { k ->
            if (!obj.has(k)) return@forEach
            val v = obj.opt(k)
            if (v == null || v == JSONObject.NULL) return@forEach
            val t = PromptContent.text(v)
            if (t.isNotBlank()) return t
        }
        return ""
    }

    /**
     * 把 content 里的  thinking…<｜end▁of▁thinking｜> 拆成思考链路，
     * 兼容不返回 reasoning_content、只在正文里带标签的小模型。
     */
    private class ThinkSplitter(
        private val onText: (String) -> Unit,
        private val onReason: (String) -> Unit,
    ) {
        private val open = " thinking"
        private val close = ""
        private var inThink = false
        private var buf = ""

        fun feed(s: String) {
            buf += s
            while (true) {
                if (!inThink) {
                    val i = buf.indexOf(open)
                    if (i < 0) {
                        emit(onText, open)
                        return
                    }
                    if (i > 0) onText(buf.substring(0, i))
                    buf = buf.substring(i + open.length)
                    inThink = true
                } else {
                    val i = buf.indexOf(close)
                    if (i < 0) {
                        emit(onReason, close)
                        return
                    }
                    if (i > 0) onReason(buf.substring(0, i))
                    buf = buf.substring(i + close.length)
                    inThink = false
                }
            }
        }

        fun flush() {
            if (buf.isNotEmpty()) {
                if (inThink) onReason(buf) else onText(buf)
                buf = ""
            }
        }

        /** 只吐出不可能是标签前缀的部分，剩下的等后续 chunk 拼完整 */
        private fun emit(sink: (String) -> Unit, tag: String) {
            var keep = 0
            val max = minOf(tag.length - 1, buf.length)
            for (k in max downTo 1) {
                if (tag.startsWith(buf.substring(buf.length - k))) {
                    keep = k
                    break
                }
            }
            val cut = buf.length - keep
            if (cut > 0) {
                sink(buf.substring(0, cut))
                buf = buf.substring(cut)
            }
        }
    }
}
