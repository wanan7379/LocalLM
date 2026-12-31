package io.locallm.app.engine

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
        .readTimeout(0, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .build()

    private val json = "application/json".toMediaType()

    /**
     * @param messages role 到 content 的列表，role 取 system/user/assistant
     * @param onDelta 每个增量片段回调
     * @return 完整回复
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

        val sb = StringBuilder()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                error("HTTP ${resp.code}: ${resp.body?.string()?.take(300) ?: ""}")
            }
            val source = resp.body!!.source()
            while (!source.exhausted()) {
                val line = source.readUtf8Line() ?: break
                if (!line.startsWith("data:")) continue
                val payload = line.removePrefix("data:").trim()
                if (payload == "[DONE]") break
                val delta = try {
                    JSONObject(payload)
                        .optJSONArray("choices")
                        ?.optJSONObject(0)
                        ?.optJSONObject("delta")
                        ?.optString("content")
                } catch (_: Exception) {
                    null
                }
                if (!delta.isNullOrEmpty()) {
                    sb.append(delta)
                    onDelta(delta)
                }
            }
        }
        return sb.toString()
    }
}
