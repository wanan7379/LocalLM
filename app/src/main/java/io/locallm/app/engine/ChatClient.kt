package io.locallm.app.engine

import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** OpenAI 兼容的本地客户端（/v1/chat/completions，流式） */
object ChatClient {

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.MINUTES)
        .build()

    private val json = "application/json".toMediaType()

    @Volatile
    private var current: Call? = null

    /** 中断进行中的生成 */
    fun cancel() {
        current?.cancel()
        current = null
    }

    /**
     * @param messages role 到 content 的列表
     * @param onDelta 每个增量片段回调（含思维链与正文）
     */
    fun chat(
        baseUrl: String,
        messages: List<Pair<String, String>>,
        temperature: Double = 0.7,
        maxTokens: Int = 512,
        onDelta: (String) -> Unit,
    ): String {
        val arr = JSONArray()
        messages.forEach { (role, content) ->
            arr.put(JSONObject().put("role", role).put("content", content))
        }
        val body = JSONObject()
            .put("model", "local")
            .put("messages", arr)
            .put("stream", true)
            .put("temperature", temperature)
            .put("max_tokens", maxTokens)
            .toString()

        val req = Request.Builder()
            .url("$baseUrl/chat/completions")
            .post(body.toRequestBody(json))
            .build()

        val call = http.newCall(req)
        current = call
        val sb = StringBuilder()
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    error("HTTP ${resp.code}: ${resp.body?.string()?.take(200) ?: ""}")
                }
                val source = resp.body!!.source()
                while (!source.exhausted()) {
                    val line = source.readUtf8Line() ?: break
                    if (!line.startsWith("data:")) continue
                    val payload = line.removePrefix("data:").trim()
                    if (payload == "[DONE]") break
                    val piece = deltaOf(payload) ?: continue
                    if (piece.isEmpty()) continue
                    sb.append(piece)
                    onDelta(piece)
                }
            }
        } finally {
            current = null
        }
        return sb.toString()
    }

    /**
     * 从一条 SSE 数据里取出增量文本。
     * 兼容三种情况：普通 content、推理模型的 reasoning_content、以及服务端把 null 序列化成字面量。
     */
    private fun deltaOf(payload: String): String? {
        val delta = try {
            JSONObject(payload).optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("delta")
        } catch (_: Exception) {
            null
        } ?: return null

        val reasoning = readText(delta, "reasoning_content")
        val content = readText(delta, "content")
        return when {
            reasoning.isEmpty() && content.isEmpty() -> ""
            reasoning.isEmpty() -> content
            content.isEmpty() -> reasoning
            else -> content
        }
    }

    private fun readText(obj: JSONObject, key: String): String {
        if (!obj.has(key) || obj.isNull(key)) return ""
        val v = obj.optString(key, "")
        return if (v == "null") "" else v
    }
}
